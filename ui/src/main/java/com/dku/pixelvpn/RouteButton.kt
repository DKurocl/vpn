@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.animation.core.Animatable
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
import androidx.graphics.shapes.Morph
import com.dku.pixelvpn.Status.Kind
import ua.olex.family.*
import kotlin.math.roundToInt

/** The two ends of the route only join with a solid line after the exit check passes. */
@Composable
internal fun RouteButton(kind: Kind, tone: StatusColors, headline: String, retry: Boolean, onClick: () -> Unit) {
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
        Kind.CONNECTING, Kind.DISCONNECTING, Kind.CHECKING -> MaterialShapes.Cookie9Sided
        Kind.PAUSED -> MaterialShapes.Cookie6Sided
        else -> MaterialShapes.Circle
    }
    val still = decorationOff
    val busy = kind == Kind.CHECKING || kind == Kind.CONNECTING || kind == Kind.DISCONNECTING
    val glyph = when (kind) {
        Kind.PROTECTED -> Glyph.SHIELD
        Kind.PROBLEM -> Glyph.WARNING
        Kind.PAUSED -> Glyph.PLAY_ARROW
        Kind.SETUP -> Glyph.VPN_KEY
        Kind.CHECKING, Kind.CONNECTING, Kind.DISCONNECTING -> if (still) Glyph.SYNC else Glyph.SHIELD
        Kind.OFF -> if (retry) Glyph.REFRESH else Glyph.POWER_SETTINGS_NEW
    }
    val motion = MaterialTheme.motionScheme
    val spatial = motion.defaultSpatialSpec<Float>()
    val fastSpatial = motion.fastSpatialSpec<Float>()
    val iconScale = if (still) null else animateFloatAsState(if (busy) .5f else 1f, fastSpatial, label = "Shield size")
    var from by remember { mutableStateOf(target) }
    var to by remember { mutableStateOf(target) }
    val morph = remember(from, to) { Morph(from, to) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(target, still) {
        if (still) {
            from = target
            to = target
            progress.snapTo(1f)
        } else if (target == to || target == from) {
            // Cancellation or a quick retry can reverse the current morph in place.
            progress.animateTo(if (target == to) 1f else 0f, spatial)
        } else {
            // Only hand off at a shared contour. The label and action change immediately.
            val end = if (progress.value < .5f) 0f else 1f
            if (progress.value != end) progress.animateTo(end, fastSpatial)
            from = if (end == 1f) to else from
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
    val effects = motion.slowEffectsSpec<Float>()
    LaunchedEffect(destination, still) {
        if (still || destination < travel.value) travel.snapTo(destination)
        else travel.animateTo(destination, effects)
    }
    val reachedCloud by remember { derivedStateOf { travel.value >= .99f } }
    // The check and the colour move with the outgoing leg, including after a fast handshake.
    val reveal = if (verified && !still) ((travel.value - .5f) * 3f).coerceIn(0f, 1f) else 1f
    val color = if (reveal == 1f) tone.accent else lerp(MaterialTheme.colorScheme.primary, tone.accent, reveal)
    val ink = if (reveal == 1f) tone.onAccent else lerp(MaterialTheme.colorScheme.onPrimary, tone.onAccent, reveal)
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
        Box(Modifier.fillMaxWidth().height(circle).drawWithCache {
            val radius = size.height / 2f
            val middle = size.width / 2f
            val hubY = radius - if (inside) label.height / 2f else 0f
            val stop = 42.dp.toPx()
            val edge = inset.toPx() + terminal.toPx() / 2
            val gap = (inset + terminal + 4.dp).toPx()
            // Tangents at both ends keep the route level beside the icons.
            val bend = (middle - stop - gap) * .48f
            val left = RouteLeg(Path().apply {
                moveTo(gap, size.height - edge)
                cubicTo(gap + bend, size.height - edge, middle - stop - bend, hubY, middle - stop, hubY)
            }, this)
            val right = RouteLeg(Path().apply {
                moveTo(middle + stop, hubY)
                cubicTo(middle + stop + bend, hubY, size.width - gap - bend, edge, size.width - gap, edge)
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
                if (hasRoute) {
                    left.draw(this, color, position * 2f)
                    right.draw(this, color, position * 2f - 1f)
                }
                drawPath(shape, color)
                if (hasRoute) clipPath(shape) {
                    val line = ink.copy(alpha = .64f)
                    left.draw(this, line, position * 2f)
                    right.draw(this, line, position * 2f - 1f)
                }
            }
        }) {
            if (hasRoute) {
                val disc = Modifier.padding(inset).size(terminal)
                val connected = verified && (still || reachedCloud)
                val tint = color.copy(alpha = .12f)
                Box(disc.align(AbsoluteAlignment.BottomLeft).background(if (verified) color else tint, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Symbol(Glyph.SMARTPHONE, size = 24.dp, color = if (verified) ink else color)
                }
                Box(disc.align(AbsoluteAlignment.TopRight).background(if (connected) color else tint, CircleShape),
                    contentAlignment = Alignment.Center) {
                    key(verified) {
                        Symbol(Glyph.CLOUD, size = 24.dp, color = if (connected) ink else color, filled = connected)
                    }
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
            Box(Modifier.size(circle).graphicsLayer { scaleX = scale; scaleY = scale },
                contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                        key(glyph) {
                            Symbol(glyph, Modifier.graphicsLayer { scaleX = iconScale?.value ?: 1f; scaleY = scaleX },
                                size = 72.dp, color = ink, filled = verified)
                        }
                        if (iconScale != null && busy) {
                            // Reveal the ring only once the shrinking shield fits inside it.
                            CircularProgressIndicator(Modifier.size(64.dp).graphicsLayer {
                                alpha = ((.8f - iconScale.value) / .3f).coerceIn(0f, 1f)
                            }, color = ink,
                                strokeWidth = 3.dp, trackColor = ink.copy(alpha = .16f))
                        }
                        if (verified) Symbol(Glyph.CHECK, Modifier.drawWithContent {
                            clipRect(right = size.width * reveal) { this@drawWithContent.drawContent() }
                        }, size = 38.dp, color = color, bold = true)
                    }
                    if (inside) Text(action, color = ink, style = labelStyle)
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
