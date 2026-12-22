@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.graphics.shapes.Morph
import com.dku.pixelvpn.Status.Kind
import ua.olex.family.*
import kotlin.math.roundToInt

/** The two ends of the route only join with a solid line after the exit check passes. */
@Composable
internal fun RouteButton(kind: Kind, tone: StatusColors, retry: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val action = when (kind) {
        Kind.SETUP -> "Import profile"
        Kind.OFF -> if (retry) "Try again" else "Connect"
        Kind.PAUSED -> "Resume now"
        Kind.CONNECTING -> "Cancel"
        Kind.DISCONNECTING -> "Stopping"
        Kind.PROTECTED, Kind.CHECKING, Kind.PROBLEM -> "Disconnect"
    }
    val verified = kind == Kind.PROTECTED
    val target = when (kind) {
        Kind.PROTECTED -> MaterialShapes.Cookie12Sided
        Kind.PROBLEM -> MaterialShapes.Cookie4Sided
        Kind.CONNECTING, Kind.DISCONNECTING, Kind.CHECKING -> MaterialShapes.SoftBurst
        Kind.PAUSED -> MaterialShapes.Cookie6Sided
        else -> MaterialShapes.Circle
    }
    val glyph = when (kind) {
        Kind.PROTECTED -> Glyph.SHIELD
        Kind.PROBLEM -> Glyph.WARNING
        Kind.PAUSED -> Glyph.PLAY_ARROW
        Kind.SETUP -> Glyph.VPN_KEY
        Kind.CHECKING, Kind.CONNECTING, Kind.DISCONNECTING -> Glyph.SYNC
        Kind.OFF -> if (retry) Glyph.REFRESH else Glyph.POWER_SETTINGS_NEW
    }
    val still = decorationOff
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    var from by remember { mutableStateOf(target) }
    var to by remember { mutableStateOf(target) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(target, still) {
        if (still) {
            from = target
            to = target
            progress.snapTo(1f)
        } else if (to != target) {
            from = to
            to = target
            progress.snapTo(0f)
            progress.animateTo(1f, spatial)
        }
    }
    // The first half reaches the shield. Never animate stale verification back out.
    val destination = when (kind) {
        Kind.CONNECTING -> .32f
        Kind.CHECKING -> .5f
        Kind.PROTECTED -> 1f
        else -> 0f
    }
    val travel = remember { Animatable(destination) }
    val effects = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    LaunchedEffect(destination, still) {
        if (still || destination < travel.value) travel.snapTo(destination)
        else travel.animateTo(destination, effects)
    }
    val reachedCloud by remember { derivedStateOf { travel.value >= .99f } }
    val morph = remember(from, to) { Morph(from, to) }
    val enabled = kind != Kind.DISCONNECTING
    var pressed by remember { mutableStateOf(false) }
    val scale by pressScale(pressed && enabled, .93f)
    val labelStyle = MaterialTheme.typography.titleMediumEmphasized
    val measurer = rememberTextMeasurer()
    // Keep the glyph in the same place as the action changes, even with enlarged text.
    val label = measurer.measure(action, labelStyle, softWrap = false).size
    val labelWidth = maxOf(label.width, measurer.measure("Disconnect", labelStyle, softWrap = false).size.width)
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val circle = (maxWidth - 104.dp).coerceIn(120.dp, 216.dp)
        val inside = labelWidth <= with(LocalDensity.current) { (circle - 20.dp).toPx() * .69f }
        val hasRoute = maxWidth >= 256.dp
        val terminal = 40.dp
        val inset = 8.dp
        val color = tone.accent
        Box(Modifier.fillMaxWidth().height(circle).drawWithCache {
            val radius = size.height / 2f
            val middle = size.width / 2f
            val hubY = radius - if (inside) label.height / 2f else 0f
            val shoulder = radius - 14.dp.toPx()
            val stop = 42.dp.toPx()
            val edge = inset.toPx() + terminal.toPx() / 2
            val gap = (inset + terminal + 4.dp).toPx()
            // The curves meet the two terminals vertically and the shield horizontally.
            val left = RouteLeg(Path().apply {
                moveTo(edge, size.height - gap)
                cubicTo(edge, hubY, middle - shoulder, hubY, middle - stop, hubY)
            }, this)
            val right = RouteLeg(Path().apply {
                moveTo(middle + stop, hubY)
                cubicTo(middle + shoulder, hubY, size.width - edge, hubY, size.width - edge, gap)
            }, this)
            val shape = Path()
            val matrix = Matrix()
            onDrawBehind {
                val position = if (still) destination else travel.value.coerceIn(0f, destination)
                val diameter = (size.height - 20.dp.toPx()) * scale
                morph.toPath(progress.value.coerceIn(0f, 1f), shape)
                matrix.reset()
                matrix.translate(center.x - diameter / 2, center.y - diameter / 2)
                matrix.scale(diameter, diameter)
                shape.transform(matrix)
                drawCircle(color.copy(alpha = .12f), radius)
                if (hasRoute) {
                    left.draw(this, color, position * 2f)
                    right.draw(this, color, position * 2f - 1f)
                }
                drawPath(shape, color)
                if (hasRoute) clipPath(shape) {
                    val ink = tone.onAccent.copy(alpha = .64f)
                    left.draw(this, ink, position * 2f)
                    right.draw(this, ink, position * 2f - 1f)
                }
            }
        }) {
            if (hasRoute) {
                val disc = Modifier.padding(inset).size(terminal).background(color.copy(alpha = .12f), CircleShape)
                Box(disc.align(AbsoluteAlignment.BottomLeft), contentAlignment = Alignment.Center) {
                    Symbol(Glyph.SMARTPHONE, size = 24.dp, color = color)
                }
                Box(disc.align(AbsoluteAlignment.TopRight), contentAlignment = Alignment.Center) {
                    Symbol(Glyph.CLOUD, size = 24.dp, color = color, filled = verified && (still || reachedCloud))
                }
            }
        }
        Column(
            Modifier.width(circle).testTag("vpn-control")
                .semantics { stateDescription = Status.headline(kind) }
                .then(if (inside) Modifier.clip(CircleShape) else Modifier)
                .trackCardPress { pressed = it }
                .clickable(enabled = enabled, role = Role.Button) {
                    Haptics.cue(context, Haptics.Cue.TAP)
                    onClick()
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(circle).graphicsLayer { scaleX = scale; scaleY = scale },
                contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                        if (!still && (kind == Kind.CONNECTING || kind == Kind.CHECKING || kind == Kind.DISCONNECTING)) {
                            Symbol(Glyph.SHIELD, size = 36.dp, color = tone.onAccent)
                            CircularProgressIndicator(Modifier.size(60.dp), color = tone.onAccent,
                                strokeWidth = 3.dp, trackColor = tone.onAccent.copy(alpha = .16f))
                        } else key(glyph) { Symbol(glyph, size = 72.dp, color = tone.onAccent, filled = verified) }
                        if (verified) Symbol(Glyph.CHECK, Modifier.drawWithContent {
                            val fraction = (if (still) 1f else (travel.value - .5f) * 3f).coerceIn(0f, 1f)
                            clipRect(right = size.width * fraction) { this@drawWithContent.drawContent() }
                        }, size = 38.dp, color = tone.accent, bold = true)
                    }
                    if (inside) Text(action, color = tone.onAccent, style = labelStyle)
                }
            }
            if (!inside) Text(action, color = tone.accent, style = labelStyle, textAlign = TextAlign.Center)
        }
    }
}

/** Measure along each curve so the dots are evenly spaced even on narrow screens. */
private class RouteLeg(path: Path, density: Density) {
    private val measure = PathMeasure().apply { setPath(path, false) }
    private val segment = Path()
    private val stroke = Stroke(with(density) { 3.dp.toPx() }, cap = StrokeCap.Round)
    private val intervals = (measure.length / with(density) { 10.dp.toPx() }).roundToInt().coerceAtLeast(1)
    private val dots = List(intervals + 1) { measure.getPosition(measure.length * it / intervals) }

    fun draw(scope: DrawScope, color: Color, fraction: Float) = with(scope) {
        val fill = fraction.coerceIn(0f, 1f)
        val dot = color.copy(alpha = color.alpha * .65f)
        val first = if (fill == 0f) 0 else (fill * intervals).toInt() + 1
        for (i in first..intervals) drawCircle(dot, stroke.width * .64f, dots[i])
        if (fill > 0f) {
            segment.reset()
            val end = measure.length * fill
            measure.getSegment(0f, end, segment)
            drawPath(segment, color, style = stroke)
            if (fill < 1f) drawCircle(color, stroke.width * 1.4f, measure.getPosition(end))
        }
    }
}
