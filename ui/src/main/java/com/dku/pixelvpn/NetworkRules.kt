package com.dku.pixelvpn

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Bind the exception to one access point and its authentication mode. Never trust a name alone. */
data class WifiPoint(val name: String, val bssid: String, val security: Int) {
    val authenticated get() = when (security) {
        WifiInfo.SECURITY_TYPE_PSK, WifiInfo.SECURITY_TYPE_SAE, WifiInfo.SECURITY_TYPE_EAP,
        WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE, WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT,
        WifiInfo.SECURITY_TYPE_PASSPOINT_R1_R2, WifiInfo.SECURITY_TYPE_PASSPOINT_R3 -> true
        else -> false
    }
    val key get() = "$security|$bssid|$name"

    companion object {
        private val address = Regex("[0-9a-f][02468ace](:[0-9a-f]{2}){5}")

        fun read(ssid: String?, mac: String?, security: Int): WifiPoint? {
            val name = ssid ?: return null
            val bssid = mac?.lowercase() ?: return null
            if (name.isBlank() || name == WifiManager.UNKNOWN_SSID || !address.matches(bssid) ||
                bssid == "02:00:00:00:00:00" || bssid == "00:00:00:00:00:00") return null
            return WifiPoint(name, bssid, security)
        }

        fun decode(key: String): WifiPoint? {
            val parts = key.split('|', limit = 3)
            if (parts.size != 3) return null
            return read(parts[2], parts[1], parts[0].toIntOrNull() ?: return null)?.takeIf { it.authenticated }
        }
    }
}

/**
 * Rules by network: the VPN goes off on Wi-Fi the owner trusts (home) and comes back on any other
 * network; with "Protect on other networks" it also comes on by itself wherever it was off.
 *
 * Android wakes the app on network changes through a PendingIntent callback, so nothing runs in
 * between. Telling Wi-Fi networks apart needs SSID and BSSID, which Android shows only to apps with
 * location access: asked for only when the owner trusts a network.
 */
object NetworkRules {
    enum class Action { ON, OFF }

    /** Pure, unit-tested. [offByRule]: the VPN is off because a trusted Wi-Fi turned it off. */
    fun decide(onWifi: Boolean, point: WifiPoint?, trusted: Set<WifiPoint>, protectElsewhere: Boolean, phase: Vpn.Phase, offByRule: Boolean): Action? {
        val trustedHere = onWifi && point != null && point.authenticated && point in trusted
        return when {
            trustedHere && phase == Vpn.Phase.ON -> Action.OFF
            !trustedHere && phase == Vpn.Phase.OFF && (offByRule || protectElsewhere) -> Action.ON
            else -> null
        }
    }

    fun canReadWifi(ctx: Context) = ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Read all three fields from one snapshot. Redacted addresses mean no match. */
    @Suppress("DEPRECATION") // Connection info remains available when a VPN is the default network.
    @SuppressLint("MissingPermission")
    fun currentPoint(ctx: Context): WifiPoint? {
        if (!canReadWifi(ctx)) return null
        val info = ctx.getSystemService(WifiManager::class.java)?.connectionInfo ?: return null
        return WifiPoint.read(info.ssid?.removeSurrounding("\""), info.bssid, info.currentSecurityType)
    }

    /** A secondary Wi-Fi network must never disable protection on a cellular route. */
    internal fun wifiRoute(caps: NetworkCapabilities): Boolean =
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)

    fun onWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return wifiRoute(caps)
    }

    fun active(ctx: Context) = Prefs.offByRule(ctx) || Prefs.trustedWifi(ctx).isNotEmpty() || Prefs.protectElsewhere(ctx)

    private fun intent(ctx: Context) = PendingIntent.getBroadcast(ctx, 21, Intent(ctx, NetworkRuleReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    @Volatile private var monitoring = false

    private var pauseMonitor: ConnectivityManager.NetworkCallback? = null

    // A standby cellular network is not a change of default route. The PendingIntent
    // also wakes the app on network availability if this process is gone.
    @Synchronized
    fun watchPause(ctx: Context, original: Network, onChange: () -> Unit): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (network != original && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) onChange()
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
        } catch (e: RuntimeException) {
            Vpn.note("Pause monitoring unavailable: " + e.javaClass.simpleName)
            return false
        }
        pauseMonitor = callback
        register(ctx)
        if (monitoring) return true
        stopWatchingPause(ctx)
        return false
    }

    @Synchronized
    fun stopWatchingPause(ctx: Context) {
        val callback = pauseMonitor ?: return
        pauseMonitor = null
        ctx.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback)
        register(ctx)
    }

    /** Watches networks while any rule or a network pause is active. */
    @Synchronized
    fun register(ctx: Context) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        monitoring = false
        if (!active(ctx) && pauseMonitor == null) {
            try {
                cm.unregisterNetworkCallback(intent(ctx))
            } catch (e: IllegalArgumentException) {
                Vpn.note("Network rules already inactive")
            }
            return
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        try {
            // Registering the same PendingIntent replaces its previous request.
            cm.registerNetworkCallback(request, intent(ctx))
            monitoring = true
        } catch (e: RuntimeException) {
            Vpn.note("Network monitoring unavailable: ${e.javaClass.simpleName}")
        }
    }

    /** Read the current network only once the tunnel lock is held. */
    fun currentAction(ctx: Context, phase: Vpn.Phase): Action? {
        if (!active(ctx) || Prefs.pauseUntil(ctx) > System.currentTimeMillis() || Vpn.permissionIntent(ctx) != null) return null
        val wifi = onWifi(ctx)
        val point = if (wifi) currentPoint(ctx) else null
        val action = decide(wifi, point, Prefs.trustedWifi(ctx), Prefs.protectElsewhere(ctx), phase, Prefs.offByRule(ctx))
        if (action == Action.OFF) {
            val system = Vpn.systemSettings() ?: return null
            if (!monitoring || system.first || system.second || !onWifi(ctx) || currentPoint(ctx) != point) return null
        }
        return action
    }
}

class NetworkRuleReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { Vpn.applyNetworkRules() } finally { pending.finish() }
        }
    }
}
