package com.dku.pixelvpn

import androidx.compose.runtime.*
import org.junit.Test
import org.robolectric.annotation.Config
import ua.olex.family.FamilyTheme

/** Review every destination at phone width, including both palettes and maximum type. */
class GalleryTest : GalleryFixture() {
    @Test @Config(qualifiers = "w360dp-h800dp-night-xhdpi")
    fun compact() = gallery("dark")

    @Test @Config(qualifiers = "w360dp-h800dp-notnight-xhdpi")
    fun light() = gallery("light")

    @Test @Config(qualifiers = "w360dp-h800dp-night-xhdpi", fontScale = 2f)
    fun large() = gallery("large")

    @Test @Config(qualifiers = "w360dp-h800dp-notnight-xhdpi", fontScale = 2f)
    fun lightLarge() = gallery("light-large")

    private fun gallery(theme: String) {
        val state = HomeState(Status.Kind.PROTECTED, protectedCheck, live, 48_300_000_000, now = NOW,
            days = days, bypassCount = 1, trustedCount = 1, protectElsewhere = true)
        val settings = SettingsState(server = "192.0.2.1:51820", version = "1.14.0", tileAdded = true, widgetCount = 1,
            trusted = setOf(WifiPoint("Apartment", "02:00:00:00:42:21", 4)), wifi = WifiPoint("Guest Wi-Fi", "02:00:00:00:12:34", 2), protectElsewhere = true)
        val apps = listOf(AppEntry("com.ftband.mono", "monobank", null),
            AppEntry("org.telegram.messenger", "Telegram", null))
        val pages = listOf("session", "connection", "usage", "settings", "networks", "profile",
            "apps", "vibrations", "diagnostics", "setup", "off", "trusted", "checking", "pausing", "paused", "network-pause", "problem", "portal")
        var current by mutableStateOf(pages.first())
        compose.setContent {
            FamilyTheme {
                key(current) {
                    when (current) {
                        "session" -> HomeScreen(state)
                        "connection" -> DetailsPage(state, {}, {})
                        "usage" -> DetailsPage(state.copy(kind = Status.Kind.OFF, live = null), {}, {})
                        "settings" -> SettingsPage(settings, {})
                        "networks" -> NetworksPage(settings, {})
                        "profile" -> ProfilePage(settings.server, {}, {}, {})
                        "apps" -> AppsPage(apps, setOf(apps.first().pkg), {}) { true }
                        "vibrations" -> VibrationsContent(emptyMap(), true)
                        "diagnostics" -> LogPage(listOf("12:00:01  Connected", "12:00:03  Route checked"), {}, {}, {})
                        "setup" -> HomeScreen(HomeState(Status.Kind.SETUP))
                        "off" -> HomeScreen(state.copy(kind = Status.Kind.OFF, live = null))
                        "trusted" -> HomeScreen(state.copy(kind = Status.Kind.OFF, live = null, offByRule = true))
                        "checking" -> HomeScreen(state.copy(kind = Status.Kind.CHECKING, check = Health.Check(Health.State.CHECKING)))
                        "pausing" -> HomeScreen(state.copy(kind = Status.Kind.PAUSING))
                        "paused" -> HomeScreen(state.copy(kind = Status.Kind.PAUSED, live = null, pauseUntil = NOW + 300_000))
                        "network-pause" -> HomeScreen(state.copy(kind = Status.Kind.PAUSED, live = null,
                            pauseUntil = NOW + 3_600_000, networkPause = true))
                        "problem", "portal" -> HomeScreen(state.copy(kind = Status.Kind.PROBLEM,
                            check = Health.Check(Health.State.PROBLEM, portal = current == "portal", dns = false, message = "VPN is on, but websites may not load.")))
                    }
                }
            }
        }
        pages.forEach { page ->
            compose.runOnIdle { current = page }
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            save("gallery-$theme-$page")
        }
    }
}
