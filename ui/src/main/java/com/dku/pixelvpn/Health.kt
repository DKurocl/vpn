package com.dku.pixelvpn

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import java.net.Inet6Address
import java.net.InetAddress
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
    enum class State { IDLE, CHECKING, PROTECTED, PROBLEM, STALE }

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
        val elapsedAt: Long = 0,
        val rechecking: Boolean = false,
        val dnsConfig: String? = null,
        val ipv6Route: Boolean? = null,
        val ipv4Verified: Boolean = state == State.PROTECTED,
    ) {
        fun checking() = Check(State.CHECKING, rechecking = state == State.PROTECTED || state == State.STALE || rechecking)
        val unexpectedExit get() = state == State.PROBLEM && exitIp != null && !ipv4Verified
        fun expired(now: Long) = state == State.PROTECTED &&
            now - elapsedAt !in 0L until CHECK_LIFETIME_MS
    }

    private const val CHECK_LIFETIME_MS = 10 * 60_000L

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _check = MutableStateFlow(Check())
    val check = _check.asStateFlow()
    private var job: Job? = null
    private var registered = false
    private val cm get() = app.getSystemService(ConnectivityManager::class.java)

    private data class Route(val network: Network, val transport: String?, val validated: Boolean)
    internal data class Link(val dns: Set<InetAddress>, val privateDns: Boolean, val ipv6Route: Boolean) {
        constructor(props: LinkProperties) : this(props.dnsServers.toSet(), props.isPrivateDnsActive,
            props.routes.any { it.isDefaultRoute && it.destination.address is Inet6Address })
    }

    private class Monitor : ConnectivityManager.NetworkCallback() {
        private var link: Link? = null

        override fun onLinkPropertiesChanged(network: Network, props: LinkProperties) {
            if (this !== networks) return
            val next = Link(props)
            synchronized(Health) {
                if (!registered || network != last?.network || link == next) return
                val changed = link != null
                link = next
                if (changed) check()
            }
        }

        private var last: Route? = null

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val route = Route(network, transport(caps), caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            synchronized(Health) {
                if (!registered || route == last) return
                last = route
                check()
            }
        }

        override fun onLost(network: Network) {
            synchronized(Health) {
                if (!registered || network != last?.network) return
                last = null
                link = null
                check()
            }
        }

        val network get() = last?.network
        fun clear() { last = null; link = null }
    }

    // The default VPN Network can stay unchanged when the physical Wi-Fi changes.
    private val networks = Monitor()
    private val physical = Monitor()

    @Synchronized
    fun physicalNetwork(): Network? = physical.network

    fun init(ctx: Context) { app = ctx.applicationContext }

    @Synchronized
    fun reset() {
        job?.cancel()
        job = null
        if (registered) {
            registered = false
            for (monitor in listOf(networks, physical)) {
                try {
                    cm.unregisterNetworkCallback(monitor)
                } catch (e: IllegalArgumentException) {
                    Vpn.note("Network callback already unregistered")
                }
                monitor.clear()
            }
        }
        _check.value = Check()
    }

    /** Expire the badge without sending periodic background traffic. */
    @Synchronized
    fun refreshIfNeeded(visible: Boolean = true) {
        if (Vpn.phase.value != Vpn.Phase.ON) return
        val result = _check.value
        if (result.state != State.STALE && !result.expired(SystemClock.elapsedRealtime())) return
        if (visible) check()
        else if (result.state != State.STALE) _check.value = Check(State.STALE)
    }

    @Synchronized
    fun onHandshake() {
        val result = _check.value
        if (result.state == State.PROBLEM && !result.unexpectedExit && !result.portal) check()
    }

    @Synchronized
    fun noHandshake() {
        if (Vpn.phase.value != Vpn.Phase.ON) return
        val result = _check.value
        if (result.unexpectedExit || result.portal || result.ipv4Verified) return
        job?.cancel()
        _check.value = Check(State.PROBLEM, result.transport,
            message = "No response from your server on any port.", at = System.currentTimeMillis(),
            elapsedAt = SystemClock.elapsedRealtime())
    }

    /** A fresh check, after a short pause so a new route has settled. */
    @Synchronized
    fun check() {
        if (Vpn.phase.value != Vpn.Phase.ON) return
        if (!registered) {
            try {
                cm.registerDefaultNetworkCallback(networks)
                registered = true
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build()
                cm.registerBestMatchingNetworkCallback(request, physical, Handler(Looper.getMainLooper()))
            } catch (e: RuntimeException) {
                reset()
                Vpn.note("Network monitoring failed: ${e.javaClass.simpleName}")
                _check.value = Check(State.PROBLEM, message = "Couldn't monitor network changes. Try again.", elapsedAt = SystemClock.elapsedRealtime())
                return
            }
        }
        job?.cancel()
        _check.value = _check.value.checking()
        job = scope.launch {
            delay(700)
            val profile = Vpn.profile
            val expected = profile?.peers?.firstOrNull()?.endpoint?.orElse(null)?.host
            val resolvers = profile?.`interface`?.dnsServers.orEmpty().toSet()
            val network = cm.activeNetwork
            val transport = transport(cm.getNetworkCapabilities(network))
            val result = try {
                val result = inspect(network, expected, transport)
                if (network == null || result.dns == null) result
                else checkLink(result, resolvers, cm.getLinkProperties(network)?.let(::Link))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Vpn.note("Route check failed: ${e.javaClass.simpleName}")
                Check(State.PROBLEM, transport, message = "Couldn't run the check. Try again.")
            }.copy(at = System.currentTimeMillis(), elapsedAt = SystemClock.elapsedRealtime())
            val probe = network != null && result.dns == true
            if (!publish(network, result.copy(diagnosticsPending = probe))) return@launch
            Vpn.note(
                when (result.state) {
                    State.PROTECTED -> "Check: protected via ${result.exitIp} (${result.place ?: "unknown place"})"
                    else -> "Check: ${result.message}"
                },
            )
            // A failed IPv6 request alone does not establish a leak.
            if (probe) {
                try {
                    val details = coroutineScope {
                        val ipv6 = async {
                            if (result.ipv6Route != true) "No verified VPN route"
                            else ipv6Exit(fetch(network, "https://[2606:4700:4700::1111]/cdn-cgi/trace"))
                                ?.let { "Observed exit · $it" } ?: "VPN route present · No verified response"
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
                message = if (portal) "This Wi-Fi wants you to sign in first." else "VPN is on, but websites may not load.")
        }

        return verifyExit(expected, transport) { url -> fetch(network, url) }
    }

    /** DNS lookup success alone says nothing about which resolvers Android assigned to the VPN. */
    internal fun checkLink(result: Check, expected: Set<InetAddress>, link: Link?): Check {
        val reason = when {
            link == null -> "Android hasn't reported the VPN routes yet."
            expected.isEmpty() -> "No DNS server in the profile. Add DNS to the WireGuard profile."
            link.dns != expected -> "Android's VPN DNS servers differ from your profile."
            !link.ipv6Route -> "Android hasn't confirmed an IPv6 route through VPN."
            else -> null
        }
        val config = when {
            link == null -> "Configuration unavailable"
            expected.isEmpty() -> "No profile DNS"
            link.dns != expected -> "Servers differ from profile"
            else -> "Servers match profile"
        } + if (link?.privateDns == true) " · Private DNS active" else ""
        val warn = reason != null && result.state == State.PROTECTED
        return result.copy(state = if (warn) State.PROBLEM else result.state,
            message = if (warn) reason else result.message, dnsConfig = config, ipv6Route = link?.ipv6Route)
    }

    /** Accept only a numeric IPv6 address in the trace. Never resolve a response as a hostname. */
    internal fun ipv6Exit(trace: String?): String? {
        val ip = trace?.lineSequence()?.singleOrNull { it.startsWith("ip=") }?.drop(3)?.trim() ?: return null
        if (ip.length !in 2..39 || ':' !in ip || !ip.matches(Regex("[0-9a-fA-F:]+"))) return null
        return try {
            ip.takeIf { InetAddress.getByName(ip) is Inet6Address }
        } catch (_: UnknownHostException) {
            null
        }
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
                ip == null -> "VPN is on, but we couldn't verify your public IP."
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

    private fun transport(caps: NetworkCapabilities?): String? = when {
        caps == null -> null
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> null
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        else -> null
    }
}

/** What the app shows as its one status: tunnel phase and the check together. Pure, unit-tested. */
object Status {
    enum class Kind { LOADING, SETUP, OFF, CONNECTING, CHECKING, PROTECTED, PROBLEM, STALE, DISCONNECTING, PAUSING, PAUSED }

    fun of(phase: Vpn.Phase, check: Health.State): Kind = when (phase) {
        Vpn.Phase.LOADING -> Kind.LOADING
        Vpn.Phase.NO_PROFILE -> Kind.SETUP
        Vpn.Phase.OFF -> Kind.OFF
        Vpn.Phase.CONNECTING -> Kind.CONNECTING
        Vpn.Phase.DISCONNECTING -> Kind.DISCONNECTING
        Vpn.Phase.PAUSING -> Kind.PAUSING
        Vpn.Phase.PAUSED -> Kind.PAUSED
        Vpn.Phase.ON -> when (check) {
            Health.State.PROTECTED -> Kind.PROTECTED
            Health.State.PROBLEM -> Kind.PROBLEM
            Health.State.STALE -> Kind.STALE
            else -> Kind.CHECKING
        }
    }

    fun headline(k: Kind, check: Health.Check) = when (k) {
        Kind.LOADING -> "Loading…"
        Kind.SETUP -> "Set up your VPN"
        Kind.OFF -> "Not protected"
        Kind.CONNECTING -> "Connecting…"
        Kind.CHECKING -> "Checking route"
        Kind.PROTECTED -> "Protected"
        Kind.PROBLEM -> when {
            check.portal -> "Sign in to Wi-Fi"
            check.unexpectedExit -> "Unexpected exit IP"
            check.dns == false -> "DNS not responding"
            check.dns == true && check.exitIp == null -> "IP check failed"
            else -> "Not verified"
        }
        Kind.STALE -> "VPN on"
        Kind.DISCONNECTING -> "Disconnecting…"
        Kind.PAUSING -> "Pausing…"
        Kind.PAUSED -> "Paused"
    }

    /** Short form for the Quick Settings tile and the small widget. */
    fun short(k: Kind, check: Health.Check) = when (k) {
        Kind.LOADING -> "Loading…"
        Kind.SETUP -> "Set up"
        Kind.OFF -> "Off"
        Kind.CONNECTING -> "Connecting"
        Kind.CHECKING -> "Checking"
        Kind.PROTECTED -> "Protected"
        Kind.PROBLEM -> when {
            check.unexpectedExit -> "IP mismatch"
            check.dns == false && !check.portal -> "DNS failed"
            else -> headline(k, check)
        }
        Kind.STALE -> "VPN on"
        Kind.DISCONNECTING -> "Stopping"
        Kind.PAUSING -> "Pausing"
        Kind.PAUSED -> "Paused"
    }

    val Kind.on get() = this == Kind.PROTECTED || this == Kind.CHECKING || this == Kind.PROBLEM || this == Kind.STALE

    val Kind.busy get() = this == Kind.LOADING || stopping
    val Kind.stopping get() = this == Kind.DISCONNECTING || this == Kind.PAUSING

    /** The switch reflects the requested state. Only PROTECTED means the route was verified. */
    val Kind.switchOn get() = on || this == Kind.CONNECTING

    fun acceptsSwitch(k: Kind, requested: Boolean) =
        k != Kind.SETUP && !k.busy && requested != k.switchOn

    // Home has a separate Resume button. A single switch on a widget can only resume.
    fun switchAction(k: Kind) = if (k == Kind.PAUSED) "Resume now" else action(k)

    fun action(k: Kind) = when (k) {
        Kind.LOADING -> "Loading…"
        Kind.SETUP -> "Import profile"
        Kind.OFF -> "Connect"
        Kind.PAUSED -> "Resume"
        Kind.CONNECTING -> "Cancel"
        Kind.DISCONNECTING -> "Stopping"
        Kind.PAUSING -> "Pausing"
        Kind.PROTECTED, Kind.CHECKING, Kind.PROBLEM, Kind.STALE -> "Disconnect"
    }
}
