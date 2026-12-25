package com.dku.pixelvpn

import android.Manifest
import android.app.NotificationManager
import android.app.StatusBarManager
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.CheckBox
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.dku.pixelvpn.Status.busy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import ua.olex.family.FamilyTheme

class InteractionTest : GalleryFixture() {
    @Test fun tilePreferencesAndLauncherActionsStaySeparate() {
        val tile = Intent(TileService.ACTION_QS_TILE_PREFERENCES)
        assertEquals(LaunchAction.SETTINGS, tile.launchAction())
        assertEquals(null, Intent(Intent.ACTION_MAIN).launchAction())
        val command = Intent().setClassName(compose.activity, MainActivity.COMMAND_ALIAS)
        assertEquals(LaunchAction.CONNECT, command.putExtra(MainActivity.EXTRA_TURN, "on").launchAction())
        assertEquals(LaunchAction.DISCONNECT, command.putExtra(MainActivity.EXTRA_TURN, "off").launchAction())
        assertEquals(null, command.putExtra(MainActivity.EXTRA_TURN, "unknown").launchAction())
        assertEquals(null, tileFeedback(StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED))
        assertEquals("VPN is already in Quick Settings", tileFeedback(StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED))
        assertEquals("VPN tile added", tileFeedback(StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED))
    }

    @Test fun installedShortcutsReflectSystemState() {
        var state by mutableStateOf(SettingsState())
        compose.setContent { FamilyTheme { SettingsPage(state, {}) } }
        compose.onNodeWithText("Add Quick Settings tile").assertHasClickAction()
        compose.onNodeWithText("Add widget").assertHasClickAction()
        compose.runOnIdle { state = state.copy(tileAdded = true, widgetCount = 2) }
        compose.onNodeWithText("Quick Settings tile").assertHasNoClickAction()
        compose.onNodeWithText("2 widgets added").assertExists()
        compose.onNodeWithText("Add another widget").assertHasClickAction()
        compose.runOnIdle { state = SettingsState() }
        compose.onNodeWithText("Add Quick Settings tile").assertHasClickAction()
        compose.onNodeWithText("Add widget").assertHasClickAction()
    }

    @Test fun onlyThePrivateAliasAcceptsTunnelCommands() {
        val ctx = compose.activity
        val flags = android.content.pm.PackageManager.PackageInfoFlags.of(android.content.pm.PackageManager.GET_ACTIVITIES.toLong())
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, flags).activities!!.single {
            it.name == MainActivity.COMMAND_ALIAS
        }
        check(!info.exported)
        assertEquals(MainActivity::class.java.name, info.targetActivity)
        for (turn in listOf("on", "off")) {
            assertEquals(null, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TURN, turn).launchAction())
            assertEquals(null, Intent().putExtra(MainActivity.EXTRA_TURN, turn).launchAction())
        }
    }

    @Test fun clipboardMarksConnectionLogsAsSensitive() {
        val clip = logClip(listOf("Connected", "Public IP 192.0.2.1"))
        check(clip.description.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE) == true)
        assertEquals("Connected\nPublic IP 192.0.2.1", clip.getItemAt(0).text)
    }

    @Test fun restoreRebuildsOnlyTheCurrentPauseAction() {
        val ctx = compose.activity
        shadowOf(ctx.application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = ctx.getSystemService(NotificationManager::class.java)
        fun action() = shadowOf(manager.activeNotifications.single().notification.actions.single().actionIntent)
        val until = System.currentTimeMillis() + 300_000L
        Notices.showPause(ctx, until - 60_000)
        val previous = action()
        Prefs.setPause(ctx, until, wantUp = true)
        runBlocking { Vpn.restore(ctx.applicationContext) }
        check(previous.isCanceled)
        val intent = action().savedIntent
        assertEquals(PauseReceiver.ACTION_RESUME, intent.action)
        assertEquals(until, intent.getLongExtra(PauseReceiver.EXTRA_UNTIL, 0L))
        Notices.hidePause(ctx)
        Prefs.setPause(ctx, 0L, wantUp = false)
        runBlocking { Vpn.restore(ctx.applicationContext) }
        check(manager.activeNotifications.isEmpty())
    }

    @Test fun turningOffClearsBothTheDeadlineAndBootRestore() {
        val ctx = compose.activity
        Prefs.setPause(ctx, NOW + 300_000, wantUp = true, networkOnly = true)
        assertEquals(true, Prefs.networkPause(ctx))
        assertEquals(NOW + 300_000, Prefs.pauseUntil(ctx))
        assertEquals(true, Prefs.wantUp(ctx))
        Prefs.setPause(ctx, 0L, wantUp = false)
        assertEquals(0L, Prefs.pauseUntil(ctx))
        assertEquals(false, Prefs.networkPause(ctx))
        assertEquals(false, Prefs.wantUp(ctx))
    }

    @Test fun widgetUsesTheRequestedStateBeforeVerification() {
        val context = compose.activity
        val host = FrameLayout(context)
        val checked = setOf(Status.Kind.CONNECTING, Status.Kind.CHECKING, Status.Kind.PROTECTED, Status.Kind.PROBLEM, Status.Kind.STALE)
        for (kind in Status.Kind.entries) {
            val view = Widgets.build(context, R.layout.widget_wide, HomeState(kind), null).apply(context, host)
            val button = view.findViewById<CheckBox>(R.id.w_button)
            assertEquals(kind in checked, button.isChecked)
            assertEquals(!kind.busy, button.isEnabled)
            assertEquals(button.isChecked, tileState(kind) == Tile.STATE_ACTIVE)
            assertEquals(button.isEnabled, tileState(kind) != Tile.STATE_UNAVAILABLE)
            check(button.contentDescription.contains(if (kind == Status.Kind.PAUSED) "Resume now" else Status.action(kind)))
        }
    }

    @Test fun shieldKeepsItsBoundsAcrossConnectionPhases() {
        var kind by mutableStateOf(Status.Kind.OFF)
        compose.setContent {
            FamilyTheme {
                HomeScreen(HomeState(kind, protectedCheck, live, now = NOW),
                    onUseVpn = { kind = if (it) Status.Kind.CONNECTING else Status.Kind.DISCONNECTING })
            }
        }
        val control = compose.onNodeWithTag("vpn-control")
        control.assertTextEquals("Connect").assertHasClickAction().assertHeightIsEqualTo(216.dp).assertWidthIsEqualTo(216.dp)
        val initial = control.fetchSemanticsNode()
        val initialBounds = initial.boundsInRoot
        compose.mainClock.autoAdvance = false
        control.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(Status.Kind.CONNECTING, kind) }
        for (phase in listOf(Status.Kind.CONNECTING, Status.Kind.CHECKING, Status.Kind.PROTECTED)) {
            if (phase != Status.Kind.CONNECTING) compose.runOnIdle { kind = phase }
            repeat(16) {
                compose.mainClock.advanceTimeByFrame()
                val current = control.fetchSemanticsNode()
                assertEquals(initial.id, current.id)
                assertEquals(initialBounds, current.boundsInRoot)
            }
            control.assertTextEquals(if (phase == Status.Kind.CONNECTING) "Cancel" else "Disconnect")
        }
        compose.mainClock.autoAdvance = true
        control.performTouchInput { click(center) }
        control.assertTextEquals("Stopping").assertIsNotEnabled()
    }

    @Test @Config(qualifiers = "w360dp-h800dp-night-xhdpi")
    fun summaryAndShortcutsStayInPlaceOnCompactPhones() {
        var kind by mutableStateOf(Status.Kind.OFF)
        compose.setContent {
            FamilyTheme {
                HomeScreen(HomeState(kind, protectedCheck, live, days = days, now = NOW, pauseUntil = NOW + 300_000))
            }
        }
        fun bounds() = listOf(
            compose.onNodeWithTag("vpn-control"),
            compose.onNodeWithTag("vpn-summary"),
            compose.onNodeWithText("App exclusions"),
        ).map { it.fetchSemanticsNode().boundsInRoot }
        val initial = bounds()
        var pauseBounds: androidx.compose.ui.geometry.Rect? = null
        for (phase in listOf(Status.Kind.CONNECTING, Status.Kind.CHECKING, Status.Kind.PROTECTED, Status.Kind.PAUSING, Status.Kind.PAUSED)) {
            compose.runOnIdle { kind = phase }
            compose.mainClock.advanceTimeBy(1200)
            compose.waitForIdle()
            assertEquals(phase.name, initial, bounds())
            when (phase) {
                Status.Kind.PROTECTED -> {
                    pauseBounds = compose.onNodeWithText("Pause").assertHasClickAction().fetchSemanticsNode().boundsInRoot
                }
                Status.Kind.PAUSING -> {
                    compose.onNodeWithTag("vpn-control").assertIsNotEnabled()
                    compose.onNodeWithText("Pausing…").assertExists()
                    compose.onNodeWithText("Disconnecting…").assertDoesNotExist()
                    assertEquals(pauseBounds, compose.onNodeWithText("Pause").assertIsNotEnabled().fetchSemanticsNode().boundsInRoot)
                }
                Status.Kind.PAUSED -> {
                    compose.onNodeWithTag("vpn-control").assertTextEquals("Resume").assertIsEnabled()
                    compose.onNodeWithText("Stay off").assertHasClickAction()
                }
                else -> Unit
            }
        }
    }

    @Test fun summaryHandlesSamplingBetweenClockTicksAndDropsStaleRates() {
        var now by mutableLongStateOf(NOW - 500)
        compose.setContent {
            FamilyTheme {
                HomeScreen(HomeState(Status.Kind.PROTECTED, protectedCheck, live, now = now))
            }
        }
        val rate = Format.rate(live.history.last().down)
        compose.onNodeWithContentDescription(rate, useUnmergedTree = true).assertExists()
        compose.runOnIdle { now = NOW + 5_001 }
        compose.onNodeWithContentDescription(rate, useUnmergedTree = true).assertDoesNotExist()
        compose.onAllNodesWithText("Waiting", useUnmergedTree = true).assertCountEquals(2)
    }

    @Test fun turnOffWhilePausedCancelsResume() {
        var command: Boolean? = null
        compose.setContent {
            FamilyTheme {
                HomeScreen(HomeState(Status.Kind.PAUSED, now = NOW, pauseUntil = NOW + 300_000),
                    onUseVpn = { command = it })
            }
        }
        compose.onNodeWithText("Stay off").performClick()
        compose.runOnIdle { assertEquals(false, command) }
    }

    @Test fun pauseAndPowerUseIndependentTargets() {
        var state by mutableStateOf(Status.Kind.PROTECTED)
        val commands = mutableListOf<Boolean>()
        var duration = 0
        compose.setContent {
            FamilyTheme {
                HomeScreen(HomeState(state, protectedCheck, live, now = NOW, pauseUntil = NOW + duration * 60_000L),
                    onDetails = { error("Pause must not open usage") },
                    onPause = { duration = it.minutes; state = Status.Kind.PAUSED },
                    onUseVpn = { commands += it; state = if (it) Status.Kind.PROTECTED else Status.Kind.OFF })
            }
        }
        val control = compose.onNodeWithTag("vpn-control")
        val pause = compose.onNodeWithTag("vpn-pause")
        val target = control.fetchSemanticsNode().boundsInRoot
        for ((label, minutes) in listOf("5 minutes" to 5, "15 minutes" to 15, "1 hour" to 60)) {
            control.assertTextEquals("Disconnect")
            pause.assertTextEquals("Pause").performTouchInput { click(center) }
            compose.onNodeWithText(label).performClick()
            compose.runOnIdle { assertEquals(minutes, duration) }
            assertEquals(target, control.assertTextEquals("Resume").fetchSemanticsNode().boundsInRoot)
            pause.assertDoesNotExist()
            if (minutes == 60) compose.onNodeWithText("Stay off").performTouchInput { click(center) }
            else control.performTouchInput { click(center) }
        }
        control.assertTextEquals("Connect")
        pause.assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(true, true, false), commands) }
    }

    @Test @Config(qualifiers = "w320dp-h640dp-night-xhdpi")
    fun compactResumeUsesTheCentralTarget() = checkPauseTarget()

    @Test @Config(qualifiers = "w360dp-h800dp-night-xhdpi", fontScale = 2f)
    fun largeTextKeepsTheResumeTargetInPlace() = checkPauseTarget()

    private fun checkPauseTarget() {
        var paused by mutableStateOf(false)
        compose.setContent {
            FamilyTheme {
                HomeScreen(HomeState(if (paused) Status.Kind.PAUSED else Status.Kind.PROTECTED,
                    protectedCheck, live, now = NOW, pauseUntil = NOW + 300_000),
                    onPause = { paused = true }, onUseVpn = { check(it); paused = false })
            }
        }
        val pause = compose.onNodeWithContentDescription("Pause VPN")
        pause.assertWidthIsEqualTo(48.dp)
        val target = compose.onNodeWithTag("vpn-control").fetchSemanticsNode().boundsInRoot
        pause.performClick()
        compose.onNodeWithText("5 minutes").performClick()
        val resume = compose.onNodeWithTag("vpn-control").assertTextEquals("Resume")
        compose.onNodeWithText("Stay off").assertHasClickAction()
        assertEquals(target, resume.fetchSemanticsNode().boundsInRoot)
        resume.performClick()
        pause.assertIsDisplayed()
    }

    @Test fun rapidChangesKeepTheControlAndAnnounceTheCurrentStatus() {
        var state by mutableStateOf(HomeState(Status.Kind.OFF))
        compose.setContent { FamilyTheme { HomeScreen(state) } }
        val control = compose.onNodeWithTag("vpn-control")
        val bounds = control.fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        fun show(next: HomeState, expected: String) {
            compose.runOnIdle { state = next }
            // Dispatch layout between frames so the subcomposed button receives each state.
            repeat(3) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
            compose.onNodeWithText(expected).assertExists()
            val node = control.fetchSemanticsNode()
            assertEquals(bounds, node.boundsInRoot)
            assertEquals(expected, node.config[SemanticsProperties.StateDescription])
        }
        show(HomeState(Status.Kind.CONNECTING), "Connecting…")
        show(HomeState(Status.Kind.DISCONNECTING), "Disconnecting…")
        show(HomeState(Status.Kind.OFF), "Not protected")
        show(HomeState(Status.Kind.CONNECTING), "Connecting…")
        show(HomeState(Status.Kind.PROTECTED, protectedCheck), "Protected")
        show(HomeState(Status.Kind.CHECKING), "Checking route")
        show(HomeState(Status.Kind.PROBLEM, Health.Check(Health.State.PROBLEM, portal = true)), "Sign in to Wi-Fi")
        show(HomeState(Status.Kind.OFF, error = "Server unavailable"), "Couldn't connect")
        compose.mainClock.autoAdvance = true
        control.assertTextEquals("Try again").assertIsEnabled()
    }

    @Test fun setupUsesImportInsteadOfAnInactiveSwitch() {
        var imports = 0
        compose.setContent {
            FamilyTheme { HomeScreen(HomeState(Status.Kind.SETUP), onImport = { imports++ }) }
        }
        compose.onNodeWithText("Use VPN").assertDoesNotExist()
        val help = compose.onNodeWithText("Profile requirements")
        compose.onNodeWithText("One server").assertDoesNotExist()
        help.performClick()
        compose.onNodeWithText("Full tunnel").assertIsDisplayed()
        compose.waitForIdle()
        save("home-requirements")
        help.performClick()
        compose.onNodeWithText("Full tunnel").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, imports) }
        compose.onNodeWithTag("vpn-control").assertTextEquals("Import profile").performClick()
        compose.runOnIdle { assertEquals(1, imports) }
    }

    @Test fun scrollingFromTheShieldDoesNotDisconnect() {
        compose.setContent {
            FamilyTheme {
                HomeScreen(HomeState(Status.Kind.PROTECTED, protectedCheck, live, now = NOW),
                    onUseVpn = { error("Scrolling must not toggle VPN") })
            }
        }
        compose.onNodeWithTag("vpn-control").performTouchInput { swipeUp() }
        compose.onNodeWithText("Protected").assertExists()
    }

    @Test fun cancelAndRetryUseTheVisibleAction() {
        var state by mutableStateOf(HomeState(Status.Kind.CONNECTING))
        val commands = mutableListOf<Boolean>()
        compose.setContent { FamilyTheme { HomeScreen(state, onUseVpn = { commands += it }) } }
        val control = compose.onNodeWithTag("vpn-control")
        control.assertTextEquals("Cancel").performClick()
        compose.runOnIdle { state = HomeState(Status.Kind.OFF, error = "Server unavailable") }
        control.assertTextEquals("Try again").performClick()
        compose.runOnIdle { state = HomeState(Status.Kind.PROBLEM) }
        control.assertTextEquals("Disconnect").performClick()
        compose.runOnIdle { assertEquals(listOf(false, true, false), commands) }
    }

    @Test fun recheckDoesNotReconnect() {
        var checks = 0
        compose.setContent {
            FamilyTheme {
                HomeScreen(HomeState(Status.Kind.PROBLEM), onUseVpn = { error("Unexpected VPN toggle") },
                    onCheck = { checks++ })
            }
        }
        compose.onNodeWithTag("vpn-control").assertTextEquals("Disconnect")
        compose.onNodeWithText("Check again").performClick()
        compose.runOnIdle { assertEquals(1, checks) }
    }

    @Test fun networkPauseIgnoresVpnAndSameNetworkAndReleasesBothCallbacks() {
        val ctx = compose.activity
        val manager = shadowOf(ctx.getSystemService(ConnectivityManager::class.java))
        val callbacks = manager.networkCallbacks.toSet()
        val intents = manager.networkCallbackPendingIntents.toSet()
        val wifi = ShadowNetwork.newInstance(101)
        val data = ShadowNetwork.newInstance(102)
        val physical = ShadowNetworkCapabilities.newInstance()
        shadowOf(physical).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        val vpn = ShadowNetworkCapabilities.newInstance()
        shadowOf(vpn).removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        var changes = 0
        check(NetworkRules.watchPause(ctx, wifi) { changes++ })
        try {
            val monitor = (manager.networkCallbacks - callbacks).single()
            check(manager.networkCallbackPendingIntents.isNotEmpty())
            monitor.onCapabilitiesChanged(wifi, physical)
            monitor.onCapabilitiesChanged(data, vpn)
            assertEquals(0, changes)
            monitor.onCapabilitiesChanged(data, physical)
            assertEquals(1, changes)
        } finally {
            NetworkRules.stopWatchingPause(ctx)
        }
        assertEquals(callbacks, manager.networkCallbacks)
        assertEquals(intents, manager.networkCallbackPendingIntents)
    }

    @Test fun networkPauseUsesItsOwnActionAndDeadline() {
        var option by mutableStateOf<PauseOption?>(null)
        compose.setContent {
            FamilyTheme {
                HomeScreen(HomeState(if (option == null) Status.Kind.PROTECTED else Status.Kind.PAUSED,
                    now = NOW, pauseUntil = NOW + 3_600_000, networkPause = option == PauseOption.NETWORK),
                    onPause = { option = it })
            }
        }
        compose.onNodeWithText("Pause").performClick()
        compose.onNodeWithText("This network (up to 1 hour)").performClick()
        compose.runOnIdle { assertEquals(PauseOption.NETWORK, option) }
        compose.onNodeWithText("Resumes on network change", substring = true).assertExists()
        compose.onNodeWithTag("vpn-control").assertTextEquals("Resume")
        compose.onNodeWithText("Stay off").assertIsEnabled()
    }

    @Test fun pauseAndResume() {
        var minutes by mutableIntStateOf(0)
        compose.setContent {
            FamilyTheme {
                val kind = if (minutes == 0) Status.Kind.PROTECTED else Status.Kind.PAUSED
                HomeScreen(HomeState(kind, protectedCheck, now = NOW, pauseUntil = NOW + minutes * 60_000),
                    onPause = { minutes = it.minutes }, onUseVpn = { if (it) minutes = 0 })
            }
        }
        compose.onNodeWithText("Pause").performClick()
        compose.onNodeWithText("15 minutes").performClick()
        compose.onNodeWithContentDescription("15:00").assertExists()
        compose.onNodeWithTag("vpn-control").assertTextEquals("Resume")
        compose.onNodeWithText("Resume").performClick()
        compose.onNodeWithText("Protected").assertExists()
    }

    @Test fun checkingNeverShowsOldRoute() {
        compose.setContent {
            FamilyTheme { DetailsPage(HomeState(Status.Kind.CHECKING, protectedCheck), {}, {}) }
        }
        compose.onNodeWithText("Checking route").assertExists()
        compose.onNodeWithText("141.147.10.20").assertDoesNotExist()
        compose.onNodeWithText("Protected").assertDoesNotExist()
    }

    @Test fun searchByPackageAndClear() {
        val app = AppEntry("org.telegram.messenger", "Telegram", null)
        var excluded by mutableStateOf(setOf<String>())
        compose.setContent {
            FamilyTheme {
                AppsPage(listOf(app), excluded, {}) { excluded = it; true }
            }
        }
        compose.onNodeWithText("Search apps").performClick()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("missing")
        compose.onNodeWithText("No matches").assertExists()
        field.performTextReplacement("messenger")
        compose.onNodeWithText("org.\u200Btelegram.\u200Bmessenger").assertExists()
        compose.onNodeWithText("Telegram").performClick()
        compose.onNodeWithText("Outside VPN").assertExists()
        compose.onNodeWithContentDescription("Close search").performClick()
        compose.onNodeWithText("Telegram").assertIsOn()
        compose.onNodeWithText("org.\u200Btelegram.\u200Bmessenger").assertDoesNotExist()
        compose.runOnIdle { assertEquals(setOf(app.pkg), excluded) }
    }

    @Test fun savedExclusionsStayRemovableAndSameNamesAreDistinct() {
        val apps = listOf(AppEntry("one.app", "Notes", null), AppEntry("two.app", "Notes", null))
        var selected by mutableStateOf(setOf("old.app", "two.app"))
        compose.setContent {
            FamilyTheme {
                AppsPage(apps, selected, {}) { selected = it; true }
            }
        }
        compose.onNodeWithText("one.\u200Bapp").assertIsOff()
        compose.onNodeWithText("two.\u200Bapp").assertIsOn()
        compose.onNodeWithText("Outside VPN").performClick()
        compose.onNodeWithContentDescription("Remove exclusion for old.app").performClick()
        compose.onNodeWithText("Not in app list").assertDoesNotExist()
        compose.onNodeWithText("two.\u200Bapp").assertIsOn()
        compose.runOnIdle { assertEquals(setOf("two.app"), selected) }
    }

    @Test fun oldRulesStayInactiveAndOpenWifiCannotBeTrusted() {
        var wifi by mutableStateOf(WifiPoint("Home", "02:00:00:ab:cd:ef", 0))
        compose.setContent {
            FamilyTheme { NetworksPage(SettingsState(wifi = wifi, legacy = setOf("Home")), {}) }
        }
        compose.onNodeWithContentDescription("Trust Home").assertDoesNotExist()
        compose.onNodeWithText("Inactive", substring = true).assertExists()
        compose.runOnIdle { wifi = wifi.copy(security = 4) }
        compose.onNodeWithText("Confirm access point", substring = true).assertExists()
        compose.onNodeWithContentDescription("Trust Home").assertHasClickAction()
    }

    @Test fun wifiUsesExplicitAddAndRemoveActions() {
        var trusted by mutableStateOf(emptySet<WifiPoint>())
        compose.setContent {
            FamilyTheme {
                NetworksPage(SettingsState(wifi = WifiPoint("Home", "02:00:00:00:12:34", 4), trusted = trusted), {},
                    onTrust = { trusted = trusted + it }, onUntrust = { trusted = trusted - it })
            }
        }
        compose.onNodeWithText("Home").assertHasNoClickAction()
        compose.onNodeWithContentDescription("Trust Home").assertWidthIsEqualTo(48.dp).performClick()
        compose.onNodeWithText("Connected · Trusted · 00:12:34").assertExists()
        compose.onNodeWithContentDescription("Remove Home from trusted Wi-Fi").performClick()
        compose.onNodeWithContentDescription("Trust Home").assertExists()
        compose.runOnIdle { check(trusted.isEmpty()) }
    }

    @Test fun optionalDiagnosticsDoNotDelayTheResultOrFlashUnavailable() {
        var route by mutableStateOf(protectedCheck.copy(ipv6 = null, latencyMs = null, diagnosticsPending = true))
        compose.setContent {
            FamilyTheme { DetailsPage(HomeState(Status.Kind.PROTECTED, route), {}, {}) }
        }
        compose.onNodeWithText("Protected").assertExists()
        compose.onAllNodesWithText("Checking…").assertCountEquals(2)
        compose.onNodeWithText("Unavailable").assertDoesNotExist()
        compose.runOnIdle { route = protectedCheck }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("31 ms").assertExists()
        compose.onNodeWithText("Checking…").assertDoesNotExist()
    }

    @Test fun lockdownNeverOffersAPauseForWifiSignIn() {
        val portal = Health.Check(Health.State.PROBLEM, portal = true)
        compose.setContent { FamilyTheme { HomeScreen(HomeState(Status.Kind.PROBLEM, portal, lockdown = true)) } }
        compose.onNodeWithText("Pause to sign in").assertDoesNotExist()
        compose.onNodeWithText("Android blocks connections without VPN.", substring = true).assertExists()
    }

    @Test fun lockdownExplainsBlockedAppsAndSwitches() {
        compose.setContent {
            FamilyTheme {
                AppsPage(listOf(AppEntry("sample", "Example", null)), setOf("sample"), {}, lockdown = true, batch = true) { true }
            }
        }
        compose.onNodeWithText("Android blocks internet access for excluded apps.").assertExists()
        compose.onNodeWithText("Example").assertIsOn().assert(hasStateDescription("Internet blocked")).performClick()
        compose.onNodeWithText("Example").assertIsOff().assert(hasStateDescription("Will use VPN after Apply"))
        compose.onNodeWithText("Apply").assertIsEnabled()
        compose.onNodeWithText("Android blocks internet access for excluded apps.").assertIsDisplayed()
    }

    @Test fun offHidesChecksAndSessionData() {
        compose.setContent {
            FamilyTheme { DetailsPage(HomeState(Status.Kind.OFF, protectedCheck, live, days = days), {}, {}) }
        }
        compose.onNodeWithContentDescription("Check again").assertDoesNotExist()
        compose.onNodeWithText("Public IP").assertDoesNotExist()
        compose.onNodeWithText("Last 30 days").assertExists()
    }

    @Test fun chartSupportsTapDragAndAccessibleSteps() {
        compose.setContent {
            FamilyTheme { DetailsPage(HomeState(Status.Kind.OFF, now = NOW, days = days), {}, {}) }
        }
        val chart = compose.onNodeWithContentDescription("Daily traffic")
        val bounds = chart.fetchSemanticsNode().boundsInRoot
        fun checkDay(i: Int) {
            val node = chart.fetchSemanticsNode()
            assertEquals(i.toFloat(), node.config[SemanticsProperties.ProgressBarRangeInfo].current)
            check(node.config[SemanticsProperties.StateDescription].endsWith(Format.bytes(days[i])))
            assertEquals(bounds, node.boundsInRoot)
        }
        checkDay(days.lastIndex)
        chart.performTouchInput { click(centerLeft) }
        checkDay(0)
        chart.performTouchInput { swipe(centerLeft, centerRight) }
        checkDay(days.lastIndex)
        chart.performSemanticsAction(SemanticsActions.SetProgress) { it(12f) }
        checkDay(12)
        chart.performTouchInput { swipeUp() }
        checkDay(12)
    }

    @Test fun selectingNeighboursKeepsTheListStable() {
        val apps = listOf("Aster", "Birch", "Cedar").map { AppEntry("test.$it", it, null) }
        var selected by mutableStateOf(emptySet<String>())
        compose.setContent {
            FamilyTheme {
                AppsPage(apps, selected, {}) { selected = it; true }
            }
        }
        val second = compose.onNodeWithText("Birch")
        val bounds = second.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("Aster").performClick()
        assertEquals(bounds, second.fetchSemanticsNode().boundsInRoot)
        second.performClick()
        compose.onNodeWithText("Outside VPN").performClick()
        second.assertIsOn()
        compose.onNodeWithText("Cedar").assertDoesNotExist()
        compose.onNodeWithText("All apps").performClick()
        compose.onNodeWithText("Cedar").assertIsOff()
        assertEquals(bounds, second.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun failedExclusionsKeepDraftForRetryAndDiscard() {
        val apps = listOf("Aster", "Birch").map { AppEntry("test.$it", it, null) }
        var selected by mutableStateOf(emptySet<String>())
        val changes = mutableListOf<Set<String>>()
        compose.setContent {
            FamilyTheme {
                AppsPage(apps, selected, {}, batch = true) {
                    changes += it
                    val success = changes.size != 2
                    if (success) selected = it
                    success
                }
            }
        }
        compose.onNodeWithText("Aster").performClick()
        compose.onNodeWithText("Birch").performClick()
        compose.runOnIdle { check(changes.isEmpty()) }
        compose.onNodeWithText("Apply").performClick()
        compose.runOnIdle { assertEquals(listOf(setOf("test.Aster", "test.Birch")), changes) }
        compose.onNodeWithText("Birch").performClick()
        compose.onNodeWithText("Apply").performClick()
        compose.onNodeWithText("Birch").assertIsOff().assert(hasStateDescription("Will use VPN after Apply"))
        compose.runOnIdle { assertEquals(setOf("test.Aster", "test.Birch"), selected) }
        compose.onNodeWithText("Apply").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(changes[1], changes[2])
            assertEquals(setOf("test.Aster"), selected)
        }
        compose.onNodeWithText("Apply").assertDoesNotExist()
        compose.onNodeWithText("Aster").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.onNodeWithText("Aster").assertIsOn()
        compose.runOnIdle { assertEquals(3, changes.size) }
    }

    @Test fun vibrationSettingsStayAccessibleWhenDisabled() {
        var open by mutableStateOf(false)
        var enabled by mutableStateOf(false)
        compose.setContent {
            FamilyTheme {
                if (open) {
                    VibrationsContent(emptyMap(), true, enabled, onEnabled = { enabled = it })
                } else SettingsPage(SettingsState(haptics = enabled), {}, onVibrations = { open = true })
            }
        }
        compose.onNodeWithText("App exclusions").assertDoesNotExist()
        compose.onNodeWithText("Network rules").assertDoesNotExist()
        compose.onNodeWithText("Vibration").performClick()
        compose.onNodeWithText("Seal").assertDoesNotExist()
        compose.onNodeWithText("Use vibration").assertIsOff().performClick()
        compose.onNodeWithText("Preview vibration").assertIsDisplayed()
        compose.onNodeWithText("Seal").assertDoesNotExist()
        compose.onNodeWithText("Customize patterns").performClick()
        compose.onNodeWithText("Seal").assertExists()
        compose.onNodeWithText("Use vibration").assertIsOn().performClick()
        compose.onNodeWithText("Seal").assertDoesNotExist()
    }

    @Test fun trustedWifiExplainsOffAndOffersNetworkRules() {
        var opened = false
        compose.setContent {
            FamilyTheme { HomeScreen(HomeState(Status.Kind.OFF, offByRule = true, trustedCount = 1),
                onNetworks = { opened = true }) }
        }
        compose.onNodeWithText("VPN turned off on trusted Wi-Fi").assertExists()
        compose.onNodeWithText("Network rules").performClick()
        compose.runOnIdle { check(opened) }
    }

    @Test fun filterPreservesScrollWhenReturningToAllApps() {
        val apps = List(60) { AppEntry("app.$it", "App $it", null) }
        var selected by mutableStateOf(emptySet<String>())
        compose.setContent {
            FamilyTheme {
                AppsPage(apps, selected, {}) { selected = it; true }
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        val app = compose.onNodeWithText("App 30")
        val before = app.fetchSemanticsNode().boundsInRoot
        app.performClick()
        compose.onNodeWithText("Outside VPN").performClick()
        app.assertIsOn()
        compose.onNodeWithText("All apps").performClick()
        assertEquals(before, app.fetchSemanticsNode().boundsInRoot)
    }
}
