package com.dku.pixelvpn

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.URI
import java.net.UnknownHostException

/**
 * Proof that traffic really leaves through the server: the exit IP and country (Cloudflare's trace,
 * ipify as a fallback), DNS through the tunnel, what happens to IPv6, and the round trip to
 * the internet. Runs when the tunnel comes
 * up, when Android switches networks under it, and on request.
 */
@SuppressLint("StaticFieldLeak") // only the application context is kept
object Health {
    enum class State { IDLE, CHECKING, PROTECTED, PROBLEM }

    data class Check(
        val state: State = State.IDLE,
        val transport: String? = null,
        val exitIp: String? = null,
        val place: String? = null,
        val dns: Boolean? = null,
        /** A failed HTTPS probe cannot distinguish a blocked route from an unavailable endpoint. */
        val ipv6: String? = null,
        val latencyMs: Long? = null,
        val message: String? = null,
        /** This Wi-Fi wants a sign-in page first (hotels, stations): pausing lets Android show it. */
        val portal: Boolean = false,
        val at: Long = 0,
        val diagnosticsPending: Boolean = false,
    )

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _check = MutableStateFlow(Check())
    val check = _check.asStateFlow()
    private var job: Job? = null
    @Volatile private var lastNetwork: Pair<Network, String?>? = null
    private var registered = false

    private val cm get() = app.getSystemService(ConnectivityManager::class.java)

    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val signature = network to transport(caps)
            if (signature != lastNetwork) {
                val first = lastNetwork == null
                lastNetwork = signature
                if (!first) { Vpn.note("Network changed to ${signature.second ?: "another network"}"); check() }
            }
        }
        override fun onLost(network: Network) {
            // Keep the old signature so a replacement network also triggers a check.
            if (network == lastNetwork?.first) check()
        }
    }

    fun init(ctx: Context) { app = ctx.applicationContext }

    @Synchronized
    fun reset() {
        job?.cancel()
        job = null
        if (registered) {
            try {
                cm.unregisterNetworkCallback(networks)
            } catch (e: IllegalArgumentException) {
                Vpn.note("Network callback already unregistered")
            }
            registered = false
        }
        lastNetwork = null
        _check.value = Check()
    }

    /** A fresh check, after a short pause so a new route has settled. */
    @Synchronized
    fun check() {
        if (Vpn.phase.value != Vpn.Phase.ON) return
        if (!registered) {
            try {
                cm.registerDefaultNetworkCallback(networks)
                registered = true
            } catch (e: RuntimeException) {
                Vpn.note("Network monitoring failed: ${e.javaClass.simpleName}")
                _check.value = Check(State.PROBLEM, message = "Couldn't monitor network changes. Try again.")
                return
            }
        }
        job?.cancel()
        _check.value = Check(State.CHECKING)
        job = scope.launch {
            delay(700)
            val expected = Vpn.profile?.peers?.firstOrNull()?.endpoint?.orElse(null)?.host
            val network = cm.activeNetwork
            val transport = underlyingTransport()
            val result = try {
                inspect(network, expected, transport)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Vpn.note("Route check failed: ${e.javaClass.simpleName}")
                Check(State.PROBLEM, transport, message = "Couldn't run the check. Try again.")
            }.copy(at = System.currentTimeMillis())
            val probe = network != null && result.dns == true
            if (!publish(network, result.copy(diagnosticsPending = probe))) return@launch
            Vpn.note(
                when (result.state) {
                    State.PROTECTED -> "Check: protected via ${result.exitIp} (${result.place ?: "unknown place"})"
                    else -> "Check: ${result.message}"
                },
            )
            // Neither of these optional probes determines whether the exit IP matches.
            if (probe) {
                try {
                    val details = coroutineScope {
                        val ipv6 = async {
                            val trace = fetch(network, "https://[2606:4700:4700::1111]/cdn-cgi/trace")
                            if (trace != null) "Reachable via VPN" else "Not verified"
                        }
                        result.copy(latencyMs = latency(network), ipv6 = ipv6.await())
                    }
                    publish(network, details)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RuntimeException) {
                    Vpn.note("Diagnostics unavailable: ${e.javaClass.simpleName}")
                    publish(network, result)
                }
            }
        }
    }

    private suspend fun publish(network: Network?, result: Check): Boolean {
        val context = currentCoroutineContext()
        context.ensureActive()
        val current = cm.activeNetwork
        synchronized(this) {
            context.ensureActive()
            if (Vpn.phase.value != Vpn.Phase.ON) return false
            if (network != current) {
                check()
                return false
            }
            _check.value = result
            return true
        }
    }

    private suspend fun inspect(network: Network?, expected: String?, transport: String?): Check {
        val caps = cm.getNetworkCapabilities(network)
        if (network == null || caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true ||
            caps.ownerUid != android.os.Process.myUid()) {
            val portal = cm.allNetworksCaps().any { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) }
            return Check(State.PROBLEM, transport, portal = portal,
                message = if (portal) "This Wi-Fi wants you to sign in first." else "Android hasn't routed traffic into the VPN yet.")
        }
        val dns = listOf("one.one.one.one", "api.ipify.org").any { host ->
            currentCoroutineContext().ensureActive()
            try {
                network.getAllByName(host).isNotEmpty()
            } catch (_: UnknownHostException) {
                false
            }
        }
        if (!dns) {
            val portal = cm.allNetworksCaps().any { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) }
            return Check(State.PROBLEM, transport, dns = false, portal = portal,
                message = if (portal) "This Wi-Fi wants you to sign in first." else "DNS doesn't answer through the VPN.")
        }

        return verifyExit(expected, transport) { url -> fetch(network, url) }
    }

    internal suspend fun verifyExit(expected: String?, transport: String?, request: suspend (String) -> String?): Check {
        val trace = request("https://one.one.one.one/cdn-cgi/trace")?.lineSequence()
            ?.mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1].trim() } }?.toMap().orEmpty()
        // A second service must never override evidence of a different IPv4 exit.
        val observed = trace["ip"]?.takeIf(ProfileRules::isIpv4)
        val ip = observed ?: run {
            currentCoroutineContext().ensureActive()
            request("https://api.ipify.org")?.trim()?.takeIf(ProfileRules::isIpv4)
        }
        val place = if (observed != null) exitCountry(trace["loc"]) else null
        val ok = ip != null && ip == expected
        return Check(
            state = if (ok) State.PROTECTED else State.PROBLEM,
            transport = transport, exitIp = ip, place = place, dns = true,
            message = when {
                ok -> null
                ip == null -> "The IP check didn't answer."
                else -> "The public IP ($ip) differs from your server address."
            },
        )
    }

    /** TCP connect time to Cloudflare through the tunnel, best of three, ms. */
    private suspend fun latency(network: Network): Long? = (1..3).mapNotNull {
        currentCoroutineContext().ensureActive()
        try {
            network.socketFactory.createSocket().use { s ->
                val t = System.nanoTime()
                s.connect(InetSocketAddress(Inet4Address.getByName("1.1.1.1"), 443), 3000)
                (System.nanoTime() - t) / 1_000_000
            }
        } catch (_: IOException) {
            null
        }
    }.minOrNull()

    private suspend fun fetch(network: Network, url: String): String? {
        currentCoroutineContext().ensureActive()
        return try {
            val c = network.openConnection(URI(url).toURL()) as HttpURLConnection
            try {
                c.connectTimeout = 5_000
                c.readTimeout = 5_000
                c.instanceFollowRedirects = false
                if (c.responseCode != 200) null else c.inputStream.use { String(it.readNBytes(4096)) }
            } finally {
                c.disconnect()
            }
        } catch (_: IOException) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun ConnectivityManager.allNetworksCaps() = allNetworks.mapNotNull { getNetworkCapabilities(it) }

    /** Wi-Fi or mobile data under the tunnel. */
    fun underlyingTransport(): String? {
        val caps = cm.allNetworksCaps().filter { !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
        return caps.firstNotNullOfOrNull { transport(it) }
    }

    private fun transport(caps: NetworkCapabilities?): String? = when {
        caps == null -> null
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        else -> null
    }
}

/** What the app shows as its one status: tunnel phase and the check together. Pure, unit-tested. */
object Status {
    enum class Kind { SETUP, OFF, CONNECTING, CHECKING, PROTECTED, PROBLEM, DISCONNECTING, PAUSING, PAUSED }

    fun of(phase: Vpn.Phase, check: Health.State): Kind = when (phase) {
        Vpn.Phase.NO_PROFILE -> Kind.SETUP
        Vpn.Phase.OFF -> Kind.OFF
        Vpn.Phase.CONNECTING -> Kind.CONNECTING
        Vpn.Phase.DISCONNECTING -> Kind.DISCONNECTING
        Vpn.Phase.PAUSING -> Kind.PAUSING
        Vpn.Phase.PAUSED -> Kind.PAUSED
        Vpn.Phase.ON -> when (check) {
            Health.State.PROTECTED -> Kind.PROTECTED
            Health.State.PROBLEM -> Kind.PROBLEM
            else -> Kind.CHECKING
        }
    }

    fun headline(k: Kind) = when (k) {
        Kind.SETUP -> "Set up your VPN"
        Kind.OFF -> "Not protected"
        Kind.CONNECTING -> "Connecting…"
        Kind.CHECKING -> "Checking route"
        Kind.PROTECTED -> "Protected"
        Kind.PROBLEM -> "Not verified"
        Kind.DISCONNECTING -> "Disconnecting…"
        Kind.PAUSING -> "Pausing…"
        Kind.PAUSED -> "Paused"
    }

    /** Short form for the Quick Settings tile and the small widget. */
    fun short(k: Kind) = when (k) {
        Kind.SETUP -> "Set up"
        Kind.OFF -> "Off"
        Kind.CONNECTING -> "Connecting"
        Kind.CHECKING -> "Checking"
        Kind.PROTECTED -> "Protected"
        Kind.PROBLEM -> "Not verified"
        Kind.DISCONNECTING -> "Stopping"
        Kind.PAUSING -> "Pausing"
        Kind.PAUSED -> "Paused"
    }

    val Kind.on get() = this == Kind.PROTECTED || this == Kind.CHECKING || this == Kind.PROBLEM

    val Kind.stopping get() = this == Kind.DISCONNECTING || this == Kind.PAUSING

    /** The switch reflects the requested state. Only PROTECTED means the route was verified. */
    val Kind.switchOn get() = on || this == Kind.CONNECTING

    fun acceptsSwitch(k: Kind, requested: Boolean) =
        k != Kind.SETUP && !k.stopping && requested != k.switchOn

    // Home has a separate Resume button. A single switch on a widget can only resume.
    fun switchAction(k: Kind) = if (k == Kind.PAUSED) "Resume now" else action(k)

    fun action(k: Kind) = when (k) {
        Kind.SETUP -> "Import profile"
        Kind.OFF -> "Connect"
        Kind.PAUSED -> "Turn off VPN"
        Kind.CONNECTING -> "Cancel"
        Kind.DISCONNECTING -> "Stopping"
        Kind.PAUSING -> "Pausing"
        Kind.PROTECTED, Kind.CHECKING, Kind.PROBLEM -> "Disconnect"
    }
}
