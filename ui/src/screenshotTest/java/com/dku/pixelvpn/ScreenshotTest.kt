package com.dku.pixelvpn

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Every page and state rendered on the JVM and compared with its golden (Goldens.kt).
 * Run: gradle :ui:testDebugUnitTest --tests '*ScreenshotTest*' -Pscreenshots=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w448dp-h960dp-night-xxhdpi")
abstract class GalleryFixture {
    protected companion object { const val NOW = 1_794_484_800_000L }

    @get:Rule(order = 0) val optIn = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() { assumeTrue(System.getProperty("screenshots") == "true"); base.evaluate() }
        }
    }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    protected fun save(name: String, view: View = compose.activity.findViewById(android.R.id.content), background: Int? = null) {
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).also { c -> background?.let(c::drawColor) }.also(view::draw)
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Goldens.check(name, bitmap)
    }

    protected fun shoot(name: String, content: @Composable () -> Unit) {
        compose.setContent { ua.olex.family.FamilyTheme { content() } }
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
        save(name)
    }

    protected val protectedCheck = Health.Check(
        Health.State.PROTECTED, "Wi-Fi", "141.147.10.20", "Germany", true, "Observed exit · 2001:db8::21", 31, at = NOW,
        dnsConfig = "Servers match profile", ipv6Route = true,
    )
    protected val live = Vpn.Live(
        rxRate = 2_400_000, txRate = 180_000, rx = 812_000_000, tx = 44_000_000, since = NOW - 5_420_000, handshakeAt = NOW - 41_000,
        history = List(60) { i ->
            Rates.Sample(1_000_000L + (800_000 * kotlin.math.sin(i / 3.0)).toLong() + i * 15_000L,
                90_000L + (i % 7) * 45_000L, NOW - (59 - i) * 1000L)
        },
    )

    protected val days = List(30) { i -> if (i % 9 == 4) 0L else 400_000_000L + (i * 731_000_000L) % 4_200_000_000L }
}

class ScreenshotTest : GalleryFixture() {
    @Test fun setup() = shoot("home-setup") { HomeScreen(HomeState(Status.Kind.SETUP, now = NOW)) }
    @Test fun off() = shoot("home-off") { HomeScreen(HomeState(Status.Kind.OFF, days = days, monthBytes = 48_300_000_000, now = NOW)) }
    @Test fun disconnecting() = shoot("home-disconnecting") { HomeScreen(HomeState(Status.Kind.DISCONNECTING, now = NOW)) }

    @Config(qualifiers = "w320dp-h640dp-night-xhdpi", fontScale = 2f)
    @Test fun narrow() = shoot("home-narrow") {
        HomeScreen(HomeState(Status.Kind.PROTECTED, protectedCheck, live, now = NOW))
    }

    @Config(qualifiers = "w320dp-h640dp-notnight-xhdpi")
    @Test fun narrowPaused() = shoot("home-narrow-paused") {
        HomeScreen(HomeState(Status.Kind.PAUSED, now = NOW, pauseUntil = NOW + 300_000))
    }

    @Test fun checkingWithoutMotion() = shoot("home-checking-still") {
        androidx.compose.runtime.CompositionLocalProvider(ua.olex.family.LocalPowerSave provides true) {
            HomeScreen(HomeState(Status.Kind.CHECKING, now = NOW))
        }
    }

    @Test fun connecting() = shoot("home-connecting") { HomeScreen(HomeState(Status.Kind.CONNECTING, now = NOW)) }
    @Config(qualifiers = "w320dp-h640dp-night-xhdpi", fontScale = 2f)
    @Test fun narrowApps() = shoot("apps-narrow") {
        AppsPage(listOf(AppEntry("org.telegram.messenger", "Telegram", null)), emptySet(), {}, onChange = { true })
    }
    @Test fun usage() = shoot("usage") {
        DetailsPage(HomeState(Status.Kind.OFF, monthBytes = 48_300_000_000, now = NOW, days = days), {}, {})
    }
    @Test fun protectedHome() = shoot("home-protected") {
        HomeScreen(HomeState(Status.Kind.PROTECTED, protectedCheck, live, 48_300_000_000, now = NOW))
    }
    @Test fun problem() = shoot("home-problem") {
        HomeScreen(HomeState(Status.Kind.PROBLEM, Health.Check(Health.State.PROBLEM, "Mobile data", dns = true, message = "VPN is on, but we couldn't verify your public IP."), live, 48_300_000_000, now = NOW))
    }
    @Test fun rechecking() = shoot("home-rechecking") {
        HomeScreen(HomeState(Status.Kind.CHECKING, protectedCheck.checking(), live, now = NOW))
    }
    @Test fun noProfileDns() = shoot("details-no-dns") {
        val route = Health.checkLink(protectedCheck, emptySet(), Health.Link(emptySet(), false, true))
        DetailsPage(HomeState(Status.Kind.PROBLEM, route, now = NOW), {}, {})
    }
    @Test fun oldVerification() = shoot("home-stale") {
        HomeScreen(HomeState(Status.Kind.STALE, Health.Check(Health.State.STALE), live, now = NOW))
    }
    @Test fun profileRecovery() = shoot("home-recovery") {
        HomeScreen(HomeState(Status.Kind.SETUP, unreadableProfile = true))
    }
    @Test fun unexpectedExit() = shoot("home-unexpected-exit") {
        HomeScreen(HomeState(Status.Kind.PROBLEM, Health.Check(Health.State.PROBLEM, exitIp = "192.0.2.2",
            message = "The public IP (192.0.2.2) differs from your server address."), live, now = NOW))
    }
    @Test fun error() = shoot("home-error") {
        HomeScreen(HomeState(Status.Kind.OFF, monthBytes = 1_000_000, error = "Android couldn't start the VPN. Another VPN app may be active.", now = NOW))
    }
    @Config(qualifiers = "w448dp-h960dp-notnight-xxhdpi")
    @Test fun protectedLight() = shoot("home-protected-light") {
        HomeScreen(HomeState(Status.Kind.PROTECTED, protectedCheck, live, 48_300_000_000, now = NOW))
    }
    @Config(fontScale = 2.0f)
    @Test fun protectedLargeFont() = shoot("home-protected-font-200") {
        HomeScreen(HomeState(Status.Kind.PROTECTED, protectedCheck, live, 48_300_000_000, now = NOW))
    }

    @Test fun details() = shoot("page-details") {
        DetailsPage(HomeState(Status.Kind.PROTECTED, protectedCheck, live, 48_300_000_000, now = NOW, days = days, port = 443), {}, {})
    }
    @Test fun paused() = shoot("home-paused") { HomeScreen(HomeState(Status.Kind.PAUSED, days = days, monthBytes = 48_300_000_000, now = NOW, pauseUntil = NOW + 900_000)) }
    @Test fun portal() = shoot("home-portal") {
        HomeScreen(HomeState(Status.Kind.PROBLEM, Health.Check(Health.State.PROBLEM, "Wi-Fi", portal = true, message = "This Wi-Fi wants you to sign in first."), live, 48_300_000_000, now = NOW))
    }
    /** Connection scrolled to the month, where the 30-day bars are. */
    @Config(qualifiers = "w448dp-h1800dp-night-xxhdpi")
    @Test fun detailsFull() = shoot("page-details-full") {
        DetailsPage(HomeState(Status.Kind.PROTECTED, protectedCheck, live, 48_300_000_000, now = NOW, days = days, port = 443), {}, {})
    }
    @Test fun settings() = shoot("page-settings") {
        SettingsPage(SettingsState(allowLan = false, system = true to false, server = "141.147.10.20:51820", version = "1.0.0"), {})
    }
    @Test fun apps() = shoot("page-apps") {
        AppsPage(
            listOf(
                AppEntry("com.ftband.mono", "monobank", null),
                AppEntry("ua.gov.diia.app", "Дія", null),
                AppEntry("com.google.android.youtube", "YouTube", null),
                AppEntry("org.telegram.messenger", "Telegram", null),
            ),
            setOf("com.ftband.mono"), {}, onChange = { true },
        )
    }
    @Test fun log() = shoot("page-log") {
        LogPage(listOf("19:02:11  Connected", "19:02:13  Check: protected via 141.147.10.20 (Germany)", "19:40:02  Network changed to Mobile data"), {}, {}, {})
    }

    @Test fun widgets() = renderWidgets()

    @Test @Config(qualifiers = "w448dp-h960dp-notnight-xxhdpi")
    fun widgetsLight() = renderWidgets()

    private fun renderWidgets() {
        val ctx = compose.activity
        val host = FrameLayout(ctx)
        val d = ctx.resources.displayMetrics.density
        fun add(state: HomeState, layout: Int, w: Int, h: Int, x: Int, y: Int) {
            val widget = Widgets.build(ctx, layout, state, null, compact = w < 216).apply(ctx, host)
            widget.jumpDrawablesToCurrentState()
            host.addView(widget, FrameLayout.LayoutParams((w * d).toInt(), (h * d).toInt()).apply {
                leftMargin = (x * d).toInt()
                topMargin = (y * d).toInt()
            })
        }
        val paused = HomeState(Status.Kind.PAUSED, pauseUntil = NOW + 900_000)
        val problem = HomeState(Status.Kind.PROBLEM, Health.Check(Health.State.PROBLEM, dns = false, message = "VPN is on, but websites may not load."))
        add(Widgets.sample, R.layout.widget_wide, 150, 60, 8, 8)
        add(paused, R.layout.widget_wide, 244, 60, 168, 8)
        listOf(HomeState(Status.Kind.OFF), HomeState(Status.Kind.CHECKING), Widgets.sample, paused, problem)
            .forEachIndexed { i, state -> add(state, R.layout.widget_small, 72, 72, 8 + 83 * i, 80) }
        add(Widgets.sample, R.layout.widget_dashboard, 320, 180, 8, 164)
        add(problem, R.layout.widget_dashboard, 400, 206, 8, 356)
        add(HomeState(Status.Kind.CONNECTING), R.layout.widget_wide, 216, 60, 8, 574)
        add(HomeState(Status.Kind.OFF, offByRule = true), R.layout.widget_wide, 168, 60, 236, 574)
        host.measure(View.MeasureSpec.makeMeasureSpec((420 * d).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((642 * d).toInt(), View.MeasureSpec.EXACTLY))
        host.layout(0, 0, host.measuredWidth, host.measuredHeight)
        val night = ctx.resources.configuration.isNightModeActive
        save(if (night) "widgets" else "widgets-light", host, Color.parseColor(if (night) "#1B1B1F" else "#F4F2F7"))
    }
}
