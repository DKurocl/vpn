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

    private fun handOver(splash: SplashScreenView) {
        if (phase == Phase.WAITING) phase = Phase.PLAYING
        val icon = splash.iconView
        val button = target
        val background = (splash.background as? android.graphics.drawable.ColorDrawable)?.color ?: Color.TRANSPARENT
        val loc = IntArray(2).also { icon?.getLocationInWindow(it) }
        val w = icon?.width?.toFloat() ?: 0f
        val h = icon?.height?.toFloat() ?: 0f
        // The icon's circle is two thirds of its view (an icon with a background).
        val scale = if (button != null && w > 0) button.width / (w * 2f / 3f) else 1f
        val dx = button?.let { it.center.x - (loc[0] + w / 2) } ?: 0f
        val dy = button?.let { it.center.y - (loc[1] + h / 2) } ?: 0f
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (button != null) 520 else 280
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                val e = emphasized.getInterpolation(t)
                splash.setBackgroundColor(ColorUtils.setAlphaComponent(background, ((1 - decel(span(t, 0f, 0.5f))) * Color.alpha(background)).toInt()))
                icon?.apply {
                    if (button != null) {
                        translationX = dx * e; translationY = dy * e
                        val k = 1 + (scale - 1) * e
                        scaleX = k; scaleY = k
                        // The button takes over as the circle lands on it.
                        alpha = 1 - span(t, 0.7f, 1f)
                    } else alpha = 1 - t
                }
                content = decel(span(t, 0.25f, 1f))
                if (t > 0.68f) landed = true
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
