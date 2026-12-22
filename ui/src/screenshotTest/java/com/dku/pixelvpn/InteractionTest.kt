package com.dku.pixelvpn

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test
import ua.olex.family.FamilyTheme

class InteractionTest : GalleryFixture() {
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

    @Test fun turnOffWhilePausedCancelsResume() {
        var command: Boolean? = null
        compose.setContent {
            FamilyTheme {
                HomeScreen(HomeState(Status.Kind.PAUSED, now = NOW, pauseUntil = NOW + 300_000),
                    onUseVpn = { command = it })
            }
        }
        compose.onNodeWithText("Turn off VPN").performClick()
        compose.runOnIdle { assertEquals(false, command) }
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
        compose.onNodeWithText("Check again").performClick()
        compose.runOnIdle { assertEquals(1, checks) }
    }

    @Test fun pauseAndResume() {
        var minutes by mutableIntStateOf(0)
        compose.setContent {
            FamilyTheme {
                val kind = if (minutes == 0) Status.Kind.PROTECTED else Status.Kind.PAUSED
                HomeScreen(HomeState(kind, protectedCheck, now = NOW, pauseUntil = NOW + minutes * 60_000),
                    onPause = { minutes = it }, onUseVpn = { if (it) minutes = 0 })
            }
        }
        compose.onNodeWithText("Pause VPN").performClick()
        compose.onNodeWithText("15 minutes").performClick()
        compose.onNodeWithContentDescription("15:00").assertExists()
        compose.onNodeWithTag("vpn-control").assertTextEquals("Resume now").performClick()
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
        val app = AppEntry("org.telegram.messenger", "Telegram", null, false)
        var excluded by mutableStateOf(setOf<String>())
        compose.setContent {
            FamilyTheme {
                AppsPage(listOf(app), excluded, {}) { pkg, on ->
                    excluded = if (on) excluded + pkg else excluded - pkg
                }
            }
        }
        compose.onNodeWithText("Search apps").performClick()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("missing")
        compose.onNodeWithText("No matches").assertExists()
        field.performTextReplacement("messenger")
        compose.onNodeWithText("Telegram").performClick()
        compose.onNodeWithText("Outside VPN").assertExists()
        compose.onNodeWithContentDescription("Close search").performClick()
        compose.onNodeWithText("Telegram").assertIsOn()
        compose.runOnIdle { assertEquals(setOf(app.pkg), excluded) }
    }

    @Test fun offHidesChecksAndSessionData() {
        compose.setContent {
            FamilyTheme { DetailsPage(HomeState(Status.Kind.OFF, protectedCheck, live, days = days), {}, {}) }
        }
        compose.onNodeWithContentDescription("Check again").assertDoesNotExist()
        compose.onNodeWithText("Public IP").assertDoesNotExist()
        compose.onNodeWithText("Last 30 days").assertExists()
    }
}
