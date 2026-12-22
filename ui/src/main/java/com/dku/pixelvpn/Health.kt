package com.dku.pixelvpn

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.URI

/**
 * Proof that traffic really leaves through the server: the exit IP and city (Cloudflare's trace,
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
        val city: String? = null,
        val dns: Boolean? = null,
        /** "Through the server" when the server has IPv6, "Blocked" when it has none: never around the tunnel. */
        val ipv6: String? = null,
        val latencyMs: Long? = null,
        val message: String? = null,
        /** This Wi-Fi wants a sign-in page first (hotels, stations): pausing lets Android show it. */
        val portal: Boolean = false,
        val at: Long = 0,
    )

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _check = MutableStateFlow(Check())
    val check = _check.asStateFlow()
    private var job: Job? = null
    private var lastNetwork: Pair<Network, String?>? = null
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
        if (registered) { runCatching { cm.unregisterNetworkCallback(networks) }; registered = false }
        lastNetwork = null
        _check.value = Check()
    }

    /** A fresh check, after a short pause so a new route has settled. */
    @Synchronized
    fun check() {
        if (Vpn.phase.value != Vpn.Phase.ON) return
        if (!registered) { runCatching { cm.registerDefaultNetworkCallback(networks) }; registered = true }
        job?.cancel()
        val transport = underlyingTransport()
        _check.value = Check(State.CHECKING, transport)
        job = scope.launch {
            delay(700)
            val expected = Vpn.profile?.peers?.firstOrNull()?.endpoint?.orElse(null)?.host
            val result = runCatching { inspect(expected, transport) }.getOrElse {
                Check(State.PROBLEM, transport, message = "Couldn't run the check. Try again.")
            }
            // A blocking HTTP request can finish after a disconnect or another route check.
            synchronized(this@Health) {
                coroutineContext.ensureActive()
                _check.value = result.copy(at = System.currentTimeMillis())
            }
            Vpn.note(
                when (result.state) {
                    State.PROTECTED -> "Check: protected via ${result.exitIp} (${result.place ?: "unknown place"})"
                    else -> "Check: ${result.message}"
                },
            )
        }
    }

    private fun inspect(expected: String?, transport: String?): Check {
        val network = cm.activeNetwork
        val caps = cm.getNetworkCapabilities(network)
        if (network == null || caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) {
            val portal = cm.allNetworksCaps().any { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) }
            return Check(State.PROBLEM, transport, portal = portal,
                message = if (portal) "This Wi-Fi wants you to sign in first." else "Android hasn't routed traffic into the VPN yet.")
        }
        val dns = listOf("one.one.one.one", "api.ipify.org").any { host -> runCatching { network.getAllByName(host).isNotEmpty() }.getOrDefault(false) }
        if (!dns) {
            val portal = cm.allNetworksCaps().any { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) }
            return Check(State.PROBLEM, transport, dns = false, portal = portal,
                message = if (portal) "This Wi-Fi wants you to sign in first." else "DNS doesn't answer through the VPN.")
        }

        val trace = fetch(network, "https://one.one.one.one/cdn-cgi/trace")?.lineSequence()
            ?.mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1].trim() } }?.toMap().orEmpty()
        var ip = trace["ip"]
        if (ip != expected) fetch(network, "https://api.ipify.org")?.trim()?.takeIf { it.isNotEmpty() }?.let { ip = it }
        val place = Places.describe(trace["loc"], trace["colo"])
        val ipv6 = if (fetch(network, "https://[2606:4700:4700::1111]/cdn-cgi/trace") != null) "Through the server" else "Blocked"
        val latency = latency(network)
        val ok = ip != null && ip == expected
        return Check(
            state = if (ok) State.PROTECTED else State.PROBLEM,
            transport = transport, exitIp = ip, place = place, city = Places.city(trace["colo"]), dns = true,
            ipv6 = ipv6, latencyMs = latency,
            message = when {
                ok -> null
                ip == null -> "The IP check didn't answer."
                else -> "Traffic leaves through $ip, not your server."
            },
        )
    }

    /** TCP connect time to Cloudflare through the tunnel, best of three, ms. */
    private fun latency(network: Network): Long? = (1..3).mapNotNull {
        runCatching {
            network.socketFactory.createSocket().use { s ->
                val t = System.nanoTime()
                s.connect(InetSocketAddress(Inet4Address.getByName("1.1.1.1"), 443), 3000)
                (System.nanoTime() - t) / 1_000_000
            }
        }.getOrNull()
    }.minOrNull()

    private fun fetch(network: Network, url: String): String? = runCatching {
        val c = network.openConnection(URI(url).toURL()) as HttpURLConnection
        try {
            c.connectTimeout = 5_000; c.readTimeout = 5_000; c.instanceFollowRedirects = false
            if (c.responseCode != 200) null else c.inputStream.use { String(it.readNBytes(4096)) }
        } finally {
            c.disconnect()
        }
    }.getOrNull()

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
    enum class Kind { SETUP, OFF, CONNECTING, CHECKING, PROTECTED, PROBLEM, DISCONNECTING, PAUSED }

    fun of(phase: Vpn.Phase, check: Health.State): Kind = when (phase) {
        Vpn.Phase.NO_PROFILE -> Kind.SETUP
        Vpn.Phase.OFF -> Kind.OFF
        Vpn.Phase.CONNECTING -> Kind.CONNECTING
        Vpn.Phase.DISCONNECTING -> Kind.DISCONNECTING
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
        Kind.PAUSED -> "Paused"
    }

    /** Short form for the Quick Settings tile and the small widget. */
    fun short(k: Kind) = when (k) {
        Kind.SETUP -> "Set up"
        Kind.OFF -> "Off"
        Kind.CONNECTING -> "Connecting"
        Kind.CHECKING -> "Checking"
        Kind.PROTECTED -> "Protected"
        Kind.PROBLEM -> "Check"
        Kind.DISCONNECTING -> "Stopping"
        Kind.PAUSED -> "Paused"
    }

    val Kind.on get() = this == Kind.PROTECTED || this == Kind.CHECKING || this == Kind.PROBLEM

    /** The switch reflects the requested state. Only PROTECTED means the route was verified. */
    val Kind.switchOn get() = on || this == Kind.CONNECTING

    fun acceptsSwitch(k: Kind, requested: Boolean) =
        k != Kind.SETUP && k != Kind.DISCONNECTING && requested != k.switchOn

    fun action(k: Kind) = when (k) {
        Kind.SETUP -> "Import profile"
        Kind.OFF -> "Connect"
        Kind.PAUSED -> "Resume now"
        Kind.CONNECTING -> "Cancel"
        Kind.DISCONNECTING -> "Stopping"
        Kind.PROTECTED, Kind.CHECKING, Kind.PROBLEM -> "Disconnect"
    }
}
