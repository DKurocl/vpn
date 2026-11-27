package com.dku.pixelvpn

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.window.SplashScreenView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import java.time.Duration
import java.time.Instant

/**
 * The opening, as Google's apps do it, played off the launcher icon itself. Android shows the icon
 * in its white circle and plays its gesture (drawable/splash_icon.xml, docs/icon/splash.py: the
 * check is drawn again, the shield breathes, one ring goes out). Then that same circle comes down
 * onto Home's button, shrinking to its size on the emphasized curve while the splash dissolves; the
 * button springs in as the circle lands on it, and the rest of the page fades up. Fresh starts
 * only; nothing is drawn over the app.
 */
object Intro {
    enum class Phase { OFF, WAITING, PLAYING }

    var phase by mutableStateOf(Phase.OFF)
        private set
    /** Where Home's button shape sits, in root coordinates. */
    var target by mutableStateOf<Rect?>(null)
    /** False until the icon's circle lands: then the button springs in. */
    var landed by mutableStateOf(true)
        private set
    /** The page's own opacity while the opening plays. */
    var content by mutableFloatStateOf(1f)
        private set

    fun prepare() {
        phase = Phase.WAITING; content = 0f; landed = false
        Handler(Looper.getMainLooper()).postDelayed({ if (phase == Phase.WAITING) finish() }, 2000)
    }

    fun finish() { landed = true; content = 1f; phase = Phase.OFF }

    // ---- the splash, handed over ----------------------------------------------------------------

    private val emphasized = android.view.animation.PathInterpolator(androidx.core.graphics.PathParser.createPathFromPathData(
        "M 0,0 C 0.05,0 0.133333,0.06 0.166666,0.4 C 0.208333,0.82 0.25,1 1,1"))

    fun install(activity: Activity) {
        activity.splashScreen.setOnExitAnimationListener { splash ->
            // Let the icon finish its gesture; an app that is ready sooner still waits for it.
            val end = splash.iconAnimationStart?.plus(splash.iconAnimationDuration ?: Duration.ZERO)
            val wait = end?.let { (it.toEpochMilli() - Instant.now().toEpochMilli()).coerceIn(0, 800) } ?: 0
            splash.postDelayed({ handOver(splash) }, wait)
        }
    }

    private fun span(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
    private fun decel(x: Float): Float { val u = 1 - x; return 1 - u * u * u * u }

    /**
     * The family's one opening (the same in Earbuds and Music): the icon settles back a little
     * and is gone, plate included, by a third of the way, before the page fades up under it, so
     * no white disc lingers over the app. Nothing flies.
     */
    private fun handOver(splash: SplashScreenView) {
        if (phase == Phase.WAITING) phase = Phase.PLAYING
        landed = true
        val icon = splash.iconView
        val background = (splash.background as? android.graphics.drawable.ColorDrawable)?.color ?: Color.TRANSPARENT
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                val e = emphasized.getInterpolation(t)
                icon?.apply {
                    val k = 1f - 0.08f * e
                    scaleX = k; scaleY = k
                    alpha = 1f - decel(span(t, 0f, 0.35f))
                }
                splash.setBackgroundColor(ColorUtils.setAlphaComponent(background, ((1 - decel(span(t, 0.15f, 1f))) * Color.alpha(background)).toInt()))
                content = decel(span(t, 0.3f, 1f))
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { finish(); splash.remove() }
            })
            start()
        }
    }
}

/** The page around the button waits for the opening and comes in last. */
fun Modifier.introFade() = graphicsLayer {
    val a = Intro.content
    alpha = a
    translationY = (1 - a) * 16.dp.toPx()
}
