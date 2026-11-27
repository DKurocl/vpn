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
 * The opening, the same in every app of the family (docs/FAMILY-STYLE.md): Android shows the
 * launcher icon in its white circle and plays its gesture (drawable/splash_icon.xml: the check is
 * drawn again, the shield breathes, one ring goes out); then the icon settles and the whole splash
 * fades on the RenderThread while the page fades up in place. Fresh starts only.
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


    fun install(activity: Activity) {
        activity.splashScreen.setOnExitAnimationListener { splash ->
            // Let the icon finish its gesture; an app that is ready sooner still waits for it.
            val end = splash.iconAnimationStart?.plus(splash.iconAnimationDuration ?: Duration.ZERO)
            val wait = end?.let { (it.toEpochMilli() - Instant.now().toEpochMilli()).coerceIn(0, 800) } ?: 0
            splash.postDelayed({ handOver(splash) }, wait)
        }
    }


    /**
     * The family's one opening (the same in Earbuds and Music): the icon settles back a little
     * and is gone, plate included, by a third of the way, before the page fades up under it, so
     * no white disc lingers over the app. Nothing flies.
     */
    private fun handOver(splash: SplashScreenView) {
        if (phase == Phase.WAITING) phase = Phase.PLAYING
        landed = true
        // The splash's own fades run as ViewPropertyAnimators: on hardware views Android plays
        // them on the RenderThread, so they stay at the screen's full rate while the main thread
        // is still building the first frames of the app (a ValueAnimator there dropped frames).
        val decelerate = android.view.animation.PathInterpolator(0f, 0f, 0f, 1f)
        splash.iconView?.animate()?.scaleX(0.92f)?.scaleY(0.92f)?.alpha(0f)
            ?.setDuration(130)?.setInterpolator(decelerate)?.start()
        splash.animate().alpha(0f).setDuration(160).setInterpolator(decelerate)
            .withEndAction { splash.remove() }.start()
        // The page fades up under it, from a third of the way.
        ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 110
            duration = 270
            interpolator = decelerate
            addUpdateListener { content = it.animatedValue as Float }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(animation: Animator) { finish() } })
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
