package com.dku.pixelvpn

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.PersistableBundle
import android.provider.Settings
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import ua.olex.family.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.dku.pixelvpn.Status.on
import com.wireguard.config.BadConfigException
import com.wireguard.config.Config
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream

private enum class Page { HOME, DETAILS, SETTINGS, APPS, LOG, VIBRATIONS, NETWORKS, PROFILE }

internal enum class LaunchAction { CONNECT, DISCONNECT, SETTINGS }

internal fun Intent.launchAction(): LaunchAction? = when {
    action == TileService.ACTION_QS_TILE_PREFERENCES -> LaunchAction.SETTINGS
    component?.className != MainActivity.COMMAND_ALIAS -> null
    getStringExtra(MainActivity.EXTRA_TURN) == "on" -> LaunchAction.CONNECT
    getStringExtra(MainActivity.EXTRA_TURN) == "off" -> LaunchAction.DISCONNECT
    else -> null
}

internal fun tileFeedback(result: Int): String? = when (result) {
    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "VPN tile added"
    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "VPN is already in Quick Settings"
    StatusBarManager.TILE_ADD_REQUEST_ERROR_REQUEST_IN_PROGRESS -> "A tile request is already open"
    StatusBarManager.TILE_ADD_REQUEST_ERROR_MISMATCHED_PACKAGE,
    StatusBarManager.TILE_ADD_REQUEST_ERROR_BAD_COMPONENT,
    StatusBarManager.TILE_ADD_REQUEST_ERROR_NOT_CURRENT_USER,
    StatusBarManager.TILE_ADD_REQUEST_ERROR_APP_NOT_IN_FOREGROUND,
    StatusBarManager.TILE_ADD_REQUEST_ERROR_NO_STATUS_BAR_SERVICE -> "Couldn't add the tile. Edit Quick Settings to add VPN."
    else -> null
}

class MainActivity : ComponentActivity() {
    private val shortcut = mutableStateOf<LaunchAction?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Some launch paths have no splash window. Only hide content once a window covers it.
        val reveal = RevealState(1f)
        if (savedInstanceState == null) SplashHandoff.install(this, reveal)
        enableEdgeToEdge()
        if (savedInstanceState == null) shortcut.value = intent?.launchAction()
        setContent {
            FamilyTheme {
                VpnWindow(reveal) { opening ->
                    Root(shortcut.value, opening) { shortcut.value = null }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shortcut.value = intent.launchAction()
    }

    companion object {
        const val COMMAND_ALIAS = "com.dku.pixelvpn.VpnCommand"
        const val EXTRA_TURN = "turn"
    }
}

@Composable
internal fun VpnWindow(reveal: RevealState, content: @Composable (State<Float>) -> Unit) {
    val opening = rememberLaunchProgress(reveal)
    Box(Modifier.fillMaxSize().background(Surfaces.page).splashReveal(reveal).graphicsLayer {
        val remaining = 1f - opening.value
        translationY = 14.dp.toPx() * remaining * remaining * remaining
        alpha = 1f - .25f * remaining * remaining
    }) {
        content(opening)
    }
}

@Composable
private fun Root(shortcut: LaunchAction?, opening: State<Float>, onShortcutDone: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Widgets.publishPreview(ctx.applicationContext) } }
    val scope = rememberCoroutineScope()
    val messages = remember { Messages() }
    val show: (String) -> Unit = messages::show

    val phase by Vpn.phase.collectAsStateWithLifecycle()
    if (phase == Vpn.Phase.LOADING) {
        PageScaffold("VPN", null) { }
        return
    }
    val server by Vpn.server.collectAsStateWithLifecycle()
    val check by Health.check.collectAsStateWithLifecycle()
    val live by Vpn.live.collectAsStateWithLifecycle()
    val error by Vpn.error.collectAsStateWithLifecycle()
    val fallbackPort by Vpn.fallbackPort.collectAsStateWithLifecycle()
    val kind = Status.of(phase, check.state)

    // Keep the full path so Back restores the parent after activity recreation.
    var route by rememberSaveable {
        mutableStateOf(if (shortcut == LaunchAction.SETTINGS) Page.SETTINGS.name else null)
    }
    val showsRates = route == null || route?.substringAfterLast('/') == Page.DETAILS.name
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, phase, showsRates) {
        if (!showsRates) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val connected = phase == Vpn.Phase.ON
            if (connected) {
                Health.refreshIfNeeded()
                Vpn.watch()
            }
            try {
                while (true) {
                    now = System.currentTimeMillis()
                    // Idle pages only need the calendar to roll over.
                    delay(if (connected || phase == Vpn.Phase.PAUSED) 1_000L else 60_000L)
                }
            } finally {
                if (connected) Vpn.unwatch()
            }
        }
    }
    val usageWindow = now / 5_000
    val today = remember(usageWindow) { Usage.dayKey(now) }
    val dayKeys = remember(today) { Usage.lastDays(now, 30) }
    val month = remember(usageWindow, phase) { Prefs.usage(ctx, Usage.monthKey(now)) }
    // Prefs.addUsage writes both totals together. No need to re-read 30 unchanged days.
    val days = remember(dayKeys, month) { dayKeys.map { Prefs.usageDay(ctx, it) } }

    // Felt, not only seen: each change of state has its own cue (Haptics).
    // "Protected" is felt once per connection, not on every later re-check of the route.
    var lastKind by remember { mutableStateOf(kind) }
    var sealed by remember { mutableStateOf(kind == Status.Kind.PROTECTED) }
    LaunchedEffect(kind) {
        if (!kind.on) sealed = false
        if (kind != lastKind) when (kind) {
            Status.Kind.PROTECTED -> if (!sealed) { sealed = true; Haptics.cue(ctx, Haptics.Cue.PROTECTED) }
            Status.Kind.PROBLEM -> Haptics.cue(ctx, Haptics.Cue.REJECT)
            Status.Kind.PAUSED -> Haptics.cue(ctx, Haptics.Cue.PAUSED)
            Status.Kind.OFF -> if (lastKind.on || lastKind == Status.Kind.DISCONNECTING || lastKind == Status.Kind.PAUSED) Haptics.cue(ctx, Haptics.Cue.OFF)
            else -> {}
        }
        lastKind = kind
    }

    fun parent(path: String?) = path?.substringBeforeLast('/', "")?.ifEmpty { null }
    fun open(p: Page) {
        if (route?.substringAfterLast('/') != p.name) route = route?.let { "$it/${p.name}" } ?: p.name
    }
    fun back() { route = parent(route) }

    // ---- turning on: Android's VPN consent first, once -------------------------------------
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) scope.launch { Vpn.turn(true) }
        else show("Android needs your OK to start the VPN.")
    }
    // Notifications only say something when it matters (pause countdown, VPN went off); ask once.
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    // A name-only rule stays inactive until the owner confirms a specific access point.
    var trusted by remember { mutableStateOf(Prefs.trustedWifi(ctx)) }
    var legacy by remember { mutableStateOf(Prefs.legacyWifi(ctx)) }
    var protectElsewhere by remember { mutableStateOf(Prefs.protectElsewhere(ctx)) }
    var point by remember { mutableStateOf<WifiPoint?>(null) }
    val locationAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        point = NetworkRules.currentPoint(ctx)
        if (point == null) show("Check that location is on and precise location is allowed.")
    }
    fun rulesChanged() {
        NetworkRules.register(ctx)
        scope.launch(Dispatchers.IO) { Vpn.applyNetworkRules() }
    }
    fun askNotificationsOnce() {
        if (ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        if (Prefs.askedNotifications(ctx)) return
        Prefs.setAskedNotifications(ctx)
        notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    fun turn(on: Boolean) {
        if (!on) { scope.launch { Vpn.turn(false) }; return }
        val ask = Vpn.permissionIntent(ctx)
        if (ask != null) consent.launch(ask) else scope.launch { Vpn.turn(true) }
    }
    // Ask for notifications after Android has finished the VPN consent flow.
    LaunchedEffect(phase) { if (phase == Vpn.Phase.ON) askNotificationsOnce() }
    LaunchedEffect(shortcut, phase) {
        if (shortcut == LaunchAction.SETTINGS) {
            route = Page.SETTINGS.name
            onShortcutDone()
        } else if (shortcut != null && phase != Vpn.Phase.NO_PROFILE) {
            turn(shortcut == LaunchAction.CONNECT)
            onShortcutDone()
        }
    }

    // ---- profile import and export ---------------------------------------------------------
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val config = try {
                withContext(Dispatchers.IO) { readProfile(ctx, uri) }
            } catch (_: BadConfigException) {
                return@launch show("That file isn't a WireGuard profile.")
            } catch (_: IllegalArgumentException) {
                return@launch show("Choose a WireGuard profile up to 64 KB.")
            } catch (_: IOException) {
                return@launch show("Couldn't read the profile. Choose the file again.")
            } catch (_: SecurityException) {
                return@launch show("Couldn't access the file. Choose it again.")
            }
            config.profileProblem()?.let { return@launch show(it) }
            try {
                if (Vpn.replaceProfile(config)) show("Profile imported")
                else show("Couldn't apply this profile. The saved profile is unchanged.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Vpn.note("Profile import failed: ${e.javaClass.simpleName}")
                show("Couldn't save the profile on this phone.")
            }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri != null) scope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    writeProfile(ProfileStore.export(ctx)) { ctx.contentResolver.openOutputStream(uri) }
                } catch (e: IOException) {
                    Vpn.note("Profile export failed: ${e.javaClass.simpleName}")
                    false
                } catch (_: SecurityException) {
                    Vpn.note("Profile export denied")
                    false
                }
            }
            show(if (saved) "Profile saved" else "Couldn't save the profile")
        }
    }
    fun withFingerprint(title: String, then: () -> Unit) {
        val prompt = BiometricPrompt.Builder(ctx).setTitle(title)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(CancellationSignal(), ctx.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = then()
        })
    }

    // ---- settings ------------------------------------------------------------------------------
    val routing by Vpn.routing.collectAsStateWithLifecycle()
    val unreadableProfile = phase == Vpn.Phase.NO_PROFILE && Vpn.unreadableProfile
    fun importProfile() {
        val choose = { importer.launch(arrayOf("*/*")) }
        if (server != null || unreadableProfile) withFingerprint("Replace profile", choose) else choose()
    }
    var haptics by remember { mutableStateOf(Prefs.haptics(ctx)) }
    val clipboard = LocalClipboard.current

    val pauseUntil = remember(phase) { if (phase == Vpn.Phase.PAUSED) Prefs.pauseUntil(ctx) else 0L }
    var system by remember { mutableStateOf<Pair<Boolean, Boolean>?>(null) }
    val home = HomeState(kind, check, live, month, error, now, pauseUntil, days,
        fallbackPort, routing.bypass.size, routing.allowLan, trusted.size, protectElsewhere,
        lockdown = system?.second == true, unreadableProfile = unreadableProfile,
        networkPause = remember(phase) { phase == Vpn.Phase.PAUSED && Prefs.networkPause(ctx) },
        offByRule = phase == Vpn.Phase.OFF && trusted.isNotEmpty() && Prefs.offByRule(ctx))
    var connectedWifi by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(route, phase) {
        if (route?.substringAfterLast('/') == Page.NETWORKS.name) {
            connectedWifi = NetworkRules.onWifi(ctx)
            point = if (connectedWifi) NetworkRules.currentPoint(ctx) else null
        }
        system = Vpn.systemSettings()
        onPauseOrDispose { }
    }
    val tileAdded by VpnTileService.added.collectAsStateWithLifecycle()
    val widgetCount by Widgets.count.collectAsStateWithLifecycle()
    val settings = SettingsState(
        routing.allowLan, system,
        server, haptics,
        remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" },
        tileAdded = tileAdded ?: remember { Prefs.tileAdded(ctx) }, widgetCount = widgetCount,
        trusted = trusted, wifi = point, legacy = legacy,
        wifiUnnamed = point == null && connectedWifi,
        protectElsewhere = protectElsewhere,
    )
    Box(Modifier.fillMaxSize()) {
        PageHost(route, ::parent, { it?.let { path -> 1 + path.count { ch -> ch == '/' } } ?: 0 }, ::back) { path ->
            when (path?.let { Page.valueOf(it.substringAfterLast('/')) } ?: Page.HOME) {
                Page.HOME -> HomeScreen(
                    home, opening = opening, onUseVpn = ::turn,
                    onStayOff = { scope.launch { Vpn.stayOff(pauseUntil) } },
                    onImport = ::importProfile, onSettings = { open(Page.SETTINGS) },
                    onDetails = { open(Page.DETAILS) }, onDismissError = Vpn::clearError,
                    onPause = { option -> askNotificationsOnce(); scope.launch { Vpn.pause(option) } },
                    onCheck = Health::check,
                    onApps = { open(Page.APPS) }, onNetworks = { open(Page.NETWORKS) },
                )
                Page.DETAILS -> DetailsPage(home, ::back, onCheck = Health::check)
                Page.NETWORKS -> NetworksPage(settings, ::back,
                    onAllowLan = { on ->
                        scope.launch {
                            if (!Vpn.updateRouting { it.copy(allowLan = on) }) {
                                show(Vpn.error.value ?: "Couldn't change local access.")
                            }
                        }
                    },
                    onTrust = { selected ->
                        point = NetworkRules.currentPoint(ctx)
                        if (point == selected && selected.authenticated && NetworkRules.onWifi(ctx)) {
                            trusted = trusted + selected
                            legacy = legacy - selected.name
                            Prefs.setTrustedWifi(ctx, trusted, legacy)
                            rulesChanged()
                        } else show("Wi-Fi changed. Check the access point and try again.")
                    },
                    onUntrust = { selected ->
                        trusted = trusted - selected
                        Prefs.setTrustedWifi(ctx, trusted, legacy)
                        rulesChanged()
                    },
                    onForget = { name ->
                        legacy = legacy - name
                        Prefs.setTrustedWifi(ctx, trusted, legacy)
                    },
                    onNameWifi = { locationAccess.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)) },
                    onProtectElsewhere = { on -> protectElsewhere = on; Prefs.setProtectElsewhere(ctx, on); rulesChanged() },
                )
                Page.PROFILE -> ProfilePage(settings.server, ::back,
                    onImport = ::importProfile,
                    unreadableProfile = unreadableProfile,
                    onExport = { withFingerprint("Export profile") { exporter.launch("vpn.conf") } },
                )
                Page.SETTINGS -> SettingsPage(settings, ::back,
                    onProfile = { open(Page.PROFILE) },
                    onAndroidVpn = { ctx.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) },
                    onTile = {
                        ctx.getSystemService(StatusBarManager::class.java).requestAddTileService(
                            ComponentName(ctx, VpnTileService::class.java), "VPN",
                            Icon.createWithResource(ctx, R.drawable.ic_tile), ctx.mainExecutor,
                        ) { result ->
                            if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                                result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                VpnTileService.recordTile(ctx, true)
                            }
                            tileFeedback(result)?.let(show)
                        }
                    },
                    onWidget = {
                        val manager = AppWidgetManager.getInstance(ctx)
                        if (!manager.isRequestPinAppWidgetSupported ||
                            !manager.requestPinAppWidget(ComponentName(ctx, VpnWidget::class.java), null, null)) {
                            show("Touch and hold the home screen, then choose Widgets and find VPN.")
                        }
                    },
                    onLog = { open(Page.LOG) }, onVibrations = { open(Page.VIBRATIONS) },
                )
                Page.VIBRATIONS -> {
                    var takes by remember { mutableStateOf(Haptics.Cue.entries.associateWith { Prefs.hapticTake(ctx, it.name) }) }
                    VibrationsContent(takes, remember { Haptics.shaped(ctx) }, haptics, onBack = ::back,
                        onEnabled = { haptics = it; Prefs.setHaptics(ctx, it) }) { cue, take ->
                        Prefs.setHapticTake(ctx, cue.name, take); takes = takes + (cue to take)
                        Haptics.play(ctx, cue, Haptics.takes.getValue(cue)[take])
                    }
                }
                Page.APPS -> {
                    val apps by produceState<List<AppEntry>?>(null) {
                        value = withContext(Dispatchers.IO) { launchableApps(ctx) }
                    }
                    AppsPage(apps, routing.bypass, ::back, lockdown = system?.second == true, batch = kind.on) { selected ->
                        val applied = Vpn.updateRouting { it.copy(bypass = selected) }
                        if (!applied) show(Vpn.error.value ?: "Couldn't apply exclusions.")
                        applied
                    }
                }
                Page.LOG -> {
                    val log by Vpn.log.collectAsStateWithLifecycle()
                    LogPage(log, ::back,
                        onCopy = { scope.launch { clipboard.setClipEntry(ClipEntry(logClip(log))) } },
                        onClear = Vpn::clearLog)
                }
            }
        }
        MessageHost(messages, modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp))
    }
}

private fun readProfile(ctx: android.content.Context, uri: Uri): Config {
    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readNBytes(65_537) } ?: throw IOException()
    require(bytes.size in 1..65_536)
    return Config.parse(bytes.inputStream())
}

internal fun writeProfile(text: String?, open: () -> OutputStream?): Boolean {
    if (text == null) return false
    val output = open() ?: return false
    output.use { it.write(text.toByteArray()) }
    return true
}

internal fun logClip(lines: List<String>): ClipData =
    ClipData.newPlainText("VPN log", lines.joinToString("\n")).apply {
        description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }

/** Apps with a launcher icon, sorted by display name. */
private suspend fun launchableApps(ctx: android.content.Context): List<AppEntry> {
    val pm = ctx.packageManager
    val size = (36 * ctx.resources.displayMetrics.density).toInt()
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .filter { it.packageName != ctx.packageName }
        .map { info ->
            currentCoroutineContext().ensureActive()
            AppEntry(
                info.packageName, pm.getApplicationLabel(info).toString(),
                runCatching { pm.getApplicationIcon(info).toBitmap(size, size).asImageBitmap() }.getOrNull(),
            )
        }
        .sortedBy { it.label.lowercase() }
}
