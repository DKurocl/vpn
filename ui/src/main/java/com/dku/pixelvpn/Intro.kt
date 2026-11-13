package com.dku.pixelvpn

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.window.SplashScreenView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The opening, once per cold start (1.35 s, a tap skips it). The splash shows the launcher's
 * shield; as it dissolves, the same shield, in the same place, comes alive as an illustration:
 * the light comes on (volume, a glassy bevel, rim light), it springs up off its shadow, its check
 * is taken back and drawn again with a glow, as if verifying, a sheen runs across it and a halo
 * goes out. Then it flies into Home's big button, which springs in under it as it lands, and the
 * rest of the page comes in. Drawn in code from the icon's own geometry and colours.
 */
object Intro {
    enum class Phase { OFF, WAITING, PLAYING }

    var phase by mutableStateOf(Phase.OFF)
        private set
    /** Where Home's button shape sits, in root coordinates. */
    var target by mutableStateOf<Rect?>(null)
    /** 0 until the shield lands, then 1: the button springs in. */
    var landed by mutableStateOf(true)
        private set
    /** The page's own opacity while the intro plays. */
    var content by mutableFloatStateOf(1f)
        private set
    internal var from: Rect? = null

    fun prepare() {
        phase = Phase.WAITING; content = 0f; landed = false
        Handler(Looper.getMainLooper()).postDelayed({ if (phase == Phase.WAITING) finish() }, 2000)
    }

    fun start(shieldOnSplash: Rect?) {
        if (phase != Phase.WAITING) return
        from = shieldOnSplash
        phase = Phase.PLAYING
    }

    fun finish() { landed = true; content = 1f; phase = Phase.OFF }

    internal fun land() { landed = true }
    internal fun reveal(alpha: Float) { content = alpha }

    // ---- the splash, handed over --------------------------------------------------------------

    // Where the shield sits in the icon's 108-unit square (ic_launcher_foreground): 32..76 x 29..82.
    private const val X0 = 32f / 108; private const val X1 = 76f / 108
    private const val Y0 = 29f / 108; private const val Y1 = 82f / 108

    fun install(activity: Activity) {
        activity.splashScreen.setOnExitAnimationListener { splash -> lift(splash) }
    }

    private fun lift(splash: SplashScreenView) {
        val icon = splash.iconView
        val rect = icon?.let {
            val loc = IntArray(2).also { a -> it.getLocationInWindow(a) }
            val w = it.width.toFloat(); val h = it.height.toFloat()
            Rect(loc[0] + w * X0, loc[1] + h * Y0, loc[0] + w * X1, loc[1] + h * Y1)
        }
        start(rect)
        val background = (splash.background as? android.graphics.drawable.ColorDrawable)?.color ?: android.graphics.Color.TRANSPARENT
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                splash.setBackgroundColor(ColorUtils.setAlphaComponent(background, ((1 - t) * android.graphics.Color.alpha(background)).toInt()))
                icon?.alpha = 1 - t
            }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(animation: Animator) = splash.remove() })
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

// ---- motion ------------------------------------------------------------------------------------

private const val TOTAL = 1350f

private fun span(t: Float, start: Float, end: Float) = ((t - start) / (end - start)).coerceIn(0f, 1f)
private fun decel(x: Float): Float { val u = 1 - x; return 1 - u * u * u * u }
private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun lerp(a: Offset, b: Offset, t: Float) = Offset(lerp(a.x, b.x, t), lerp(a.y, b.y, t))

private fun spring(x: Float, bounce: Float = 0.35f): Float {
    if (x >= 1f) return 1f
    if (x <= 0f) return 0f
    val zeta = (1f - bounce).coerceIn(0.2f, 0.95f)
    val w = 6f / zeta
    val wd = w * sqrt(1 - zeta * zeta)
    return 1 - exp(-zeta * w * x) * (cos(wd * x) + zeta * w / wd * sin(wd * x))
}

@Composable
fun IntroOverlay() {
    if (Intro.phase != Intro.Phase.PLAYING) return
    val glowColor = MaterialTheme.colorScheme.primary
    val clock = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (Intro.target == null) { Intro.finish(); return@LaunchedEffect }
        clock.animateTo(TOTAL, tween(TOTAL.toInt(), easing = LinearEasing)) {
            if (value >= 1130f) Intro.land()
            Intro.reveal(decel(span(value, 1050f, TOTAL)))
        }
        Intro.finish()
    }
    Canvas(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) { Intro.finish() }) {
        val t = clock.value
        val dp = density
        val start = Intro.from ?: Rect(Offset(size.width / 2, size.height * 0.45f), 0f).let {
            Rect(it.center.x - 80 * dp, it.center.y - 96 * dp, it.center.x + 80 * dp, it.center.y + 96 * dp)
        }
        val ring = Intro.target ?: return@Canvas
        val w0 = start.width

        val life = decel(span(t, 0f, 260f))
        val breath = sin(span(t, 0f, 260f) * PI.toFloat()) * 0.03f
        val rise = spring(span(t, 120f, 620f), 0.3f)
        // The check is taken back, then drawn again with a glow: verified.
        val trim = if (t < 300f) 1 - decel(span(t, 200f, 300f)) else decel(span(t, 320f, 640f))
        val checkGlow = decel(span(t, 400f, 640f)) * (1 - span(t, 760f, 1000f))
        val sheen = span(t, 420f, 860f)
        val halo = span(t, 620f, 1000f)
        val fly = span(t, 900f, 1200f)

        val stage = Offset(start.center.x, start.center.y - rise * 22 * dp)
        val e = EmphasizedEasing.transform(fly)
        val landW = ring.width * 0.5f
        val center = lerp(stage, ring.center, e) - Offset(0f, sin(e * PI.toFloat()) * w0 * 0.2f)
        val width = lerp(w0 * (1 + breath + 0.06f * rise), landW, e)
        val alpha = 1 - span(fly, 0.65f, 1f)

        // Glow of the theme colour behind, breathing out.
        val g = span(t, 0f, 900f)
        val glowR = w0 * lerp(0.6f, 1.6f, decel(g))
        drawCircle(Brush.radialGradient(listOf(glowColor.copy(alpha = 0.32f * (1 - g)), Color.Transparent), stage, glowR), glowR, stage)
        // Contact shadow.
        val floor = Offset(start.center.x, start.bottom + 8 * dp)
        val sh = (1 - fly) * life
        drawOval(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.36f * sh * (1 - 0.45f * rise)), Color.Transparent), floor, w0 * 0.5f),
            topLeft = floor - Offset(w0 * (0.42f + 0.08f * rise), w0 * 0.06f), size = Size(w0 * (0.84f + 0.16f * rise), w0 * 0.12f))
        // Halo: one ring out from the shield.
        if (halo in 0.001f..0.999f) {
            val r = w0 * (0.55f + 0.9f * decel(halo))
            drawCircle(Color(0xFF0AAEB5).copy(alpha = 0.6f * (1 - halo)), r, stage, style = Stroke(2.5f * dp))
        }
        drawShield(center, width, life, trim, checkGlow, sheen, alpha)
    }
}

// ---- the shield ----------------------------------------------------------------------------------

private val BLUE = Color(0xFF3364EE)
private val MID = Color(0xFF416EE9)
private val TEAL = Color(0xFF0AAEB5)

/** The icon's shield (44 x 53 units), lit: volume, a glassy bevel, rim light, its check, a sheen. */
private fun DrawScope.drawShield(c: Offset, w: Float, life: Float, trim: Float, checkGlow: Float, sheen: Float, alpha: Float) {
    if (alpha <= 0f) return
    val u = w / 44f
    fun p(x: Float, y: Float) = Offset(c.x + (x - 54f) * u, c.y + (y - 55.5f) * u)
    val shield = Path().apply {
        moveTo(p(54f, 29f).x, p(54f, 29f).y); lineTo(p(76f, 37f).x, p(76f, 37f).y); lineTo(p(76f, 53f).x, p(76f, 53f).y)
        cubicTo(p(76f, 67f).x, p(76f, 67f).y, p(67f, 77f).x, p(67f, 77f).y, p(54f, 82f).x, p(54f, 82f).y)
        cubicTo(p(41f, 77f).x, p(41f, 77f).y, p(32f, 67f).x, p(32f, 67f).y, p(32f, 53f).x, p(32f, 53f).y)
        lineTo(p(32f, 37f).x, p(32f, 37f).y); close()
    }
    drawPath(shield, Brush.linearGradient(listOf(BLUE, MID, TEAL), p(33f, 31f), p(75f, 79f)), alpha = alpha)
    clipPath(shield) {
        // Volume: light from the top left, deepening to the tip.
        drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.32f * life), Color.Transparent), p(42f, 36f), 30 * u), p(28f, 25f), Size(52 * u, 60 * u), alpha = alpha)
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF0A1E5C).copy(alpha = 0.32f * life)), p(0f, 58f).y, p(0f, 82f).y), p(28f, 25f), Size(52 * u, 60 * u), alpha = alpha)
        // Glassy bevel: a bright inner edge, strongest along the top.
        drawPath(shield, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f * life), Color.White.copy(alpha = 0.08f * life)), p(0f, 29f).y, p(0f, 82f).y),
            style = Stroke(3.2f * u, join = StrokeJoin.Round), alpha = alpha)
        // A sheen running across.
        if (sheen in 0.001f..0.999f) {
            val x = lerp(p(20f, 0f).x, p(88f, 0f).x, decel(sheen))
            drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.45f), Color.Transparent),
                Offset(x - 9 * u, p(0f, 29f).y), Offset(x + 9 * u, p(0f, 50f).y)), p(28f, 25f), Size(52 * u, 60 * u), alpha = alpha)
        }
    }
    // The check, trimmed while it is drawn again, glowing as it completes.
    val check = Path().apply { moveTo(p(44f, 54f).x, p(44f, 54f).y); lineTo(p(51f, 61f).x, p(51f, 61f).y); lineTo(p(65f, 46f).x, p(65f, 46f).y) }
    val drawn = if (trim >= 0.999f) check else Path().also { out ->
        val m = PathMeasure().apply { setPath(check, false) }
        m.getSegment(0f, m.length * trim.coerceIn(0f, 1f), out, true)
    }
    if (trim > 0.01f) {
        if (checkGlow > 0.01f) drawPath(drawn, Color(0xFFB8FFF8).copy(alpha = 0.45f * checkGlow * alpha), style = Stroke(11 * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(drawn, Color.White.copy(alpha = alpha), style = Stroke(5 * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
