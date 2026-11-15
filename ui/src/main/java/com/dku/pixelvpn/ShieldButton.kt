@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The one control on Home: a Material 3 Expressive shape that is the state. Off it is a quiet
 * circle; connecting, it cycles through the expressive shapes while turning (like Google's own
 * loading indicator) and sends rings outward; protected, it settles into the scalloped seal in the
 * primary color with one ring of confirmation; a problem squares it into a warning gem.
 */
@Composable
fun ShieldButton(kind: Status.Kind, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 216.dp) {
    val cs = MaterialTheme.colorScheme
    val target = when (kind) {
        Status.Kind.PROTECTED, Status.Kind.CHECKING -> MaterialShapes.Cookie12Sided
        Status.Kind.PROBLEM -> MaterialShapes.Cookie4Sided
        Status.Kind.CONNECTING, Status.Kind.DISCONNECTING -> MaterialShapes.SoftBurst
        Status.Kind.PAUSED -> MaterialShapes.Cookie6Sided
        else -> MaterialShapes.Circle
    }
    val busy = kind == Status.Kind.CONNECTING || kind == Status.Kind.DISCONNECTING
    val fill by animateColorAsState(
        when (kind) {
            Status.Kind.PROTECTED, Status.Kind.CHECKING -> cs.primary
            Status.Kind.PROBLEM -> cs.errorContainer
            // Off, on the way, protected: a tonal colour of the wallpaper's palette growing into the
            // primary, so the state reads from colour alone. Never neutral grey: off still invites a tap.
            Status.Kind.CONNECTING, Status.Kind.DISCONNECTING -> cs.primaryContainer
            Status.Kind.PAUSED -> cs.tertiaryContainer
            else -> cs.secondaryContainer
        },
        MaterialTheme.motionScheme.slowEffectsSpec(), label = "fill",
    )
    val content by animateColorAsState(
        when (kind) {
            Status.Kind.PROTECTED, Status.Kind.CHECKING -> cs.onPrimary
            Status.Kind.PROBLEM -> cs.onErrorContainer
            Status.Kind.CONNECTING, Status.Kind.DISCONNECTING -> cs.onPrimaryContainer
            Status.Kind.PAUSED -> cs.onTertiaryContainer
            else -> cs.onSecondaryContainer
        },
        MaterialTheme.motionScheme.slowEffectsSpec(), label = "content",
    )
    val ring = if (kind == Status.Kind.PROBLEM) cs.error else cs.primary

    // Shape morph: from whatever was shown to the new state's shape, with an expressive spring.
    var from by remember { mutableStateOf(target) }
    var to by remember { mutableStateOf(target) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(target, busy) {
        if (busy) {
            // Connecting: keep morphing through the expressive shapes until the state changes.
            val cycle = listOf(MaterialShapes.SoftBurst, MaterialShapes.Cookie9Sided, MaterialShapes.Pentagon, MaterialShapes.Cookie7Sided, MaterialShapes.Sunny)
            var i = 0
            while (isActive) {
                from = to; to = cycle[i % cycle.size]; i++
                progress.snapTo(0f)
                progress.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 200f))
                delay(80)
            }
        } else if (to != target) {
            from = to
            to = target
            progress.snapTo(0f)
            progress.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
        }
    }
    val morph = remember(from, to) { Morph(from, to) }

    // Turning and rings run only while busy: nothing animates (or draws frames) at rest.
    val rotation = remember { Animatable(0f) }
    val wave = remember { Animatable(0f) }
    LaunchedEffect(busy) {
        if (busy) {
            launch { while (isActive) { wave.snapTo(0f); wave.animateTo(1f, tween(1600, easing = LinearEasing)) } }
            while (isActive) rotation.animateTo(rotation.value + 360f, tween(4200, easing = LinearEasing))
        } else {
            wave.snapTo(0f)
            // Upright again with a spring, the short way round.
            val rest = Math.round(rotation.value / 90f) * 90f
            rotation.animateTo(rest, spring(0.6f, Spring.StiffnessLow))
            rotation.snapTo(0f)
        }
    }
    val confirm = remember { Animatable(1f) }
    LaunchedEffect(kind) { if (kind == Status.Kind.PROTECTED) { confirm.snapTo(0f); confirm.animateTo(1f, tween(900)) } }

    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, spring(0.5f, Spring.StiffnessMedium), label = "press")

    Box(
        modifier.size(size * 1.45f),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r0 = size.toPx() / 2f
            val reach = this.size.minDimension / 2f - r0
            fun ringAt(t: Float, strength: Float) {
                if (t <= 0f || t >= 1f) return
                drawCircle(ring.copy(alpha = (1f - t) * strength), radius = r0 + reach * t, style = Stroke(width = 2.dp.toPx()))
            }
            if (busy) { ringAt(wave.value, 0.5f); ringAt((wave.value + 0.5f) % 1f, 0.5f) }
            if (kind == Status.Kind.PROTECTED) ringAt(confirm.value, 0.8f)
        }
        // On a fresh start the button springs in as the opening's shield lands on it (Intro).
        val arrive by animateFloatAsState(if (Intro.landed) 1f else 0f, spring(0.5f, Spring.StiffnessMediumLow), label = "arrive")
        Box(
            // The shape itself is the button: TalkBack reads "VPN, Protected, double-tap to disconnect".
            Modifier.size(size)
                .onGloballyPositioned { Intro.target = it.boundsInRoot() }
                .graphicsLayer { alpha = arrive.coerceIn(0f, 1f); val k = 0.7f + 0.3f * arrive; scaleX = k; scaleY = k }
                .scale(scale)
                .clickable(
                    interactionSource = press, indication = null, role = Role.Button,
                    onClickLabel = when (kind) {
                        Status.Kind.SETUP -> "import a profile"
                        Status.Kind.PAUSED -> "resume"
                        Status.Kind.PROTECTED, Status.Kind.CHECKING, Status.Kind.PROBLEM, Status.Kind.CONNECTING -> "disconnect"
                        else -> "connect"
                    },
                    onClick = onClick,
                )
                .semantics {
                    contentDescription = "VPN"
                    stateDescription = Status.headline(kind)
                },
            contentAlignment = Alignment.Center,
        ) {
            val path = remember { Path() }
            Canvas(Modifier.fillMaxSize()) {
                morph.toPath(progress.value.coerceIn(0f, 1f), path)
                val m = Matrix().apply { scale(this@Canvas.size.width, this@Canvas.size.height) }
                val shape = Path().apply { addPath(path); transform(m) }
                rotate(rotation.value, Offset(this.size.width / 2, this.size.height / 2)) { drawPath(shape, fill) }
            }
            val glyph = when (kind) {
                Status.Kind.PROTECTED, Status.Kind.CHECKING -> Glyph.VERIFIED
                Status.Kind.PROBLEM -> Glyph.WARNING
                Status.Kind.PAUSED -> Glyph.PAUSE
                else -> Glyph.POWER
            }
            // Protected, the check fills in with a pop; a press thickens it at once.
            AppIcon(glyph, Modifier.size(64.dp), color = content, filled = kind == Status.Kind.PROTECTED, bold = pressed)
        }
    }
}

