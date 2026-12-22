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
        Health.State.PROTECTED, "Wi-Fi", "141.147.10.20", "Frankfurt, Germany", "Frankfurt", true, "Blocked", 31, at = NOW,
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
    @Test fun off() = shoot("home-off") { HomeScreen(HomeState(Status.Kind.OFF, monthBytes = 48_300_000_000, now = NOW)) }
    @Test fun disconnecting() = shoot("home-disconnecting") { HomeScreen(HomeState(Status.Kind.DISCONNECTING, now = NOW)) }

    @Config(qualifiers = "w320dp-h640dp-night-xhdpi", fontScale = 2f)
    @Test fun narrow() = shoot("home-narrow") {
        HomeScreen(HomeState(Status.Kind.PROTECTED, protectedCheck, live, now = NOW))
    }

    @Test fun connecting() = shoot("home-connecting") { HomeScreen(HomeState(Status.Kind.CONNECTING, now = NOW)) }
    @Test fun protectedHome() = shoot("home-protected") {
        HomeScreen(HomeState(Status.Kind.PROTECTED, protectedCheck, live, 48_300_000_000, now = NOW))
    }
    @Test fun problem() = shoot("home-problem") {
        HomeScreen(HomeState(Status.Kind.PROBLEM, Health.Check(Health.State.PROBLEM, "Mobile data", message = "The IP check didn't answer."), live, 48_300_000_000, now = NOW))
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
    @Test fun paused() = shoot("home-paused") { HomeScreen(HomeState(Status.Kind.PAUSED, monthBytes = 48_300_000_000, now = NOW, pauseUntil = NOW + 900_000)) }
    @Test fun portal() = shoot("home-portal") {
        HomeScreen(HomeState(Status.Kind.PROBLEM, Health.Check(Health.State.PROBLEM, "Wi-Fi", portal = true, message = "This Wi-Fi wants you to sign in first."), live, 48_300_000_000, now = NOW))
    }
    /** Connection scrolled to the month, where the 30-day bars are. */
    @Config(qualifiers = "w448dp-h1800dp-night-xxhdpi")
    @Test fun detailsFull() = shoot("page-details-full") {
        DetailsPage(HomeState(Status.Kind.PROTECTED, protectedCheck, live, 48_300_000_000, now = NOW, days = days, port = 443), {}, {})
    }
    @Test fun settings() = shoot("page-settings") {
        SettingsPage(SettingsState(allowLan = false, bypassCount = 2, system = true to false, server = "141.147.10.20:51820", version = "1.0.0"), {})
    }
    @Test fun apps() = shoot("page-apps") {
        AppsPage(
            listOf(
                AppEntry("com.ftband.mono", "monobank", null, true),
                AppEntry("ua.gov.diia.app", "Дія", null, true),
                AppEntry("com.google.android.youtube", "YouTube", null, false),
                AppEntry("org.telegram.messenger", "Telegram", null, false),
            ),
            setOf("com.ftband.mono"), {}, { _, _ -> },
        )
    }
    @Test fun log() = shoot("page-log") {
        LogPage(listOf("19:02:11  Connected", "19:02:13  Check: protected via 141.147.10.20 (Frankfurt, Germany)", "19:40:02  Network changed to Mobile data"), {}, {}, {})
    }

    /** The widget at its three sizes, as the launcher would inflate it (no profile yet: setup state). */
    @Test fun widgets() {
        val ctx = compose.activity
        val host = FrameLayout(ctx)
        val d = ctx.resources.displayMetrics.density
        val views = Widgets.views(ctx)
        fun sized(w: Int, h: Int) = views.apply(ctx, host).also {
            // RemoteViews built from a size map applies the closest layout to the host's size.
            it.layoutParams = FrameLayout.LayoutParams((w * d).toInt(), (h * d).toInt())
        }
        val wide = android.widget.RemoteViews(ctx.packageName, R.layout.widget_wide).apply(ctx, host)
        val small = android.widget.RemoteViews(ctx.packageName, R.layout.widget_small).apply(ctx, host)
        val dash = android.widget.RemoteViews(ctx.packageName, R.layout.widget_dashboard).apply(ctx, host)
        host.addView(wide, FrameLayout.LayoutParams((260 * d).toInt(), (72 * d).toInt()))
        host.addView(small, FrameLayout.LayoutParams((72 * d).toInt(), (72 * d).toInt()).apply { topMargin = (90 * d).toInt() })
        host.addView(dash, FrameLayout.LayoutParams((400 * d).toInt(), (260 * d).toInt()).apply { topMargin = (180 * d).toInt() })
        check(sized(80, 80) != null)
        host.measure(View.MeasureSpec.makeMeasureSpec((420 * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((460 * d).toInt(), View.MeasureSpec.EXACTLY))
        host.layout(0, 0, host.measuredWidth, host.measuredHeight)
        save("widgets", host, Color.parseColor("#1B1B1F"))
    }
}
