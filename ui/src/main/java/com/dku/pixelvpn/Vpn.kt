package com.dku.pixelvpn

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import com.wireguard.config.InetNetwork
import com.wireguard.config.Interface
import com.wireguard.config.Peer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger

/**
 * The tunnel, as the rest of the app sees it: one profile, one state, live counters.
 * WireGuard's Go backend runs in this process; Android keeps the process while the VPN is up.
 */
@SuppressLint("StaticFieldLeak") // only the application context is kept
object Vpn {
    enum class Phase { NO_PROFILE, OFF, CONNECTING, ON, DISCONNECTING }

    /** Counters while the tunnel is up. Rates are per second over the last reading. */
    data class Live(
        val rxRate: Long = 0, val txRate: Long = 0, val rx: Long = 0, val tx: Long = 0,
        val since: Long = 0, val handshakeAt: Long? = null,
        /** The last minute of (down, up) rates, oldest first, for the graph. */
        val history: List<Pair<Long, Long>> = emptyList(),
    )

    private lateinit var app: Context
    /** Loads WireGuard's native library on first use, not at app start. */
    private val backend by lazy { GoBackend(app) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    private val _phase = MutableStateFlow(Phase.NO_PROFILE)
    val phase = _phase.asStateFlow()
    private val _live = MutableStateFlow<Live?>(null)
    val live = _live.asStateFlow()
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log = _log.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    @Volatile var profile: Config? = null
        private set
    @Volatile private var upSince = 0L
    @Volatile private var stopping = false
    private var statsJob: Job? = null
    /** Screens showing live numbers; with none the counters are read twice a minute. */
    private val watchers = AtomicInteger()

    private val tunnel = object : Tunnel {
        override fun getName() = "vpn"
        override fun onStateChange(newState: Tunnel.State) {
            // Android revoked the VPN (another VPN app took over, or the owner turned it off there).
            if (newState == Tunnel.State.DOWN && !stopping && _phase.value == Phase.ON) {
                note("Android stopped the VPN")
                Prefs.setWantUp(app, false)
                _phase.value = Phase.OFF
                stopped()
            }
        }
    }

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        // Android's Always-on VPN (and its boot start) arrives here.
        GoBackend.setAlwaysOnCallback { scope.launch { note("Always-on VPN started the tunnel"); turn(true) } }
        profile = ProfileStore.load(app)
        _phase.value = if (profile == null) Phase.NO_PROFILE else Phase.OFF
    }

    fun note(line: String) {
        val time = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date())
        _log.update { (it + "$time  $line").takeLast(200) }
    }

    fun clearLog() { _log.value = emptyList() }
    fun clearError() { _error.value = null }

    /** Android's consent dialog, when this app may not yet run a VPN. */
    fun permissionIntent(ctx: Context) = VpnService.prepare(ctx)

    /** Imports a profile, replacing the old one; a running tunnel switches to it. */
    suspend fun replaceProfile(config: Config) = lock.withLock {
        withContext(Dispatchers.IO) {
            ProfileStore.save(app, config)
            profile = config
            note("Profile imported")
            if (_phase.value == Phase.NO_PROFILE) _phase.value = Phase.OFF
        }
    }.also { if (_phase.value == Phase.ON) reapply() }

    /** Turns the tunnel on or off. False when it could not (the reason is in [error]). */
    suspend fun turn(on: Boolean): Boolean = lock.withLock {
        withContext(Dispatchers.IO) {
            val base = profile ?: return@withContext false
            if (on) {
                if (_phase.value == Phase.ON) return@withContext true
                _phase.value = Phase.CONNECTING
                _error.value = null
                try {
                    backend.setState(tunnel, Tunnel.State.UP, effective(base))
                    upSince = System.currentTimeMillis()
                    Prefs.setWantUp(app, true)
                    _phase.value = Phase.ON
                    note("Connected")
                    started()
                    true
                } catch (e: Exception) {
                    _phase.value = Phase.OFF
                    _error.value = Errors.describe(e)
                    note("Could not connect: ${e.message ?: e.javaClass.simpleName}")
                    false
                }
            } else {
                if (_phase.value != Phase.ON && _phase.value != Phase.CONNECTING) return@withContext true
                _phase.value = Phase.DISCONNECTING
                stopping = true
                try {
                    backend.setState(tunnel, Tunnel.State.DOWN, null)
                } catch (e: Exception) {
                    note("Stopping: ${e.message}")
                } finally {
                    stopping = false
                }
                Prefs.setWantUp(app, false)
                _phase.value = Phase.OFF
                note("Disconnected")
                stopped()
                true
            }
        }
    }

    suspend fun toggle() = turn(_phase.value != Phase.ON && _phase.value != Phase.CONNECTING)

    /** Applies changed settings (local network, apps) to a running tunnel. */
    fun reapply() {
        scope.launch {
            lock.withLock {
                val base = profile ?: return@withLock
                if (_phase.value != Phase.ON) return@withLock
                runCatching { backend.setState(tunnel, Tunnel.State.UP, effective(base)) }
                    .onSuccess { note("Settings applied") }
                    .onFailure { _error.value = Errors.describe(it); note("Applying settings failed: ${it.message}") }
                Health.check()
            }
        }
    }

    /** Rebuilds the tunnel from scratch (watchdog). */
    private suspend fun restart() = lock.withLock {
        val base = profile ?: return@withLock
        note("No answer from the server for a minute; reconnecting")
        stopping = true
        try {
            runCatching { backend.setState(tunnel, Tunnel.State.DOWN, null) }
            runCatching { backend.setState(tunnel, Tunnel.State.UP, effective(base)) }
                .onFailure { note("Reconnect failed: ${it.message}") }
        } finally {
            stopping = false
        }
        Prefs.setLastRestart(app, System.currentTimeMillis())
    }

    /** Android's Always-on VPN and "Block connections without VPN", known only while the tunnel runs. */
    fun systemSettings(): Pair<Boolean, Boolean>? =
        if (_phase.value != Phase.ON) null
        else runCatching { backend.isAlwaysOn to backend.isLockdownEnabled }.getOrNull()

    /** The profile with the app's own settings applied: local network and apps that skip the VPN. */
    private fun effective(base: Config): Config {
        val i = base.`interface`
        val dns = i.dnsServers.toList()
        val ib = Interface.Builder().setKeyPair(i.keyPair).addAddresses(i.addresses).addDnsServers(dns).addDnsSearchDomains(i.dnsSearchDomains)
        i.listenPort.ifPresent { ib.setListenPort(it) }
        i.mtu.ifPresent { ib.setMtu(it) }
        // A package that is gone would make Android refuse the whole tunnel.
        ib.excludeApplications(Prefs.bypass(app).filter(::installed))
        val lan = Prefs.allowLan(app)
        val peers = base.peers.map { p ->
            val b = Peer.Builder().setPublicKey(p.publicKey)
            p.preSharedKey.ifPresent { b.setPreSharedKey(it) }
            p.endpoint.ifPresent { b.setEndpoint(it) }
            p.persistentKeepalive.ifPresent { b.setPersistentKeepalive(it) }
            val routes = Routes.allowed(p.allowedIps.map { it.toString() }, lan, dns.mapNotNull { it.hostAddress })
            b.addAllowedIps(routes.map(InetNetwork::parse)).build()
        }
        return Config.Builder().setInterface(ib.build()).addPeers(peers).build()
    }

    private fun installed(pkg: String) =
        runCatching { app.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0)) }.isSuccess

    // ---- live counters ----------------------------------------------------------------

    /** A screen that shows rates: counters every second while at least one is open. */
    fun watch() { watchers.incrementAndGet() }
    fun unwatch() { watchers.updateAndGet { (it - 1).coerceAtLeast(0) } }

    private fun started() {
        statsJob?.cancel()
        _live.value = Live(since = upSince)
        statsJob = scope.launch { sample() }
        Health.check()
        Widgets.refresh(app)
    }

    private fun stopped() {
        statsJob?.cancel()
        statsJob = null
        _live.value = null
        Health.reset()
        Widgets.refresh(app)
    }

    private suspend fun sample() {
        var prev: Rates.Reading? = null
        var lastRxAt: Long? = null
        var lastTxAt: Long? = null
        while (scope.isActive && _phase.value == Phase.ON) {
            val stats = runCatching { backend.getStatistics(tunnel) }.getOrNull()
            if (stats != null) {
                val now = System.currentTimeMillis()
                val reading = Rates.Reading(stats.totalRx(), stats.totalTx(), now)
                val (rxRate, txRate) = Rates.between(prev, reading)
                Prefs.addUsage(app, Usage.monthKey(now), Rates.added(prev, reading))
                if (prev == null || reading.rx > prev.rx) lastRxAt = now
                if (prev != null && reading.tx > prev.tx) lastTxAt = now
                val handshake = stats.peers().mapNotNull { stats.peer(it)?.latestHandshakeEpochMillis() }.maxOrNull()?.takeIf { it > 0 }
                _live.update { old ->
                    val history = ((old?.history ?: emptyList()) + (rxRate to txRate)).takeLast(60)
                    Live(rxRate, txRate, reading.rx, reading.tx, upSince, handshake, history)
                }
                prev = reading
                if (Watchdog.shouldRestart(now, lastTxAt, lastRxAt, handshake, upSince, networkUsable(), Prefs.lastRestart(app))) {
                    restart()
                    prev = null
                }
            }
            delay(if (watchers.get() > 0) 1_000 else 30_000)
        }
    }

    /** A working network under the tunnel (Wi-Fi or mobile data that Android validated). */
    @Suppress("DEPRECATION") // allNetworks: the only way to see the networks under a VPN
    private fun networkUsable(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.allNetworks.any { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@any false
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    }
}

/** Plain-language reasons for a failed connect. */
object Errors {
    fun describe(e: Throwable): String {
        val name = e.javaClass.simpleName
        val reason = (e as? com.wireguard.android.backend.BackendException)?.reason?.name ?: ""
        return when {
            reason == "VPN_NOT_AUTHORIZED" -> "Allow this app to run a VPN, then try again."
            reason == "UNABLE_TO_START_VPN" -> "Android couldn't start the VPN. Another VPN app may be active."
            reason == "DNS_RESOLUTION_FAILURE" -> "Couldn't find the server. Check your connection."
            name.contains("Timeout") -> "The server didn't answer in time."
            else -> "Couldn't connect. Try again."
        }
    }
}
