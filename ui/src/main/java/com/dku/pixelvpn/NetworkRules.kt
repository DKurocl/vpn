package com.dku.pixelvpn

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Rules by network: the VPN goes off on Wi-Fi the owner trusts (home) and comes back on any other
 * network; with "Protect on other networks" it also comes on by itself wherever it was off.
 *
 * Android wakes the app on network changes through a PendingIntent callback, so nothing runs in
 * between. Telling Wi-Fi networks apart needs their names, which Android shows only to apps with
 * location access: asked for only when the owner trusts a network.
 */
object NetworkRules {
    enum class Action { ON, OFF }

    /** Pure, unit-tested. [offByRule]: the VPN is off because a trusted Wi-Fi turned it off. */
    fun decide(onWifi: Boolean, ssid: String?, trusted: Set<String>, protectElsewhere: Boolean, up: Boolean, offByRule: Boolean): Action? {
        val trustedHere = onWifi && ssid != null && ssid in trusted
        return when {
            trustedHere && up -> Action.OFF
            !trustedHere && !up && (offByRule || protectElsewhere) -> Action.ON
            else -> null
        }
    }

    fun canReadWifi(ctx: Context) = ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** The current Wi-Fi's name, or null (not on Wi-Fi, or Android hides it without location access). */
    @Suppress("DEPRECATION") // connectionInfo: the one call that names the Wi-Fi under a VPN
    @SuppressLint("MissingPermission")
    fun ssid(ctx: Context): String? {
        if (!canReadWifi(ctx)) return null
        val raw = ctx.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid ?: return null
        return raw.removeSurrounding("\"").takeIf { it.isNotBlank() && it != WifiManager.UNKNOWN_SSID && it != "<unknown ssid>" }
    }

    /** Whether the phone is on Wi-Fi underneath the tunnel. */
    @Suppress("DEPRECATION") // allNetworks: the only way to see the networks under a VPN
    fun onWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.allNetworks.any { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@any false
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }
    }

    fun active(ctx: Context) = Prefs.trustedWifi(ctx).isNotEmpty() || Prefs.protectElsewhere(ctx)

    private fun intent(ctx: Context) = PendingIntent.getBroadcast(ctx, 21, Intent(ctx, NetworkRuleReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    /** Watches networks while any rule is set; called at start and whenever a rule changes. */
    fun register(ctx: Context) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { cm.unregisterNetworkCallback(intent(ctx)) }
        if (!active(ctx)) return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        runCatching { cm.registerNetworkCallback(request, intent(ctx)) }.onFailure { Vpn.note("Network rules: ${it.message}") }
    }

    /** Looks at the network now and turns the tunnel on or off if a rule says so. */
    suspend fun apply(ctx: Context) {
        if (!active(ctx) || Prefs.pauseUntil(ctx) > System.currentTimeMillis() || Vpn.permissionIntent(ctx) != null) return
        val wifi = onWifi(ctx)
        val name = if (wifi) ssid(ctx) else null
        val phase = Vpn.phase.value
        val up = phase == Vpn.Phase.ON || phase == Vpn.Phase.CONNECTING
        when (decide(wifi, name, Prefs.trustedWifi(ctx), Prefs.protectElsewhere(ctx), up, Prefs.offByRule(ctx))) {
            Action.OFF -> { Vpn.note("On trusted Wi-Fi \"$name\": VPN off"); if (Vpn.turn(false)) Prefs.setOffByRule(ctx, true) }
            Action.ON -> { Vpn.note(if (wifi) "Wi-Fi not trusted: VPN on" else "Mobile data: VPN on"); if (Vpn.turn(true)) Prefs.setOffByRule(ctx, false) }
            null -> {}
        }
    }
}

class NetworkRuleReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { NetworkRules.apply(ctx) } finally { pending.finish() }
        }
    }
}
