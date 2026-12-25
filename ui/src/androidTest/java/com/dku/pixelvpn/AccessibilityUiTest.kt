package com.dku.pixelvpn

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import org.junit.Test

/**
 * Google's Accessibility Test Framework on every page and state, on a real Android: touch
 * targets, contrast, labels for TalkBack. UI fixtures only; no tunnel is started.
 */
@OptIn(ExperimentalTestApi::class)
class AccessibilityUiTest {
    private fun check(content: @Composable () -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ua.olex.family.FamilyTheme() { content() } }
        enableAccessibilityChecks()
        onRoot().tryPerformAccessibilityChecks()
    }

    private val now = System.currentTimeMillis()
    private val ok = Health.Check(Health.State.PROTECTED, "Wi-Fi", "141.147.10.20", "Germany", true, "Reachable via VPN", 31, at = now)
    private val live = Vpn.Live(2_400_000, 180_000, 812_000_000, 44_000_000, now - 600_000, now - 30_000, List(60) { Rates.Sample(1_000_000L, 90_000L, now - (59 - it) * 1000L) })
    private val days = List(30) { (it * 1_300_000_000L) % 9_000_000_000L }

    @Test fun setup() = check { HomeScreen(HomeState(Status.Kind.SETUP, now = now)) }
    @Test fun off() = check { HomeScreen(HomeState(Status.Kind.OFF, monthBytes = 48_000_000_000, now = now)) }
    @Test fun protectedHome() = check { HomeScreen(HomeState(Status.Kind.PROTECTED, ok, live, 48_000_000_000, now = now)) }
    @Test fun portal() = check {
        HomeScreen(HomeState(Status.Kind.PROBLEM, Health.Check(Health.State.PROBLEM, "Wi-Fi", portal = true, message = "This Wi-Fi wants you to sign in first."), live, now = now))
    }
    @Test fun paused() = check { HomeScreen(HomeState(Status.Kind.PAUSED, now = now, pauseUntil = now + 900_000)) }
    @Test fun networkPause() = check {
        HomeScreen(HomeState(Status.Kind.PAUSED, now = now, pauseUntil = now + 3_600_000, networkPause = true))
    }
    @Test fun details() = check { DetailsPage(HomeState(Status.Kind.PROTECTED, ok, live, 48_000_000_000, now = now, days = days, port = 443), {}, {}) }
    @Test fun settings() = check { SettingsPage(SettingsState(system = true to true, server = "141.147.10.20:51820", version = "1.1.0"), {}) }
    @Test fun apps() = check {
        AppsPage(listOf(AppEntry("com.ftband.mono", "monobank", null), AppEntry("org.telegram.messenger", "Telegram", null)), setOf("com.ftband.mono"), {}, onChange = { true })
    }
    @Test fun networks() = check { NetworksPage(SettingsState(wifi = WifiPoint("Guest", "02:00:00:00:12:34", 2)), {}) }
    @Test fun profile() = check { ProfilePage("192.0.2.1:51820", {}, {}, {}) }
    @Test fun vibrations() = check { VibrationsContent(emptyMap(), true) }
    @Test fun checking() = check { HomeScreen(HomeState(Status.Kind.CHECKING, now = now)) }
    @Test fun log() = check { LogPage(listOf("12:00:01  Connected"), {}, {}, {}) }
}
