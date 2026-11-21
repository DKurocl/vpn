package com.dku.pixelvpn

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.dku.pixelvpn.Status.on
import com.wireguard.config.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Page { HOME, DETAILS, SETTINGS, APPS, LOG, VIBRATIONS }

class MainActivity : ComponentActivity() {
    /** From a launcher shortcut or the widget: "on" or "off". */
    private val shortcut = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A fresh start opens with the shield coming alive (Intro); a recreated activity has no splash.
        if (savedInstanceState == null) Intro.prepare()
        Intro.install(this)
        enableEdgeToEdge()
        shortcut.value = intent?.getStringExtra(EXTRA_TURN)
        setContent { AppTheme { Root(shortcut.value) { shortcut.value = null } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shortcut.value = intent.getStringExtra(EXTRA_TURN)
    }

    override fun onStart() { super.onStart(); Vpn.watch() }
    override fun onStop() { Vpn.unwatch(); super.onStop() }

    companion object { const val EXTRA_TURN = "turn" }
}

@Composable
private fun Root(shortcut: String?, onShortcutDone: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val show: (String) -> Unit = { msg -> scope.launch { snackbar.showSnackbar(msg) } }

    val phase by Vpn.phase.collectAsStateWithLifecycle()
    val check by Health.check.collectAsStateWithLifecycle()
    val live by Vpn.live.collectAsStateWithLifecycle()
    val error by Vpn.error.collectAsStateWithLifecycle()
    val log by Vpn.log.collectAsStateWithLifecycle()
    val kind = Status.of(phase, check.state)

    // A clock for durations and "ago", once a second.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Only while the app is on screen: a minimised app has no clock to move.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    }
    var month by remember { mutableLongStateOf(0L) }
    var days by remember { mutableStateOf(emptyList<Long>()) }
    LaunchedEffect(now / 5000, phase) {
        val t = System.currentTimeMillis()
        month = Prefs.usage(ctx, Usage.monthKey(t))
        days = Usage.lastDays(t, 30).map { Prefs.usageDay(ctx, it) }
    }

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
            Status.Kind.OFF -> if (lastKind.on || lastKind == Status.Kind.DISCONNECTING) Haptics.cue(ctx, Haptics.Cue.OFF)
            else -> {}
        }
        lastKind = kind
    }

    var stack by rememberSaveable { mutableStateOf(listOf(Page.HOME.name)) }
    fun open(p: Page) { if (stack.last() != p.name) stack = stack + p.name }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) }

    // ---- turning on: Android's VPN consent first, once -------------------------------------
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) scope.launch { Vpn.turn(true) }
        else show("Android needs your OK to start the VPN.")
    }
    // Notifications only say something when it matters (pause countdown, VPN went off); ask once.
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    // Network rules: trusted Wi-Fi names and "Protect on other networks".
    var trusted by remember { mutableStateOf(Prefs.trustedWifi(ctx)) }
    var protectElsewhere by remember { mutableStateOf(Prefs.protectElsewhere(ctx)) }
    var wifiName by remember { mutableStateOf(NetworkRules.ssid(ctx)) }
    val locationAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { wifiName = NetworkRules.ssid(ctx) }
    fun rulesChanged() {
        NetworkRules.register(ctx)
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { NetworkRules.apply(ctx) }
    }
    fun askNotificationsOnce() {
        if (ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        if (Prefs.askedNotifications(ctx)) return
        Prefs.setAskedNotifications(ctx)
        notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    fun turn(on: Boolean) {
        Haptics.cue(ctx, Haptics.Cue.TAP)
        if (on) askNotificationsOnce()
        if (!on) { scope.launch { Vpn.turn(false) }; return }
        val ask = Vpn.permissionIntent(ctx)
        if (ask != null) consent.launch(ask) else scope.launch { Vpn.turn(true) }
    }
    LaunchedEffect(shortcut, phase) {
        if (shortcut != null && phase != Vpn.Phase.NO_PROFILE) { turn(shortcut == "on"); onShortcutDone() }
    }

    // ---- profile import and export ---------------------------------------------------------
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { readProfile(ctx, uri) } }
            result.onSuccess { (config, problem) ->
                if (problem != null) show(problem)
                else { Vpn.replaceProfile(config!!); show("Profile imported. Tap to connect.") }
            }.onFailure { show("That file isn't a WireGuard profile.") }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            val text = ProfileStore.export(ctx) ?: return@launch
            runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }
                .onSuccess { show("Profile saved") }.onFailure { show("Couldn't save the profile") }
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
    var allowLan by remember { mutableStateOf(Prefs.allowLan(ctx)) }
    var bypass by remember { mutableStateOf(Prefs.bypass(ctx)) }
    var haptics by remember { mutableStateOf(Prefs.haptics(ctx)) }
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    val clipboard = LocalClipboard.current

    val home = HomeState(kind, check, live, month, error, now, Prefs.pauseUntil(ctx), days, remember(phase, check) { Prefs.port(ctx) })
    CompositionLocalProvider(LocalMessages provides show) {
        Box(Modifier.fillMaxSize()) {
            PageStack(stack, onPop = ::back) { page ->
                when (Page.valueOf(page)) {
                    Page.HOME -> HomeScreen(
                        home, onToggle = { turn(!kind.on && kind != Status.Kind.CONNECTING) },
                        onImport = { importer.launch(arrayOf("*/*")) }, onSettings = { open(Page.SETTINGS) },
                        onDetails = { open(Page.DETAILS) }, onRetry = { turn(true) }, onDismissError = Vpn::clearError,
                        onPause = { m -> Haptics.cue(ctx, Haptics.Cue.TAP); askNotificationsOnce(); scope.launch { Vpn.pause(m) } },
                        onResume = { turn(true) },
                    )
                    Page.DETAILS -> DetailsPage(home, ::back, onCheck = Health::check)
                    Page.SETTINGS -> SettingsPage(
                        SettingsState(
                            allowLan, bypass.size, remember(phase) { Vpn.systemSettings() },
                            Vpn.profile?.peers?.firstOrNull()?.endpoint?.orElse(null)?.toString(), haptics,
                            remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" },
                            trusted = trusted, wifiName = wifiName,
                            wifiUnnamed = wifiName == null && NetworkRules.onWifi(ctx), protectElsewhere = protectElsewhere,
                        ),
                        ::back,
                        onAllowLan = { allowLan = it; Prefs.setAllowLan(ctx, it); Vpn.reapply() },
                        onTrust = { name -> trusted = trusted + name; Prefs.setTrustedWifi(ctx, trusted); rulesChanged() },
                        onUntrust = { name -> trusted = trusted - name; Prefs.setTrustedWifi(ctx, trusted); rulesChanged() },
                        onNameWifi = { locationAccess.launch(android.Manifest.permission.ACCESS_FINE_LOCATION) },
                        onProtectElsewhere = { on -> protectElsewhere = on; Prefs.setProtectElsewhere(ctx, on); rulesChanged() },
                        onApps = { open(Page.APPS) },
                        onAndroidVpn = { ctx.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) },
                        onReplace = { withFingerprint("Replace profile") { importer.launch(arrayOf("*/*")) } },
                        onExport = { withFingerprint("Export profile") { exporter.launch("vpn.conf") } },
                        onTile = {
                            ctx.getSystemService(StatusBarManager::class.java).requestAddTileService(
                                ComponentName(ctx, VpnTileService::class.java), "VPN",
                                Icon.createWithResource(ctx, R.drawable.ic_tile), ctx.mainExecutor,
                            ) {}
                        },
                        onWidget = { AppWidgetManager.getInstance(ctx).requestPinAppWidget(ComponentName(ctx, VpnWidget::class.java), null, null) },
                        onHaptics = { haptics = it; Prefs.setHaptics(ctx, it) },
                        onLog = { open(Page.LOG) }, onVibrations = { open(Page.VIBRATIONS) },
                    )
                    Page.VIBRATIONS -> {
                        var takes by remember { mutableStateOf(Haptics.Cue.entries.associateWith { Prefs.hapticTake(ctx, it.name) }) }
                        VibrationsContent(takes, remember { Haptics.shaped(ctx) }, onBack = ::back) { cue, take ->
                            Prefs.setHapticTake(ctx, cue.name, take); takes = takes + (cue to take)
                            Haptics.play(ctx, cue, Haptics.takes.getValue(cue)[take])
                        }
                    }
                    Page.APPS -> {
                        LaunchedEffect(Unit) { if (apps == null) apps = withContext(Dispatchers.IO) { launchableApps(ctx) } }
                        AppsPage(apps, bypass, ::back) { pkg, on ->
                            bypass = if (on) bypass + pkg else bypass - pkg
                            Prefs.setBypass(ctx, bypass)
                            Vpn.reapply()
                        }
                    }
                    Page.LOG -> LogPage(log, ::back,
                        onCopy = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("VPN log", log.joinToString("\n")))) } },
                        onClear = Vpn::clearLog)
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp))
        }
    }
}

/** Parses and checks a chosen file: the profile, or what is wrong with it. */
private fun readProfile(ctx: android.content.Context, uri: Uri): Pair<Config?, String?> {
    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readNBytes(65_537) } ?: error("unreadable")
    require(bytes.size in 1..65_536)
    val config = Config.parse(bytes.inputStream())
    val i = config.`interface`
    val shape = ProfileShape(
        peers = config.peers.size,
        allowedIps = config.peers.firstOrNull()?.allowedIps?.map { it.toString() }.orEmpty(),
        endpointHost = config.peers.firstOrNull()?.endpoint?.orElse(null)?.host,
        perAppRules = i.includedApplications.size + i.excludedApplications.size,
    )
    val problem = ProfileRules.problem(shape)
    return (if (problem == null) config else null) to problem
}

/** Apps with a launcher icon, Ukrainian ones suggested first. */
private fun launchableApps(ctx: android.content.Context): List<AppEntry> {
    val pm = ctx.packageManager
    val size = (36 * ctx.resources.displayMetrics.density).toInt()
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .filter { it.packageName != ctx.packageName }
        .map { info ->
            AppEntry(
                info.packageName, pm.getApplicationLabel(info).toString(),
                runCatching { pm.getApplicationIcon(info).toBitmap(size, size).asImageBitmap() }.getOrNull(),
                suggested = BypassHints.ukrainian(info.packageName),
            )
        }
        .sortedBy { it.label.lowercase() }
}
