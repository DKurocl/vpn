@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.dku.pixelvpn.Status.Kind
import com.dku.pixelvpn.Status.stopping
import ua.olex.family.*
import kotlin.math.roundToInt

/** The two ends of the route only join with a solid line after the exit check passes. */
@Composable
internal fun RouteButton(
    kind: Kind, tone: StatusColors, headline: String, retry: Boolean,
    opening: State<Float>?, retryCheck: Boolean = false, rechecking: Boolean = false, onClick: () -> Unit,
) {
    val context = LocalContext.current
    val verified = kind == Kind.PROTECTED
    val still = decorationOff
    val busy = kind == Kind.CHECKING || kind == Kind.CONNECTING || kind.stopping
    val glyph = when (kind) {
        Kind.PROTECTED, Kind.STALE -> Glyph.SHIELD
        Kind.PROBLEM -> if (retryCheck) Glyph.REFRESH else Glyph.WARNING
        Kind.PAUSED -> Glyph.PLAY_ARROW
        Kind.PAUSING -> Glyph.PAUSE
        Kind.LOADING, Kind.SETUP -> Glyph.VPN_KEY
        Kind.CHECKING, Kind.CONNECTING, Kind.DISCONNECTING -> if (still) Glyph.SYNC else Glyph.SHIELD
        Kind.OFF -> if (retry) Glyph.REFRESH else Glyph.POWER_SETTINGS_NEW
    }
    val motion = MaterialTheme.motionScheme
    val fastSpatial = motion.fastSpatialSpec<Float>()
    val iconScale = if (still) null else animateFloatAsState(if (busy) .5f else 1f, fastSpatial, label = "Shield size")
    // The phone reaches the ring, the ring closes, then the verified exit lights up.
    val destination = when (kind) {
        Kind.CONNECTING -> .32f
        Kind.CHECKING -> if (rechecking) 1f else .64f
        Kind.PROTECTED -> 1f
        else -> 0f
    }
    val travel = remember { Animatable(destination) }
    val effects = motion.slowEffectsSpec<Float>()
    LaunchedEffect(destination, still) {
        if (still || destination < travel.value) travel.snapTo(destination)
        else travel.animateTo(destination, effects)
    }
    val reachedCloud by remember { derivedStateOf { travel.value >= .99f } }
    val cs = MaterialTheme.colorScheme
    val reveal = if (verified && !still) ((travel.value - .64f) / .36f).coerceIn(0f, 1f) else 1f
    val alert = kind == Kind.PROBLEM || retry
    val color = when {
        alert -> tone.paper
        verified -> cs.primaryContainer
        else -> cs.primary
    }
    val ink = when {
        alert -> tone.ink
        verified -> cs.onPrimaryContainer
        else -> cs.onPrimary
    }
    val signal = when {
        verified -> lerp(cs.primary, tone.accent, reveal)
        kind == Kind.PAUSED -> cs.onSurfaceVariant
        else -> tone.accent
    }
    val enabled = !kind.stopping
    var pressed by remember { mutableStateOf(false) }
    val scale by pressScale(pressed && enabled, .93f)
    // Only transform the artwork. The button keeps its full hit area from the first frame.
    fun entrance() = if (still) 1f else opening?.value ?: 1f
    fun discScale() = scale * (.74f + .26f * LinearOutSlowInEasing.transform((entrance() / .68f).coerceAtMost(1f)))
    val styles = MaterialTheme.typography
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val circle = (maxWidth - 104.dp).coerceIn(120.dp, 216.dp)
        val density = LocalDensity.current
        val large = density.fontScale > 1.3f
        val action = when {
            retry -> "Try again"
            retryCheck -> "Check again"
            else -> Status.action(kind)
        }
        val margin = if (large) 13.dp else 20.dp
        val available = with(density) { (circle - margin * 2).toPx() * .78f }
        // Size for the longest in-session action so the label never shifts when the VPN connects.
        val fit = remember(measurer, styles, available, action) {
            listOf(styles.titleMediumEmphasized, styles.labelLarge, styles.labelMedium).firstOrNull { style ->
                maxOf(measurer.measure(action, style, softWrap = false).size.width,
                    measurer.measure("Disconnect", style, softWrap = false).size.width) <= available
            }
        }
        val labelStyle = fit ?: styles.titleMediumEmphasized
        val inside = fit != null
        val hasRoute = maxWidth >= 256.dp
        val terminal = 40.dp
        val inset = 8.dp
        Box(Modifier.fillMaxWidth().height(circle).drawWithCache {
            val middle = size.width / 2f
            val radius = size.height / 2f - 7.dp.toPx()
            val edge = inset.toPx() + terminal.toPx() / 2
            val gap = inset.toPx() + terminal.toPx() + 5.dp.toPx()
            val startX = middle - radius * .8660254f
            val startY = size.center.y + radius / 2f
            val bend = (startX - gap) * .5f
            val left = RouteLeg(Path().apply {
                moveTo(gap, size.height - edge)
                cubicTo(gap + bend, size.height - edge, startX - bend, startY, startX, startY)
            }, this, ringAtStart = false)
            val right = RouteLeg(Path().apply {
                moveTo(size.width - startX, size.height - startY)
                cubicTo(size.width - startX + bend, size.height - startY, size.width - gap - bend, edge, size.width - gap, edge)
            }, this, ringAtStart = true)
            val ring = Rect(size.center, radius)
            val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
            onDrawBehind {
                val position = if (still) destination else travel.value.coerceIn(0f, destination)
                val t = entrance()
                val sweep = FastOutSlowInEasing.transform((t / .88f).coerceAtMost(1f))
                val fill = minOf(sweep, ((position - .32f) / .42f).coerceIn(0f, 1f))
                if (hasRoute) {
                    val spread = FastOutSlowInEasing.transform(((t - .28f) / .62f).coerceIn(0f, 1f))
                    left.draw(this, signal, position / .32f, spread)
                    right.draw(this, signal, (position - .74f) / .26f, spread)
                }
                if (sweep == 1f) {
                    drawCircle(cs.surfaceContainerHighest, radius, style = stroke)
                } else if (sweep > 0f) {
                    val track = lerp(cs.primary, cs.surfaceContainerHighest, sweep)
                    drawArc(track, 150f, 180f * sweep, false, ring.topLeft, ring.size, style = stroke)
                    drawArc(track, -30f, 180f * sweep, false, ring.topLeft, ring.size, style = stroke)
                }
                if (fill > 0f) {
                    drawArc(signal, 150f, 180f * fill, false, ring.topLeft, ring.size, style = stroke)
                    if (sweep < 1f && verified) {
                        drawArc(signal, -30f, 180f * fill, false, ring.topLeft, ring.size, style = stroke)
                    } else {
                        drawArc(signal, 150f, -180f * fill, false, ring.topLeft, ring.size, style = stroke)
                    }
                }
                drawCircle(color, (size.height / 2f - margin.toPx()) * discScale())
            }
        }) {
            if (hasRoute) {
                val disc = Modifier.padding(inset).size(terminal).graphicsLayer {
                    val show = LinearOutSlowInEasing.transform(((entrance() - .48f) / .52f).coerceIn(0f, 1f))
                    scaleX = .5f + .5f * show
                    scaleY = scaleX
                    alpha = show
                }
                val connected = verified && (still || reachedCloud)
                val phone = (busy && !kind.stopping) || verified
                Box(disc.align(AbsoluteAlignment.BottomLeft).background(
                    if (phone) tone.paper else cs.surfaceContainerHigh, CircleShape), contentAlignment = Alignment.Center) {
                    Symbol(Glyph.SMARTPHONE, size = 22.dp, color = if (phone) tone.ink else cs.onSurfaceVariant)
                }
                Box(disc.align(AbsoluteAlignment.TopRight).background(
                    if (connected) tone.paper else cs.surfaceContainerHigh, CircleShape), contentAlignment = Alignment.Center) {
                    Symbol(Glyph.CLOUD, size = 22.dp, color = if (connected) tone.ink else cs.onSurfaceVariant, filled = connected)
                }
            }
        }
        Column(
            Modifier.width(circle).testTag("vpn-control")
                .semantics { stateDescription = headline }
                .then(if (inside) Modifier.clip(CircleShape) else Modifier)
                .trackCardPress { pressed = it }
                .clickable(enabled = enabled, role = Role.Button) {
                    Haptics.cue(context, Haptics.Cue.TAP)
                    onClick()
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(circle).graphicsLayer { scaleX = discScale(); scaleY = scaleX },
                contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(if (large) 54.dp else 64.dp), contentAlignment = Alignment.Center) {
                        key(glyph) {
                            Symbol(glyph, Modifier.graphicsLayer { scaleX = iconScale?.value ?: 1f; scaleY = scaleX },
                                size = 60.dp, color = ink, filled = verified)
                        }
                        if (iconScale != null && busy) {
                            // Reveal the ring only once the shrinking shield fits inside it.
                            CircularProgressIndicator(Modifier.size(64.dp).graphicsLayer {
                                alpha = ((.8f - iconScale.value) / .3f).coerceIn(0f, 1f)
                            }, color = ink,
                                strokeWidth = 3.dp, trackColor = ink.copy(alpha = .16f))
                        }
                        if (verified) Symbol(Glyph.CHECK, Modifier.drawWithContent {
                            // Let the shield grow and fill before drawing the check inside it.
                            val check = ((reveal - .6f) / .4f).coerceIn(0f, 1f)
                            clipRect(right = size.width * check) { this@drawWithContent.drawContent() }
                        }, size = 32.dp, color = color, bold = true)
                    }
                    if (inside) Text(action, color = ink, style = labelStyle)
                }
            }
            if (!inside) Text(action, color = cs.primary, style = labelStyle, textAlign = TextAlign.Center)
        }
    }
}

/** Measure along each curve so the dots are evenly spaced even on narrow screens. */
private class RouteLeg(path: Path, density: Density, private val ringAtStart: Boolean) {
    private val measure = PathMeasure().apply { setPath(path, false) }
    private val segment = Path()
    private val stroke = Stroke(with(density) { 3.dp.toPx() }, cap = StrokeCap.Round)
    private val intervals = (measure.length / with(density) { 10.dp.toPx() }).roundToInt().coerceAtLeast(1)
    // Only the continuous line meets the ring. Leave a full dot interval clear at that end.
    private val indices = if (ringAtStart) 1..intervals else 0 until intervals
    private val dots = indices.map { measure.getPosition(measure.length * it / intervals) }

    fun draw(scope: DrawScope, color: Color, fraction: Float, spread: Float) = with(scope) {
        val fill = fraction.coerceIn(0f, 1f)
        if (fill < 1f) {
            val dot = color.copy(alpha = color.alpha * .48f)
            for (i in indices) {
                val at = i.toFloat() / intervals
                if (fill > 0f && at <= fill) continue
                val distance = if (ringAtStart) at else 1f - at
                val scale = (1f + (spread - distance) * intervals).coerceIn(0f, 1f)
                if (scale > 0f) drawCircle(dot, stroke.width * .64f * scale, dots[i - indices.first])
            }
        }
        val start = if (ringAtStart) 0f else 1f - spread
        val end = if (ringAtStart) minOf(fill, spread) else fill
        if (end > start) {
            segment.reset()
            measure.getSegment(measure.length * start, measure.length * end, segment)
            drawPath(segment, color, style = stroke)
            if (fill < 1f && end == fill) drawCircle(color, stroke.width * 1.4f, measure.getPosition(measure.length * end))
        }
    }
}
