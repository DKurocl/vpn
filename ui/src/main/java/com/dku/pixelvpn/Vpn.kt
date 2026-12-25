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
import kotlinx.coroutines.CoroutineStart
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
    enum class Phase { LOADING, NO_PROFILE, OFF, CONNECTING, ON, DISCONNECTING, PAUSING, PAUSED }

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

    private val _phase = MutableStateFlow(Phase.LOADING)
    @Volatile var unreadableProfile = false
        private set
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
    private val _routing = MutableStateFlow(Routing())
    val routing = _routing.asStateFlow()
    @Volatile private var upSince = 0L
    @Volatile private var stopping = false
    private var statsJob: Job? = null
    private var portJob: Job? = null
    private val sampling = Sampling()
    private val _fallbackPort = MutableStateFlow<Int?>(null)
    val fallbackPort = _fallbackPort.asStateFlow()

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
        // Enter the lock before returning so commands from boot, widgets and Always-on queue
        // behind initialization. File I/O and Android Keystore run off the main thread.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            lock.withLock {
                withContext(Dispatchers.IO) {
                    _routing.value = Prefs.routing(app)
                    profile = ProfileStore.load(app)
                    unreadableProfile = profile == null && ProfileStore.exists(app)
                    val paused = Prefs.pauseUntil(app)
                    _phase.value = when {
                        profile == null -> Phase.NO_PROFILE
                        paused > System.currentTimeMillis() -> { PauseReceiver.schedule(app, paused); Phase.PAUSED }
                        else -> Phase.OFF
                    }
                    NetworkRules.register(app)
                    // A process restart loses the original network identity. Resume under
                    // the same lock before accepting a new command or trusting any network.
                    if (profile != null && Prefs.networkPause(app)) resumeLocked()
                }
            }
            if (Prefs.offByRule(app)) applyNetworkRules()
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
    suspend fun replaceProfile(config: Config): Boolean = lock.withLock {
        withContext(Dispatchers.IO) {
            val previous = profile
            val running = previous != null && _phase.value == Phase.ON
            if (running && !rebuild(config, port = null)) return@withContext false
            try {
                ProfileStore.save(app, config)
            } catch (e: Exception) {
                // The encrypted file still contains the old profile. Keep the tunnel in sync.
                if (running) {
                    if (rebuild(previous)) probePorts(previous)
                    else if (_phase.value == Phase.ON) changeState(false, trustedWifi = false)
                }
                throw e
            }
            Prefs.setPort(app, null)
            profile = config
            unreadableProfile = false
            _error.value = null
            note("Profile imported")
            if (_phase.value == Phase.NO_PROFILE) _phase.value = Phase.OFF
            if (running && _phase.value == Phase.ON) {
                probePorts(config)
                Health.check()
            }
            true
        }
    }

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

    suspend fun pause(option: PauseOption) = lock.withLock {
        withContext(Dispatchers.IO) {
            if (_phase.value != Phase.ON) return@withContext
            if (systemSettings()?.second != false) {
                _error.value = "Check Android VPN settings before pausing. VPN is still on."
                return@withContext
            }
            val until = System.currentTimeMillis() + option.minutes * 60_000L
            if (option == PauseOption.NETWORK) {
                val original = Health.physicalNetwork()
                if (original == null || !NetworkRules.watchPause(app, original) { scope.launch { resume(until) } }) {
                    _error.value = "Can't monitor this network. VPN is still on."
                    return@withContext
                }
            }
            if (!stopTunnel(pausing = true)) {
                NetworkRules.stopWatchingPause(app)
                return@withContext
            }
            Prefs.setPause(app, until, wantUp = true, networkOnly = option == PauseOption.NETWORK)
            PauseReceiver.schedule(app, until)
            Notices.showPause(app, until)
            _phase.value = Phase.PAUSED
            note("Paused: " + option.label)
            stopped()
        }
    }

    /** A tap on an expired timer must not disconnect a newly resumed tunnel. */
    suspend fun stayOff(deadline: Long) = lock.withLock {
        if (_phase.value == Phase.PAUSED && deadline > 0 && Prefs.pauseUntil(app) == deadline) {
            changeState(false, trustedWifi = false)
        }
    }

    /** The pause ended (on time, or "Resume now"). */
    suspend fun resume(manualUntil: Long?) = lock.withLock {
        if (pauseCanEnd(Prefs.pauseUntil(app), System.currentTimeMillis(), manualUntil)) resumeLocked()
    }

    private suspend fun resumeLocked() {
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
        NetworkRules.stopWatchingPause(app)
        PauseReceiver.cancel(app)
        Notices.hidePause(app)
    }

    // ---- blocked ports ------------------------------------------------------------------------

    /**
     * Try each candidate once on a working network. Remember only a confirmed handshake.
     */
    private fun probePorts(base: Config, initial: Int? = Prefs.port(app)) {
        portJob?.cancel()
        _fallbackPort.value = null
        val own = base.peers.firstOrNull()?.endpoint?.orElse(null)?.port ?: return
        val candidates = Ports.ladder(own, initial)
        portJob = scope.launch {
            for ((index, port) in candidates.withIndex()) {
                val answered = awaitHandshake(10_000)
                lock.withLock {
                    currentCoroutineContext().ensureActive()
                    if (_phase.value != Phase.ON || profile !== base) return@launch
                    if (answered) {
                        val fallback = port.takeUnless { it == own }
                        Prefs.setPort(app, fallback)
                        _fallbackPort.value = fallback
                        if (fallback != null) note("Connected through port $port")
                        Health.onHandshake()
                        return@launch
                    }
                    if (!networkUsable()) return@launch
                    val next = candidates.getOrNull(index + 1)
                    if (next == null) {
                        Prefs.setPort(app, null)
                        note("The server didn't answer on any port")
                        Health.noHandshake()
                        return@launch
                    }
                    note("No answer on port $port, trying $next")
                    if (!rebuild(base, next)) return@launch
                }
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

    /** Changes made on different pages are serialized against the last accepted rules. */
    suspend fun updateRouting(change: (Routing) -> Routing): Boolean = lock.withLock {
        withContext(Dispatchers.IO) {
            val current = _routing.value
            val next = change(current)
            if (next == current) return@withContext true
            if (_phase.value == Phase.ON) {
                val base = profile ?: return@withContext false
                if (!rebuild(base, rules = next)) return@withContext false
                probePorts(base)
            }
            Prefs.setRouting(app, next)
            _routing.value = next
            note("Settings applied")
            true
        }
    }

    /**
     * Restarts the running tunnel with a new config. GoBackend takes it down and up again; that
     * down must not read as Android revoking the VPN.
     */
    private fun rebuild(base: Config, port: Int? = Prefs.port(app), rules: Routing = routing.value): Boolean {
        Health.reset()
        stopping = true
        try {
            // GoBackend restores the previous configuration if bringing the new one up fails.
            check(backend.setState(tunnel, Tunnel.State.UP, effective(base, port, rules)) == Tunnel.State.UP)
            upSince = System.currentTimeMillis()
            _fallbackPort.value = null
            startSampling()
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
        rebuild(base).also { if (it) probePorts(base) }
    }

    /** Android's Always-on VPN and "Block connections without VPN", known only while the tunnel runs. */
    fun systemSettings(): Pair<Boolean, Boolean>? =
        if (_phase.value != Phase.ON) null
        else runCatching { backend.isAlwaysOn to backend.isLockdownEnabled }.getOrNull()

    /** The profile with the app's own settings applied: local network and apps that skip the VPN. */
    private fun effective(base: Config, port: Int? = Prefs.port(app), rules: Routing = routing.value): Config {
        val i = base.`interface`
        val dns = i.dnsServers.toList()
        val ib = Interface.Builder().setKeyPair(i.keyPair).addAddresses(i.addresses).addDnsServers(dns).addDnsSearchDomains(i.dnsSearchDomains)
        i.listenPort.ifPresent { ib.setListenPort(it) }
        i.mtu.ifPresent { ib.setMtu(it) }
        // A package that is gone would make Android refuse the whole tunnel.
        ib.excludeApplications(rules.bypass.filter(::installed))
        val lan = rules.allowLan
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
        profile?.let { probePorts(it) }
        startSampling()
        Health.check()
    }

    @Synchronized
    private fun startSampling() {
        if (_phase.value != Phase.ON) return
        statsJob?.cancel()
        _live.value = Live(since = upSince)
        statsJob = scope.launch { sample() }
    }

    @Synchronized
    private fun stopped() {
        portJob?.cancel()
        portJob = null
        _fallbackPort.value = null
        statsJob?.cancel()
        statsJob = null
        _live.value = null
        Health.reset()
    }

    private suspend fun readCounters() = lock.withLock {
        if (_phase.value != Phase.ON) return@withLock null
        try {
            backend.getStatistics(tunnel)
        } catch (e: Exception) {
            note("Could not read counters: ${e.javaClass.simpleName}")
            null
        }
    }

    private suspend fun sample() {
        var prev: Rates.Reading? = null
        var lastRxAt: Long? = null
        var lastTxAt: Long? = null
        // Traffic is counted in memory and written every few minutes (and when the tunnel stops),
        // not on every reading: a flash write each second is heat for nothing.
        val pending = Usage.Pending { at, bytes ->
            Prefs.addUsage(app, at, bytes)
            Widgets.refresh(app)
        }
        var savedAt = android.os.SystemClock.elapsedRealtime()
        try { while (currentCoroutineContext().isActive) {
            Health.refreshIfNeeded(sampling.visible)
            val stats = readCounters()
            currentCoroutineContext().ensureActive()
            if (stats != null) {
                val now = System.currentTimeMillis()
                val reading = Rates.Reading(stats.totalRx(), stats.totalTx(), now)
                val (rxRate, txRate) = Rates.between(prev, reading)
                pending.add(now, Rates.added(prev, reading))
                val elapsed = android.os.SystemClock.elapsedRealtime()
                if (elapsed - savedAt >= if (sampling.visible) 30_000L else USAGE_SAVE_MS) {
                    pending.flush()
                    savedAt = elapsed
                }
                if (prev == null || reading.rx > prev.rx) lastRxAt = now
                if (prev != null && reading.tx > prev.tx) lastTxAt = now
                val handshake = stats.peers().mapNotNull { stats.peer(it)?.latestHandshakeEpochMillis() }.maxOrNull()?.takeIf { it > 0 }
                if (handshake != null && _live.value?.handshakeAt == null) Health.onHandshake()
                _live.update { old ->
                    currentCoroutineContext().ensureActive()
                    if (old == null) return@update null
                    val history = Rates.recent(old.history, now) + Rates.Sample(rxRate, txRate, now)
                    Live(rxRate, txRate, reading.rx, reading.tx, upSince, handshake, history)
                }
                prev = reading
                if (Watchdog.shouldRestart(now, lastTxAt, lastRxAt, handshake, upSince, ::networkUsable, Prefs.lastRestart(app))) {
                    if (restart()) return
                }
            }
            sampling.awaitNext()
        } } finally { pending.flush() }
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

enum class PauseOption(val label: String, val minutes: Int) {
    FIVE("5 minutes", 5),
    FIFTEEN("15 minutes", 15),
    HOUR("1 hour", 60),
    NETWORK("This network (up to 1 hour)", 60),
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
