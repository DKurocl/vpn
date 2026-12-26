package com.dku.pixelvpn

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.family.FamilyTheme
import ua.olex.family.LocalPowerSave
import ua.olex.family.RevealState
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

class OpeningTest : GalleryFixture() {
    @Test fun slowProfileReadStillShowsTheEntrance() {
        val ready = mutableStateOf(false)
        val reveal = RevealState(1f)
        lateinit var progress: State<Float>
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FamilyTheme {
                VpnWindow(reveal, ready = ready.value) { opening ->
                    progress = opening
                    HomeScreen(HomeState(Status.Kind.OFF), opening = opening)
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { ready.value = true }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(160)
        compose.runOnIdle {
            assertTrue("Motion finished before the button appeared: " + progress.value, progress.value in 0.05f..0.5f)
        }
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle { assertEquals(1f, progress.value) }
    }

    @Test fun launchAndReturn() {
        val reveal = RevealState(1f)
        lateinit var progress: State<Float>
        var taps = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FamilyTheme {
                VpnWindow(reveal) { opening ->
                    progress = opening
                    HomeScreen(HomeState(Status.Kind.OFF, days = days, now = NOW, monthBytes = 48_300_000_000),
                        opening = opening, onUseVpn = { taps++ })
                }
            }
        }
        fun advance(ms: Long) {
            compose.mainClock.advanceTimeBy(ms)
            compose.waitForIdle()
        }
        val dir = File(System.getProperty("screenshotDir")!!, "vpn-opening").apply { mkdirs() }
        val root = compose.activity.findViewById<View>(android.R.id.content)
        fun record(name: String, expected: Bitmap? = null): Bitmap {
            val bitmap = Bitmap.createBitmap(root.width / 2, root.height / 2, Bitmap.Config.ARGB_8888)
            var previous = 0f
            repeat(52) { i ->
                advance(16)
                val value = progress.value
                assertTrue("Opening moved backwards at $i", value >= previous)
                if (expected != null) assertEquals("Entrance replayed on return at frame $i", 1f, value)
                if (expected == null && i == 12) {
                    assertTrue("No visible entrance: $value", value in 0.1f..0.7f)
                    compose.onNodeWithTag("vpn-control").assertHasClickAction().performClick()
                    compose.runOnIdle { assertEquals(1, taps) }
                }
                previous = value
                compose.runOnUiThread {
                    bitmap.eraseColor(Color.TRANSPARENT)
                    val canvas = Canvas(bitmap)
                    canvas.scale(.5f, .5f)
                    root.draw(canvas)
                }
                if (expected != null) assertTrue("Return changed the screen at frame $i", bitmap.sameAs(expected))
                File(dir, "%s-%03d.png".format(name, i)).outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
            assertEquals(1f, progress.value)
            return bitmap
        }
        // Android can hand over a splash after the first composition.
        advance(64)
        compose.runOnIdle { reveal.value = 0f }
        advance(700)
        assertEquals(0f, progress.value)
        compose.runOnIdle { reveal.value = 1f }
        val settled = record("cold")

        val scenario = compose.activityRule.scenario
        scenario.moveToState(Lifecycle.State.STARTED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        advance(120)
        assertEquals("A dialog must not restart the entrance", 1f, progress.value)

        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        record("return", expected = settled).recycle()
        settled.recycle()

        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        advance(16)
        assertEquals(1f, progress.value)
        compose.onNodeWithTag("vpn-control").assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals(2, taps) }
    }

    @Test fun leavingDuringLaunchSettlesBeforeReturn() {
        val reveal = RevealState(1f)
        lateinit var progress: State<Float>
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FamilyTheme {
                VpnWindow(reveal) { progress = it }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(128)
        compose.runOnIdle { assertTrue(progress.value in 0.05f..0.5f) }
        val scenario = compose.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertEquals(1f, progress.value) }
    }

    @Test fun leavingBeforeProfileLoadsSkipsEntranceOnReturn() {
        val reveal = RevealState(1f)
        val ready = mutableStateOf(false)
        lateinit var progress: State<Float>
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FamilyTheme {
                VpnWindow(reveal, ready = ready.value) { progress = it }
            }
        }
        compose.waitForIdle()
        val scenario = compose.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.runOnIdle { ready.value = true }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertEquals(1f, progress.value) }
    }

    @Test fun restoredWindowStartsSettled() {
        lateinit var progress: State<Float>
        compose.mainClock.autoAdvance = false
        compose.setContent { FamilyTheme { VpnWindow(reveal = null) { progress = it } } }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1f, progress.value) }
    }

    @Test fun disconnectedDotsStayClearOfTheRing() {
        compose.setContent { FamilyTheme { HomeScreen(HomeState(Status.Kind.OFF)) } }
        val button = compose.onNodeWithTag("vpn-control").fetchSemanticsNode().boundsInRoot
        val root = compose.activity.findViewById<View>(android.R.id.content)
        val frame = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(Canvas(frame)) }
        val dp = root.resources.displayMetrics.density
        val radius = button.width / 2 - 7 * dp
        val center = button.center
        // The full-screen golden tolerates tiny differences. Check the rim at native resolution.
        val track = Color.blue(frame.getPixel(center.x.toInt(), (center.y - radius).toInt()))
        for (y in button.top.toInt() until button.bottom.toInt()) {
            for (x in button.left.toInt() until button.right.toInt()) {
                val distance = hypot(x + .5f - center.x, y + .5f - center.y)
                if (abs(distance - radius) < 3 * dp) {
                    val blue = Color.blue(frame.getPixel(x, y))
                    check(blue <= track + 1) { "Dot overlaps ring at ($x, $y)" }
                }
            }
        }
        frame.recycle()
    }

    @Test fun powerSaveStartsSettled() {
        val reveal = RevealState(1f)
        lateinit var progress: State<Float>
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FamilyTheme {
                CompositionLocalProvider(LocalPowerSave provides true) {
                    VpnWindow(reveal) { opening ->
                        progress = opening
                        HomeScreen(HomeState(Status.Kind.SETUP), opening = opening)
                    }
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertEquals(1f, progress.value) }
    }
}
