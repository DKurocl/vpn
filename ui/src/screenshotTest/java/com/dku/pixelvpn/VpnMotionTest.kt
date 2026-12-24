package com.dku.pixelvpn

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dku.pixelvpn.Status.Kind
import org.junit.Test
import ua.olex.family.FamilyTheme
import ua.olex.family.PageHost
import java.io.File

/** Timed Compose renders of the actual pages. Network and time are fixture data. */
class VpnMotionTest : GalleryFixture() {
    @Test fun connectAndNavigate() {
        var kind by mutableStateOf(Kind.OFF)
        var route by mutableStateOf<String?>(null)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FamilyTheme {
                PageHost(route, { null }, { if (it == null) 0 else 1 }, { route = null }) {
                    val state = HomeState(kind, protectedCheck, live, monthBytes = 48_300_000_000, now = NOW,
                        pauseUntil = NOW + 900_000, days = days)
                    if (it == null) {
                        HomeScreen(state,
                            onUseVpn = { kind = if (it) Kind.CONNECTING else Kind.DISCONNECTING },
                            onDetails = { route = "usage" },
                            onSettings = { route = "settings" })
                    } else if (it == "usage") DetailsPage(state, { route = null }, {})
                    else SettingsPage(SettingsState(), { route = null })
                }
            }
        }
        val dir = File(System.getProperty("screenshotDir")!!, "vpn-motion").apply { mkdirs() }
        val root = compose.activity.findViewById<View>(android.R.id.content)
        var index = 0
        fun lastFrame() = BitmapFactory.decodeFile(File(dir, "%04d.png".format(index - 1)).path)
        fun record(count: Int) {
            repeat(count) {
                compose.mainClock.advanceTimeBy(32)
                compose.waitForIdle()
                val frame = Bitmap.createBitmap(root.width / 2, root.height / 2, Bitmap.Config.ARGB_8888)
                compose.runOnUiThread {
                    val canvas = Canvas(frame)
                    canvas.scale(.5f, .5f)
                    root.draw(canvas)
                }
                File(dir, "%04d.png".format(index++)).outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
                frame.recycle()
            }
        }
        compose.mainClock.advanceTimeBy(800)
        record(12)
        val control = compose.onNodeWithText("Connect")
        val resting = lastFrame()
        control.performTouchInput { down(center) }
        record(4)
        val pressed = lastFrame()
        check(!pressed.sameAs(resting)) { "The button did not respond before release" }
        pressed.recycle()
        resting.recycle()
        control.performTouchInput { up() }
        record(16)
        compose.onNodeWithText("Cancel").assertExists()
        compose.runOnIdle { kind = Kind.CHECKING }
        record(22)
        compose.runOnIdle { kind = Kind.PROTECTED }
        record(40)
        compose.onNodeWithText("Protected").assertExists()
        val settings = compose.onNodeWithContentDescription("Settings")
        settings.performTouchInput { down(center) }
        record(5)
        settings.performTouchInput { up() }
        record(30)
        compose.onNodeWithText("Settings").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        record(30)
        compose.onNodeWithText("Protected").assertExists()
        compose.runOnIdle { kind = Kind.PAUSING }
        record(5)
        compose.onNodeWithText("Pausing…").assertExists()
        compose.runOnIdle { kind = Kind.PAUSED }
        record(27)
        compose.onNodeWithText("Resume").assertExists()
        compose.onNodeWithText("Data usage").performClick()
        record(26)
        val chart = compose.onNodeWithContentDescription("Daily traffic")
        val bounds = chart.fetchSemanticsNode().boundsInRoot
        chart.performTouchInput { down(centerRight) }
        for (i in 1..45) {
            chart.performTouchInput { moveTo(Offset(right * (1f - i / 45f), centerY)) }
            record(1)
            check(chart.fetchSemanticsNode().boundsInRoot == bounds)
        }
        chart.performTouchInput { up() }
        record(14)
        check(chart.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current == 0f)
        compose.onNodeWithContentDescription("Back").performClick()
        record(24)
        compose.onNodeWithText("Resume").performClick()
        record(12)
        compose.onNodeWithText("Cancel").assertExists()
        compose.runOnIdle { kind = Kind.CHECKING }
        record(15)
        compose.runOnIdle { kind = Kind.PROTECTED }
        record(28)
        compose.onNodeWithText("Pause").assertExists()
    }
}
