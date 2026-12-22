@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import com.dku.pixelvpn.Status.Kind
import ua.olex.family.*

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
    // One timeline for the shield, line and check. Retract immediately on loss of verification.
    fun seal() = when {
        !verified -> 0f
        still -> 1f
        to != target -> 0f
        else -> progress.value.coerceIn(0f, 1f)
    }
    val morph = remember(from, to) { Morph(from, to) }
    val path = remember { Path() }
    val labelStyle = MaterialTheme.typography.titleMediumEmphasized
    val measurer = rememberTextMeasurer()
    // Keep the glyph in the same place as the action changes, even with enlarged text.
    val labelWidth = maxOf(
        measurer.measure(action, labelStyle, softWrap = false).size.width,
        measurer.measure("Disconnect", labelStyle, softWrap = false).size.width,
    )
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val circle = (maxWidth - 56.dp).coerceIn(120.dp, 216.dp)
        val diameter = circle - 20.dp
        val rise = 30.dp
        val inside = labelWidth <= with(LocalDensity.current) { diameter.toPx() * .69f }
        Box(Modifier.fillMaxWidth().height(circle), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val margin = 18.dp.toPx()
                val distance = center.x - margin
                val delta = rise.toPx()
                val route = Path().apply {
                    moveTo(margin, center.y + delta)
                    cubicTo(margin + distance * .55f, center.y + delta, margin + distance * .45f, center.y, center.x, center.y)
                    cubicTo(center.x + distance * .55f, center.y, center.x + distance * .45f, center.y - delta, size.width - margin, center.y - delta)
                }
                val end = seal() * size.width
                val line = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                if (end < size.width) clipRect(left = end) {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 7.dp.toPx()))
                    drawPath(route, tone.accent, style = Stroke(line.width, cap = line.cap, pathEffect = dash))
                }
                if (end > 0f) clipRect(right = end) { drawPath(route, tone.accent, style = line) }
                drawCircle(tone.accent.copy(alpha = .12f), radius = center.y)
            }
            if (!still && (kind == Kind.CONNECTING || kind == Kind.CHECKING || kind == Kind.DISCONNECTING)) {
                CircularProgressIndicator(Modifier.size(circle), color = tone.accent, strokeWidth = 3.dp)
            }
            Symbol(Glyph.SMARTPHONE, Modifier.align(Alignment.CenterStart).offset(y = rise), 24.dp, tone.accent)
            Symbol(Glyph.CLOUD, Modifier.align(Alignment.CenterEnd).offset(y = -rise), 24.dp, tone.accent, filled = verified)
        }
        val enabled = kind != Kind.DISCONNECTING
        Column(
            Modifier.width(circle).testTag("vpn-control")
                .semantics { stateDescription = Status.headline(kind) }
                .then(if (inside) Modifier.clip(CircleShape) else Modifier)
                .clickable(enabled = enabled, role = Role.Button) {
                    Haptics.cue(context, Haptics.Cue.TAP)
                    onClick()
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(circle).then(if (enabled) Modifier.cardPress(.93f) else Modifier),
                contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(diameter)) {
                    morph.toPath(progress.value.coerceIn(0f, 1f), path)
                    path.transform(Matrix().apply { scale(size.width, size.height) })
                    drawPath(path, tone.accent)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(contentAlignment = Alignment.Center) {
                        key(glyph) { Symbol(glyph, size = 72.dp, color = tone.onAccent, filled = verified) }
                        if (verified) Symbol(Glyph.CHECK, Modifier.drawWithContent {
                            val fraction = ((seal() - 0.25f) * 2f).coerceIn(0f, 1f)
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
