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
import com.wireguard.config.InetEndpoint
import com.wireguard.config.InetNetwork
import com.wireguard.config.Interface
import com.wireguard.config.Peer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.DateFormat
import java.util.Date

/**
 * The tunnel, as the rest of the app sees it: one profile, one state, live counters.
 * WireGuard's Go backend runs in this process; Android keeps the process while the VPN is up.
 */
@SuppressLint("StaticFieldLeak") // only the application context is kept
object Vpn {
    enum class Phase { NO_PROFILE, OFF, CONNECTING, ON, DISCONNECTING, PAUSING, PAUSED }

    /** Counters while the tunnel is up. Rates are per second over the last reading. */
    data class Live(
        val rxRate: Long = 0, val txRate: Long = 0, val rx: Long = 0, val tx: Long = 0,
        val since: Long = 0, val handshakeAt: Long? = null,
        /** The last minute of (down, up) rates, oldest first, for the graph. */
        val history: List<Rates.Sample> = emptyList(),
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

    private val _server = MutableStateFlow<String?>(null)
    val server = _server.asStateFlow()
    @Volatile var profile: Config? = null
        private set(value) {
            field = value
            _server.value = value?.peers?.firstOrNull()?.endpoint?.orElse(null)?.toString()
        }
    @Volatile private var upSince = 0L
    @Volatile private var stopping = false
    private var statsJob: Job? = null
    private var portJob: Job? = null
    private val sampling = Sampling()

    private val tunnel = object : Tunnel {
        override fun getName() = "vpn"
        override fun onStateChange(newState: Tunnel.State) {
            // Android revoked the VPN (another VPN app took over, or the owner turned it off there).
            if (newState == Tunnel.State.DOWN && !stopping && _phase.value == Phase.ON) {
                note("Android stopped the VPN")
                Prefs.setWantUp(app, false)
                _phase.value = Phase.OFF
                stopped()
                Notices.dropped(app, "Android turned it off, or another VPN app took over.")
            }
        }
    }

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        // Android's Always-on VPN (and its boot start) arrives here.
        GoBackend.setAlwaysOnCallback {
            scope.launch { restore(app, alwaysOn = true) }
        }
        profile = ProfileStore.load(app)
        val paused = Prefs.pauseUntil(app)
        _phase.value = when {
            profile == null -> Phase.NO_PROFILE
            paused > System.currentTimeMillis() -> { PauseReceiver.schedule(app, paused); Phase.PAUSED }
            else -> Phase.OFF
        }
        // Observe transitions too, including failed connects and cancelled pauses.
        scope.launch {
            combine(phase, Health.check) { _, _ -> Widgets.refresh(app) }.collect()
        }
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
            portJob?.cancel()
            Prefs.setPort(app, null)
            profile = config
            note("Profile imported")
            if (_phase.value == Phase.NO_PROFILE) _phase.value = Phase.OFF
        }
    }.also { if (_phase.value == Phase.ON) reapply() }

    /** Recheck under lock so a delayed disconnect cannot cancel a timed pause. */
    suspend fun turnFromSwitch(on: Boolean) = lock.withLock {
        val current = Status.of(_phase.value, Health.check.value.state)
        if (Status.acceptsSwitch(current, on)) changeState(on, trustedWifi = false)
    }

    suspend fun turn(on: Boolean): Boolean = lock.withLock {
        changeState(on, trustedWifi = false)
    }

    // Automatic requests must not cancel a pause that began while waiting for the lock.
    suspend fun restore(ctx: Context, alwaysOn: Boolean = false) = lock.withLock {
        if (!alwaysOn && !Prefs.wantUp(ctx)) return@withLock
        val until = Prefs.pauseUntil(ctx)
        if (until > System.currentTimeMillis()) {
            // Rebuild the countdown and its action after reboot or package replacement.
            if (!alwaysOn) Notices.showPause(ctx, until)
            return@withLock
        }
        if (permissionIntent(ctx) != null) return@withLock
        if (!changeState(true, trustedWifi = false)) Notices.dropped(ctx, _error.value ?: "Couldn't reconnect.")
    }

    suspend fun applyNetworkRules() = lock.withLock {
        when (NetworkRules.currentAction(app, _phase.value)) {
            NetworkRules.Action.OFF -> changeState(false, trustedWifi = true)
            NetworkRules.Action.ON -> changeState(true, trustedWifi = false)
            null -> return@withLock
        }
    }

    /** Called under lock. Returns false when the requested state could not be reached. */
    private suspend fun changeState(on: Boolean, trustedWifi: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            val base = profile ?: return@withContext false
            if (on) {
                if (_phase.value == Phase.ON) return@withContext true
                // A migrated profile may predate full-tunnel validation at import.
                base.profileProblem()?.let {
                    _error.value = it
                    return@withContext false
                }
                if (Prefs.pauseUntil(app) != 0L) endPause(wantUp = true)
                _phase.value = Phase.CONNECTING
                _error.value = null
                try {
                    backend.setState(tunnel, Tunnel.State.UP, effective(base))
                    upSince = System.currentTimeMillis()
                    Prefs.setOffByRule(app, false)
                    Prefs.setWantUp(app, true)
                    _phase.value = Phase.ON
                    note("Connected")
                    Notices.clearDropped(app)
                    started()
                    true
                } catch (e: Exception) {
                    _phase.value = Phase.OFF
                    _error.value = Errors.describe(e)
                    note("Could not connect: ${e.message ?: e.javaClass.simpleName}")
                    false
                }
            } else {
                if (_phase.value == Phase.PAUSED) {
                    endPause(wantUp = false)
                    _phase.value = Phase.OFF
                    note("Turned off during pause")
                    return@withContext true
                }
                if (_phase.value != Phase.ON && _phase.value != Phase.CONNECTING) return@withContext true
                if (!stopTunnel()) return@withContext false
                Prefs.setOffByRule(app, trustedWifi)
                Prefs.setWantUp(app, false)
                _phase.value = Phase.OFF
                note(if (trustedWifi) "Disconnected on trusted Wi-Fi" else "Disconnected")
                stopped()
                true
            }
        }

    /** Publish Off or Paused only after WireGuard confirms that the tunnel is down. */
    private fun stopTunnel(pausing: Boolean = false): Boolean {
        _phase.value = if (pausing) Phase.PAUSING else Phase.DISCONNECTING
        stopping = true
        val down = try {
            backend.setState(tunnel, Tunnel.State.DOWN, null) == Tunnel.State.DOWN
        } catch (e: Exception) {
            note("Stopping: ${e.message}")
            backend.getState(tunnel) == Tunnel.State.DOWN
        } finally {
            stopping = false
        }
        if (down) {
            _error.value = null
        } else {
            _error.value = "Couldn't disconnect. VPN is still on."
            _phase.value = Phase.ON
            Health.check()
        }
        return down
    }

    // ---- pause ------------------------------------------------------------------------------

    /** Off for [minutes], then back on by itself; Android's Always-on waits too. */
    suspend fun pause(minutes: Int) = lock.withLock {
        withContext(Dispatchers.IO) {
            if (_phase.value != Phase.ON) return@withContext
            if (!stopTunnel(pausing = true)) return@withContext
            val until = System.currentTimeMillis() + minutes * 60_000L
            Prefs.setPause(app, until, wantUp = true)
            PauseReceiver.schedule(app, until)
            Notices.showPause(app, until)
            _phase.value = Phase.PAUSED
            note("Paused for $minutes min")
            stopped()
        }
    }

    /** The pause ended (on time, or "Resume now"). */
    suspend fun resume(manualUntil: Long?) = lock.withLock {
        if (!pauseCanEnd(Prefs.pauseUntil(app), System.currentTimeMillis(), manualUntil)) return@withLock
        if (permissionIntent(app) != null) {
            endPause(wantUp = false)
            _phase.value = Phase.OFF
            val message = "Allow VPN access to resume the connection."
            _error.value = message
            Notices.dropped(app, message)
        } else if (!changeState(true, trustedWifi = false)) {
            endPause(wantUp = false)
            _phase.value = Phase.OFF
            Notices.dropped(app, _error.value ?: "Couldn't reconnect after the pause.")
        }
    }

    private fun endPause(wantUp: Boolean) {
        Prefs.setPause(app, 0L, wantUp)
        PauseReceiver.cancel(app)
        Notices.hidePause(app)
    }

    // ---- blocked ports ------------------------------------------------------------------------

    /**
     * After connecting: no handshake within ten seconds on a working network means this network
     * blocks the port. Try the fallbacks (443, then 53) and keep the one that answers.
     */
    private suspend fun findPort() {
        val base = profile ?: return
        val own = base.peers.firstOrNull()?.endpoint?.orElse(null)?.port ?: return
        var port = Prefs.port(app) ?: own
        while (_phase.value == Phase.ON) {
            val answered = awaitHandshake(10_000)
            lock.withLock {
                // A stop, profile replacement or new session can win the lock while we wait.
                currentCoroutineContext().ensureActive()
                if (_phase.value != Phase.ON || profile !== base) return
                if (answered) {
                    if (port != own) note("Connected through port $port")
                    return
                }
                if (!networkUsable()) return
                val next = Ports.next(own, port)
                if (next == null) {
                    Prefs.setPort(app, null)
                    note("The server didn't answer on any port")
                    _error.value = "Your server isn't answering. This network may block VPNs, or the server is down."
                    return
                }
                note("No answer on port $port; trying $next")
                if (!rebuild(base, next)) return
                port = next
                Prefs.setPort(app, next.takeIf { it != own })
            }
        }
    }

    private suspend fun awaitHandshake(ms: Long): Boolean = withTimeoutOrNull(ms) {
        while (true) {
            val stats = readCounters()
            if (stats != null && stats.peers().any { (stats.peer(it)?.latestHandshakeEpochMillis() ?: 0L) > 0 }) break
            delay(500)
        }
        true
    } ?: false

    /** Applies changed settings (local network, apps) to a running tunnel. */
    fun reapply() {
        scope.launch {
            lock.withLock {
                val base = profile ?: return@withLock
                if (_phase.value != Phase.ON) return@withLock
                if (rebuild(base)) {
                    note("Settings applied")
                    portJob?.cancel()
                    portJob = scope.launch { findPort() }
                }
            }
        }
    }

    /**
     * Restarts the running tunnel with a new config. GoBackend takes it down and up again; that
     * down must not read as Android revoking the VPN.
     */
    private fun rebuild(base: Config, port: Int? = Prefs.port(app)): Boolean {
        Health.reset()
        stopping = true
        try {
            // GoBackend restores the previous configuration if bringing the new one up fails.
            check(backend.setState(tunnel, Tunnel.State.UP, effective(base, port)) == Tunnel.State.UP)
            upSince = System.currentTimeMillis()
            _error.value = null
            return true
        } catch (e: Exception) {
            note("Tunnel update failed: ${e.javaClass.simpleName}")
            if (backend.getState(tunnel) == Tunnel.State.DOWN) {
                _phase.value = Phase.OFF
                _error.value = Errors.describe(e)
                stopped()
                Notices.dropped(app, "Couldn't restore the VPN connection.")
            } else {
                _error.value = "Couldn't apply changes. Check your connection settings."
            }
            return false
        } finally {
            stopping = false
            if (_phase.value == Phase.ON) Health.check()
        }
    }

    /** Rebuilds the tunnel from scratch (watchdog). */
    private suspend fun restart() = lock.withLock {
        currentCoroutineContext().ensureActive()
        if (_phase.value != Phase.ON) return@withLock false
        val base = profile ?: return@withLock false
        note("No answer from the server for a minute; reconnecting")
        Prefs.setLastRestart(app, System.currentTimeMillis())
        rebuild(base)
    }

    /** Android's Always-on VPN and "Block connections without VPN", known only while the tunnel runs. */
    fun systemSettings(): Pair<Boolean, Boolean>? =
        if (_phase.value != Phase.ON) null
        else runCatching { backend.isAlwaysOn to backend.isLockdownEnabled }.getOrNull()

    /** The profile with the app's own settings applied: local network and apps that skip the VPN. */
    private fun effective(base: Config, port: Int? = Prefs.port(app)): Config {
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
            // A fallback port that got through this kind of network last time.
            p.endpoint.ifPresent { e -> b.setEndpoint(port?.let { InetEndpoint.parse("${e.host}:$it") } ?: e) }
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
    fun watch() = sampling.watch()
    fun unwatch() = sampling.unwatch()

    @Synchronized
    private fun started() {
        if (_phase.value != Phase.ON) return
        statsJob?.cancel()
        portJob?.cancel()
        portJob = scope.launch { findPort() }
        _live.value = Live(since = upSince)
        statsJob = scope.launch { sample() }
        Health.check()
    }

    @Synchronized
    private fun stopped() {
        portJob?.cancel()
        portJob = null
        statsJob?.cancel()
        statsJob = null
        _live.value = null
        Health.reset()
    }

    private fun readCounters() = try {
        backend.getStatistics(tunnel)
    } catch (e: Exception) {
        if (_phase.value == Phase.ON) note("Could not read counters: ${e.javaClass.simpleName}")
        null
    }

    private suspend fun sample() {
        var prev: Rates.Reading? = null
        var lastRxAt: Long? = null
        var lastTxAt: Long? = null
        // Traffic is counted in memory and written every few minutes (and when the tunnel stops),
        // not on every reading: a flash write each second is heat for nothing.
        var unsaved = 0L
        var savedAt = System.currentTimeMillis()
        fun save(now: Long) { if (unsaved > 0) Prefs.addUsage(app, now, unsaved); unsaved = 0; savedAt = now }
        try { while (currentCoroutineContext().isActive) {
            val stats = readCounters()
            currentCoroutineContext().ensureActive()
            if (stats != null) {
                val now = System.currentTimeMillis()
                val reading = Rates.Reading(stats.totalRx(), stats.totalTx(), now)
                val (rxRate, txRate) = Rates.between(prev, reading)
                unsaved += Rates.added(prev, reading)
                if (now - savedAt >= if (sampling.visible) 30_000L else USAGE_SAVE_MS) save(now)
                if (prev == null || reading.rx > prev.rx) lastRxAt = now
                if (prev != null && reading.tx > prev.tx) lastTxAt = now
                val handshake = stats.peers().mapNotNull { stats.peer(it)?.latestHandshakeEpochMillis() }.maxOrNull()?.takeIf { it > 0 }
                _live.update { old ->
                    currentCoroutineContext().ensureActive()
                    if (old == null) return@update null
                    val history = Rates.recent(old.history, now) + Rates.Sample(rxRate, txRate, now)
                    Live(rxRate, txRate, reading.rx, reading.tx, upSince, handshake, history)
                }
                prev = reading
                if (Watchdog.shouldRestart(now, lastTxAt, lastRxAt, handshake, upSince, ::networkUsable, Prefs.lastRestart(app))) {
                    if (restart()) prev = null
                }
            }
            sampling.awaitNext()
        } } finally { save(System.currentTimeMillis()) }
    }

    private const val USAGE_SAVE_MS = 5 * 60_000L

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

/** Alarms wait for the current deadline. A notification belongs only to the pause that created it. */
internal fun pauseCanEnd(until: Long, now: Long, manualUntil: Long?) =
    until > 0 && (if (manualUntil == null) now >= until else manualUntil == until)

/** Wake a background sampler as soon as a screen needs live counters. */
internal class Sampling {
    private val watchers = MutableStateFlow(0)
    val visible get() = watchers.value > 0

    fun watch() = watchers.update { it + 1 }
    fun unwatch() = watchers.update { it - 1 }

    suspend fun awaitNext() {
        if (visible) delay(1_000)
        else withTimeoutOrNull(30_000) { watchers.first { it > 0 } }
    }
}

internal fun Config.profileProblem(): String? {
    val peer = peers.firstOrNull()
    return ProfileRules.problem(ProfileShape(
        peers = peers.size,
        allowedIps = peer?.allowedIps?.map { it.toString() }.orEmpty(),
        endpointHost = peer?.endpoint?.orElse(null)?.host,
        perAppRules = `interface`.includedApplications.size + `interface`.excludedApplications.size,
    ))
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
