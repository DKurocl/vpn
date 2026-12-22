package com.dku.pixelvpn

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import org.junit.Assert.assertEquals
import org.junit.Test
import ua.olex.family.FamilyTheme

class InteractionTest : GalleryFixture() {
    @Test fun recheckDoesNotReconnect() {
        var checks = 0
        compose.setContent {
            FamilyTheme {
                HomeScreen(HomeState(Status.Kind.PROBLEM), onToggle = { error("Unexpected VPN toggle") },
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
                    onPause = { minutes = it }, onResume = { minutes = 0 })
            }
        }
        compose.onNodeWithText("Pause").performClick()
        compose.onNodeWithText("15 minutes").performClick()
        compose.onNodeWithContentDescription("15:00").assertExists()
        compose.onNodeWithText("Resume now").performClick()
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
