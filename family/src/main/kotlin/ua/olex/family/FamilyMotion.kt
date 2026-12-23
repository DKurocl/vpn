package ua.olex.family

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.dp

/** Clock section 8 and Settings section 6 of references/google-motion.md. Times are milliseconds. */
internal object FamilyMotion {
    // motion: MM-16 fit motion-sources.md#46
    const val menuOpen = 204
    // motion: MM-16 choice none
    const val menuClose = 100
    // Calculator's visible envelope sampled at 25 ms intervals, normalized to the resting panel.
    // motion: MM-16 fit motion-sources.md#46
    private val menuWidths = floatArrayOf(.575f, .700f, .785f, .856f, .911f, .948f, .978f, .993f, 1f)
    // motion: MM-16 fit motion-sources.md#46
    private val menuHeights = floatArrayOf(.109f, .302f, .548f, .747f, .868f, .933f, .970f, .990f, 1f)
    fun menuExtent(phase: Float, vertical: Boolean): Float {
        // motion: MM-16 fit motion-sources.md#46
        val samples = if (vertical) menuHeights else menuWidths
        // motion: MM-16 fit motion-sources.md#46
        val at = phase.coerceIn(0f, 1f) * samples.lastIndex
        // motion: MM-16 fit motion-sources.md#46
        val i = at.toInt().coerceAtMost(samples.lastIndex - 1)
        return samples[i] + (samples[i + 1] - samples[i]) * (at - i)
    }

    // motion: MM-15 choice none
    const val minShow = 200L
    // motion: MM-15 choice none
    const val showAfter = 150L
    // motion: MM-04 platform motion-sources.md#7
    val activityOffset = 96.dp
    // motion: MM-04 platform motion-sources.md#7
    const val activityTravel = 450
    // motion: MM-04 platform motion-sources.md#7
    const val activityFade = 83
    // motion: MM-04 platform motion-sources.md#7
    const val activityOpenFadeDelay = 50
    // motion: MM-05 platform motion-sources.md#9
    const val activityCloseFadeDelay = 35
    // motion: MM-06 platform motion-sources.md#14
    val backGestureCurve by lazy { android.view.animation.PathInterpolator(.1f, .1f, 0f, 1f) }
    // motion: MM-04 platform motion-sources.md#7
    val positionCurve by lazy { android.view.animation.PathInterpolator(android.graphics.Path().apply {
        moveTo(0f, 0f)
        cubicTo(.05f, 0f, .133333f, .06f, .166666f, .4f)
        cubicTo(.208333f, .82f, .25f, 1f, 1f, 1f)
    }) }
    // motion: MM-04 platform motion-sources.md#7
    val activityEasing = androidx.compose.animation.core.Easing { fraction -> positionCurve.getInterpolation(fraction) }
    // motion: MM-06 platform motion-sources.md#12
    const val commitStiffness = 200.0
    // motion: MM-06 platform motion-sources.md#12
    const val commitDamping = .75
    // motion: MM-06 platform motion-sources.md#32
    const val commitDurationMs = 450
    // motion: MM-04 eye google-motion.md#6
    val pageOffset = 48.dp
    // motion: MM-04 eye google-motion.md#6
    const val pageTravel = 160
    // motion: MM-04 eye google-motion.md#6
    const val pageFadeIn = 100
    // motion: MM-04 eye google-motion.md#6
    const val pageFadeOut = 80
    // motion: MM-05 eye google-motion.md#6
    const val backFadeIn = 120
    // motion: MM-06 eye google-motion.md#6
    const val backCommit = 130
    private class Curve(x1: Float, y1: Float, x2: Float, y2: Float) {
        // motion: MM-04 platform https://android.googlesource.com/platform/frameworks/support/+/bacd394bc5be186756fbef533089f6bed368a526/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/MotionTokens.kt
        val compose = CubicBezierEasing(x1, y1, x2, y2)
        // motion: MM-04 platform https://android.googlesource.com/platform/frameworks/support/+/bacd394bc5be186756fbef533089f6bed368a526/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/MotionTokens.kt
        val platform by lazy { android.view.animation.PathInterpolator(x1, y1, x2, y2) }
    }
    // motion: MM-04 platform https://android.googlesource.com/platform/frameworks/support/+/bacd394bc5be186756fbef533089f6bed368a526/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/MotionTokens.kt
    private val enter = Curve(0.05f, 0.7f, 0.1f, 1f)
    // motion: MM-04 platform https://android.googlesource.com/platform/frameworks/support/+/bacd394bc5be186756fbef533089f6bed368a526/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/MotionTokens.kt
    private val exit = Curve(0.3f, 0f, 0.8f, 0.15f)
    // motion: MM-04 platform https://android.googlesource.com/platform/frameworks/support/+/bacd394bc5be186756fbef533089f6bed368a526/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/MotionTokens.kt
    val decelerate = enter.compose
    // motion: MM-04 platform https://android.googlesource.com/platform/frameworks/support/+/bacd394bc5be186756fbef533089f6bed368a526/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/MotionTokens.kt
    val platformDecelerate get() = enter.platform
    // motion: MM-04 platform https://android.googlesource.com/platform/frameworks/support/+/bacd394bc5be186756fbef533089f6bed368a526/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/MotionTokens.kt
    val platformAccelerate get() = exit.platform
    // motion: MM-02 fit google-motion.md#8
    const val pillEnterDelay = 12L
    // motion: MM-02 fit google-motion.md#8
    const val pillExitDelay = 6L
    // motion: MM-02 measured google-motion.md#8
    const val pillFade = 40
    // motion: MM-02 fit google-motion.md#8
    val pillSpring = spring<Float>(dampingRatio = 1.2f, stiffness = 2300f)
    // motion: MM-04 platform https://android.googlesource.com/platform/frameworks/support/+/bacd394bc5be186756fbef533089f6bed368a526/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/MotionTokens.kt
    val accelerate = exit.compose
    // motion: MM-06 fit motion-sources.md#45
    val backCancel = spring<Float>(dampingRatio = 1f, stiffness = 1000f)

    // Existing kit fits. The audit distinguishes these values from frame measurements.
    // motion: MM-11 platform motion-sources.md#1
    val cardDown = spring<Float>(dampingRatio = 0.9f, stiffness = 1400f)
    // motion: MM-11 choice none
    val cardUp = spring<Float>(dampingRatio = 0.66f, stiffness = 380f)
    // motion: MM-03 choice none
    const val symbolPress = 90
    // motion: MM-03 choice none
    val symbolRelease = spring<Float>(dampingRatio = 0.5f, stiffness = 700f)
    // motion: MM-03 choice none
    const val symbolFill = 320
    // motion: MM-03 choice none
    const val symbolUnfill = 200
    // motion: MM-11 choice none
    val choiceOut = androidx.compose.animation.core.tween<Float>(90, easing = androidx.compose.animation.core.FastOutLinearInEasing)
    // motion: MM-11 choice none
    val choiceIn = androidx.compose.animation.core.tween<Float>(210, delayMillis = 90, easing = androidx.compose.animation.core.LinearOutSlowInEasing)
    // motion: MM-16 platform motion-sources.md#32
    const val splashIcon = 133L
    // motion: MM-16 fit motion-sources.md#44
    const val splashFadeDelay = 0L
    // motion: MM-16 fit motion-sources.md#44
    const val splashFade = 133L
    // motion: MM-16 platform motion-sources.md#32
    const val revealDelay = 83L
    // motion: MM-16 platform motion-sources.md#32
    const val reveal = 266L
    // motion: MM-16 choice none
    const val launchArtwork = 560
    // motion: MM-03 choice none
    const val morphEnter = 380
    // motion: MM-03 choice none
    const val morphLeave = 300
    // motion: MM-03 choice none
    const val gestureNotifications = 500
    // motion: MM-03 choice none
    const val gestureRadar = 650
    // motion: MM-03 choice none
    const val gestureEmojiObjects = 520
    // motion: MM-03 choice none
    const val gestureSchool = 600
    // motion: MM-03 choice none
    const val gestureBarChart = 620
    // motion: MM-03 choice none
    const val gestureSettings = 420
    // motion: MM-03 choice none
    const val gestureExplore = 450
    // motion: MM-03 choice none
    const val gestureSync = 450
    // motion: MM-03 choice none
    const val gestureDownload = 420
    // motion: MM-03 platform motion-sources.md#1
    val standard = CubicBezierEasing(.2f, 0f, 0f, 1f)
    // motion: MM-03 choice none
    const val instant = 0
    // motion: MM-03 choice none
    const val symbolNote = 600
    // motion: MM-03 choice none
    const val symbolSleep = 760
    // motion: MM-03 choice none
    const val symbolFocus = 760
    // motion: MM-03 choice none
    const val symbolRain = 820
    // motion: MM-03 choice none
    const val symbolFavourite = 720
    // motion: MM-03 choice none
    const val symbolCommute = 680
    // motion: MM-03 choice none
    const val symbolWorkout = 720
    // motion: MM-03 choice none
    const val symbolParty = 760
    // motion: MM-03 choice none
    const val symbolRelax = 820
    // motion: MM-03 choice none
    const val symbolHappy = 700
    // motion: MM-03 choice none
    const val symbolEnergy = 560
    // motion: MM-03 choice none
    const val symbolSmart = 760
    // motion: MM-03 choice none
    const val symbolSearch = 620
    // motion: MM-03 choice none
    const val symbolQueue = 640
    // motion: MM-03 choice none
    const val symbolHome = 560
    // motion: MM-15 choice none
    const val busyAnnounce = 700
    // motion: MM-15 choice none
    const val busyPoll = 100
    // motion: MM-15 choice none
    const val busyTimeout = 8000
    // motion: MM-16 choice none
    const val splashWaitMax = 900L
    // motion: MM-03 fit motion-sources.md#43
    const val globeDuration = 424
    // motion: MM-03 fit motion-sources.md#43
    const val timerDuration = 404
    // motion: MM-03 fit motion-sources.md#43
    const val stopwatchDuration = 542
    // motion: MM-03 fit motion-sources.md#43
    val stopwatchSweep by lazy { android.view.animation.PathInterpolator(android.graphics.Path().apply {
        moveTo(0f, 0f)
        cubicTo(.082f, .097f, .201f, .012f, .298f, .404f)
        cubicTo(.436f, .873f, .680f, .953f, 1f, 1f)
    }) }
    // motion: MM-03 fit motion-sources.md#43
    fun clockProgress(t: Float): Float {
        // motion: MM-03 fit motion-sources.md#43
        val u = t.coerceIn(0f, 1f) * 6f
        return ((1f - (1f + u) * kotlin.math.exp(-u)) / (1f - 7f * kotlin.math.exp(-6f))).coerceIn(0f, 1f)
    }
    // motion: MM-16 fit motion-sources.md#44
    val launchPosition = CubicBezierEasing(.185f, 0f, .179f, .978f)
    // motion: MM-16 fit motion-sources.md#44
    val launchAlpha = CubicBezierEasing(.057f, .019f, .841f, 1f)
}
