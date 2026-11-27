@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.runtime.key
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dku.pixelvpn.Status.on

/** Everything Home shows, as plain values, so tests and renders can pose it. */
data class HomeState(
    val kind: Status.Kind,
    val check: Health.Check = Health.Check(),
    val live: Vpn.Live? = null,
    val monthBytes: Long = 0,
    val error: String? = null,
    val now: Long = System.currentTimeMillis(),
    /** When a pause ends (wall clock), 0 when not paused. */
    val pauseUntil: Long = 0,
    /** Traffic of the last 30 days, oldest first. */
    val days: List<Long> = emptyList(),
    /** A fallback port in use because this kind of network blocked the profile's own. */
    val port: Int? = null,
)

@Composable
fun HomeScreen(
    s: HomeState,
    onToggle: () -> Unit = {}, onImport: () -> Unit = {}, onSettings: () -> Unit = {},
    onDetails: () -> Unit = {}, onRetry: () -> Unit = {}, onDismissError: () -> Unit = {},
    onPause: (Int) -> Unit = {}, onResume: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    Scaffold(containerColor = Surfaces.page) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                // The same tonal circle as Earbuds' header actions and Settings' back button.
                HeaderActionButton(HeaderAction(Glyph.SETTINGS, "Settings", onSettings), Modifier.introFade())
            }
            Spacer(Modifier.height(40.dp))
            ShieldButton(s.kind, onClick = if (s.kind == Status.Kind.SETUP) onImport else onToggle)
            Spacer(Modifier.height(4.dp))
            AnimatedContent(
                Status.headline(s.kind), modifier = Modifier.introFade(),
                transitionSpec = { (fadeIn() + slideInVertically { it / 3 }) togetherWith (fadeOut() + slideOutVertically { -it / 3 }) },
                label = "headline",
            ) { text ->
                Text(text, style = MaterialTheme.typography.displaySmallEmphasized, color = cs.onSurface,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            Spacer(Modifier.height(6.dp))
            Text(
                subtitle(s), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp).introFade(),
            )
            Spacer(Modifier.height(24.dp))

            if (s.kind == Status.Kind.PROBLEM && s.check.portal) {
                // Hotels and stations: their sign-in page cannot open through the tunnel.
                Surface(shape = RoundedCornerShape(24.dp), color = cs.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
                        Text("Pause the VPN for 5 minutes so Android can show this Wi-Fi's sign-in page. It comes back by itself.",
                            style = MaterialTheme.typography.bodyMedium, color = cs.onTertiaryContainer)
                        TextButton(onClick = { onPause(5) }, modifier = Modifier.align(Alignment.End)) {
                            Text("Pause to sign in", color = cs.onTertiaryContainer)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            s.error?.let { message ->
                Surface(shape = RoundedCornerShape(24.dp), color = cs.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
                        Text(message, style = MaterialTheme.typography.bodyMedium, color = cs.onErrorContainer)
                        Row(Modifier.align(Alignment.End)) {
                            TextButton(onClick = onDismissError) { Text("Dismiss", color = cs.onErrorContainer) }
                            TextButton(onClick = onRetry) { Text("Try again", color = cs.onErrorContainer) }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            if (s.kind == Status.Kind.SETUP) {
                Button(onClick = onImport, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), shapes = ButtonDefaults.shapes()) {
                    AppIcon(Glyph.IMPORT, color = LocalContentColor.current)
                    Spacer(Modifier.width(8.dp))
                    Text("Import WireGuard profile")
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Choose the .conf file of your server from Files. It stays encrypted on this phone.",
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }

            AnimatedVisibility(s.kind.on, Modifier.introFade(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LiveCard(s, onDetails)
                    Spacer(Modifier.height(16.dp))
                    PauseButton(onPause)
                }
            }
            AnimatedVisibility(s.kind == Status.Kind.PAUSED, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                FilledTonalButton(onClick = onResume, shapes = ButtonDefaults.shapes(), modifier = Modifier.heightIn(min = 48.dp)) {
                    AppIcon(Glyph.PLAY, color = LocalContentColor.current)
                    Spacer(Modifier.width(8.dp))
                    Text("Resume now")
                }
            }
            AnimatedVisibility(s.kind == Status.Kind.OFF, Modifier.introFade(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                MonthCard(s.monthBytes, onDetails)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun subtitle(s: HomeState): String = when (s.kind) {
    Status.Kind.SETUP -> "Your own WireGuard server, one tap away."
    Status.Kind.OFF -> "Tap to connect"
    Status.Kind.CONNECTING -> "Reaching your server…"
    Status.Kind.DISCONNECTING -> "Closing the tunnel…"
    Status.Kind.CHECKING -> listOfNotNull(s.check.place, s.check.transport).joinToString(" · ").ifEmpty { "Checking the route…" }
    Status.Kind.PROTECTED -> listOfNotNull(s.check.place, s.check.transport).joinToString(" · ")
    Status.Kind.PROBLEM -> s.check.message ?: "Check the connection."
    Status.Kind.PAUSED -> "Back on at ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(s.pauseUntil))}"
}

/** "Pause" with the three lengths, in Material's expressive menu. */
@Composable
private fun PauseButton(onPause: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilledTonalButton(onClick = { open = true }, shapes = ButtonDefaults.shapes(), modifier = Modifier.heightIn(min = 48.dp)) {
            AppIcon(Glyph.PAUSE, color = LocalContentColor.current)
            Spacer(Modifier.width(8.dp))
            Text("Pause")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(20.dp)) {
            listOf(5 to "5 minutes", 15 to "15 minutes", 60 to "1 hour").forEach { (m, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onPause(m) },
                    leadingIcon = { AppIcon(Glyph.TIMER, color = MaterialTheme.colorScheme.onSurfaceVariant) })
            }
        }
    }
}

/** Live numbers under the shield; tapping opens Connection, which grows out of this card. */
@Composable
private fun LiveCard(s: HomeState, onDetails: () -> Unit) {
    val live = s.live ?: Vpn.Live()
    val origins = LocalPageOrigins.current
    var bounds by remember { mutableStateOf<Rect?>(null) }
    Surface(
        onClick = { origins.mark(bounds); onDetails() }, shape = RoundedCornerShape(PageMotion.CARD_CORNER), color = Surfaces.card,
        modifier = Modifier.fillMaxWidth().onGloballyPositioned { bounds = it.boundsInRoot() }
            .semantics(mergeDescendants = true) { contentDescription = "Connection details" },
    ) {
        Column(Modifier.padding(vertical = 18.dp, horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Stat(Glyph.DOWN, "Down", Format.rate(live.rxRate), Modifier.weight(1f))
                Stat(Glyph.UP, "Up", Format.rate(live.txRate), Modifier.weight(1f))
                Stat(Glyph.TIMER, "Connected", Format.duration(s.now - live.since), Modifier.weight(1f))
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth()) {
                Stat(Glyph.LATENCY, "Latency", s.check.latencyMs?.let { "$it ms" } ?: "-", Modifier.weight(1f))
                Stat(Glyph.DATA, "This session", Format.bytes(live.rx + live.tx), Modifier.weight(1f))
                Stat(Glyph.SERVER, "This month", Format.bytes(s.monthBytes), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MonthCard(monthBytes: Long, onDetails: () -> Unit) {
    if (monthBytes <= 0) return
    Surface(onClick = onDetails, shape = RoundedCornerShape(PageMotion.CARD_CORNER), color = Surfaces.card, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AppIcon(Glyph.DATA, color = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text("This month", style = MaterialTheme.typography.titleMedium)
                Text("${Format.bytes(monthBytes)} through your server", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A number that rolls when it changes, with its icon and label. */
@Composable
private fun Stat(glyph: Glyph, label: String, value: String, modifier: Modifier) {
    Column(modifier.padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        AppIcon(glyph, Modifier.size(20.dp), color = MaterialTheme.colorScheme.primary)
        RollingText(value, MaterialTheme.typography.titleMediumEmphasized)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            autoSize = fitText(MaterialTheme.typography.labelMedium))
    }
}

/**
 * Text whose digits roll when they change, each on its own: up when the digit grows, down when
 * it falls, with Material's fast spatial spring. Digits are tabular, so nothing beside them moves.
 * At the largest font sizes the whole line scales down to fit its width instead of being cut.
 */
@Composable
fun RollingText(
    text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
) {
    val spatial = MaterialTheme.motionScheme.fastSpatialSpec<androidx.compose.ui.unit.IntOffset>()
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val base = style.copy(fontFeatureSettings = "tnum", color = if (color.isSpecified) color else style.color)
    // No BoxWithConstraints: this sits in rows sized by intrinsics. A layout modifier scales the
    // finished line down when it is wider than its space.
    Row(
        modifier.clearAndSetSemantics { contentDescription = text }.layout { measurable, constraints ->
            val p = measurable.measure(constraints.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity))
            val scale = if (constraints.hasBoundedWidth && p.width > constraints.maxWidth) constraints.maxWidth.toFloat() / p.width else 1f
            val w = (p.width * scale).toInt().coerceIn(constraints.minWidth, constraints.maxWidth)
            layout(w, (p.height * scale).toInt()) {
                p.placeWithLayer(0, 0) { scaleX = scale; scaleY = scale; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f) }
            }
        },
    ) {
            text.forEachIndexed { i, ch ->
                // Keyed from the right, so units stay units when the number gains a digit.
                key(text.length - i) {
                    androidx.compose.animation.AnimatedContent(
                        ch,
                        transitionSpec = {
                            val digits = initialState.isDigit() && targetState.isDigit()
                            val up = targetState > initialState
                            if (!digits) androidx.compose.animation.fadeIn(effects) togetherWith androidx.compose.animation.fadeOut(effects)
                            else (androidx.compose.animation.slideInVertically(spatial) { h -> if (up) h else -h } + androidx.compose.animation.fadeIn(effects)) togetherWith
                                (androidx.compose.animation.slideOutVertically(spatial) { h -> if (up) -h else h } + androidx.compose.animation.fadeOut(effects)) using
                                androidx.compose.animation.SizeTransform(clip = true)
                        },
                        label = "digit",
                    ) { c -> Text(c.toString(), style = base, maxLines = 1, softWrap = false) }
                }
            }
    }
}

/** At the largest font sizes a one-line label shrinks to fit instead of being cut. */
fun fitText(style: androidx.compose.ui.text.TextStyle) =
    androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = androidx.compose.ui.unit.TextUnit(7f, androidx.compose.ui.unit.TextUnitType.Sp), maxFontSize = style.fontSize, stepSize = androidx.compose.ui.unit.TextUnit(0.5f, androidx.compose.ui.unit.TextUnitType.Sp))
