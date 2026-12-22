@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dku.pixelvpn.Status.Kind
import com.dku.pixelvpn.Status.on
import ua.olex.family.*
import ua.olex.family.Status as Tone

data class HomeState(
    val kind: Kind,
    val check: Health.Check = Health.Check(),
    val live: Vpn.Live? = null,
    val monthBytes: Long = 0,
    val error: String? = null,
    val now: Long = System.currentTimeMillis(),
    val pauseUntil: Long = 0,
    val days: List<Long> = emptyList(),
    val port: Int? = null,
    val bypassCount: Int = 0,
    val allowLan: Boolean = false,
    val trustedCount: Int = 0,
    val protectElsewhere: Boolean = false,
)

@Composable
internal fun HomeState.tone(): StatusColors {
    val cs = MaterialTheme.colorScheme
    return when {
        error != null && kind == Kind.OFF -> Tone.bad()
        kind == Kind.PROTECTED -> Tone.good()
        kind == Kind.PAUSED || (kind == Kind.PROBLEM && check.portal) -> Tone.warn()
        kind == Kind.PROBLEM -> Tone.bad()
        else -> StatusColors(cs.primaryContainer, cs.onPrimaryContainer, cs.primary, cs.onPrimary)
    }
}

@Composable
fun HomeScreen(
    s: HomeState,
    onToggle: () -> Unit = {}, onImport: () -> Unit = {}, onSettings: () -> Unit = {},
    onDetails: () -> Unit = {}, onRetry: () -> Unit = {}, onDismissError: () -> Unit = {},
    onPause: (Int) -> Unit = {}, onResume: () -> Unit = {}, onCheck: () -> Unit = {},
    onApps: () -> Unit = {}, onNetworks: () -> Unit = {},
) {
    val active = s.kind.on
    PageScaffold("VPN", null, actions = { HeaderAction(Glyph.SETTINGS, "Settings", onSettings) },
        onRefresh = if (active) onCheck else null, busy = s.kind == Kind.CHECKING) {
        val tone = s.tone()
        val failure = s.error.takeIf { s.kind == Kind.OFF }
        val primary = when {
            failure != null -> onRetry
            s.kind == Kind.SETUP -> onImport
            s.kind == Kind.PAUSED -> onResume
            else -> onToggle
        }
        HeroCard(container = tone.paper) {
            val center = Modifier.align(Alignment.CenterHorizontally)
            ShieldButton(s.kind, tone, primary)
            Text(
                when {
                    failure != null -> "Couldn't connect"
                    s.kind == Kind.PROBLEM && s.check.portal -> "Sign in to Wi-Fi"
                    else -> Status.headline(s.kind)
                },
                center.semantics { liveRegion = LiveRegionMode.Polite },
                color = tone.ink, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineMediumEmphasized,
            )
            if (s.kind == Kind.PAUSED) {
                RollingNumber(Format.duration((s.pauseUntil - s.now).coerceAtLeast(0) + 999),
                    MaterialTheme.typography.displaySmallEmphasized, center, color = tone.ink, tabular = true)
            }
            Text(failure ?: subtitle(s), center, style = MaterialTheme.typography.bodyLarge,
                color = tone.ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(2.dp))
            // The status palette also supplies the button ink so wallpaper hues cannot obscure a warning.
            val colors = MaterialTheme.colorScheme.copy(
                primary = tone.accent, onPrimary = tone.onAccent,
                secondaryContainer = tone.ink.copy(alpha = .10f), onSecondaryContainer = tone.ink,
            )
            MaterialTheme(colorScheme = colors) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        failure != null -> {
                            FamilyButton("Try again", onRetry, kind = ButtonKind.PRIMARY, glyph = Glyph.REFRESH)
                            FamilyButton("Dismiss", onDismissError, kind = ButtonKind.TEXT)
                        }
                        s.kind == Kind.SETUP -> FamilyButton("Import profile", onImport, kind = ButtonKind.PRIMARY, glyph = Glyph.FOLDER_OPEN)
                        s.kind == Kind.PAUSED -> FamilyButton("Resume now", onResume, kind = ButtonKind.PRIMARY, glyph = Glyph.PLAY_ARROW)
                        s.kind == Kind.OFF -> FamilyButton("Connect", onToggle, kind = ButtonKind.PRIMARY, glyph = Glyph.POWER_SETTINGS_NEW)
                        s.kind == Kind.CONNECTING -> FamilyButton("Cancel", onToggle, glyph = Glyph.CLOSE)
                        s.kind == Kind.DISCONNECTING -> FamilyButton("Disconnect", onToggle, glyph = Glyph.POWER_SETTINGS_NEW, busy = true)
                        else -> {
                            if (s.kind == Kind.PROBLEM) {
                                if (s.check.portal) FamilyButton("Pause to sign in", { onPause(5) }, kind = ButtonKind.PRIMARY, glyph = Glyph.PAUSE)
                                else FamilyButton("Check again", onCheck, kind = ButtonKind.PRIMARY, glyph = Glyph.REFRESH)
                            } else PauseButton(onPause)
                            FamilyButton("Disconnect", onToggle, glyph = Glyph.POWER_SETTINGS_NEW)
                        }
                    }
                }
            }
        }
        if (s.kind == Kind.SETUP) {
            FamilyGroup("Before you connect", listOf(
                { FamilyRow(it, "One server", "Use its IPv4 address as the WireGuard endpoint.") },
                { FamilyRow(it, "Full tunnel", "Include 0.0.0.0/0 and ::/0 in AllowedIPs.") },
                { FamilyRow(it, "Android permission", "Approve the VPN request on your first connection.") },
            ))
        } else {
            if (active && s.error != null) {
                HeroCard(container = Tone.bad().paper) {
                    Text(s.error, color = Tone.bad().ink)
                    FamilyButton("Dismiss", onDismissError)
                }
            }
            if (active && s.live != null) TrafficCard(s.live, s.now, onDetails)
            FamilyGroup(null, listOf(
                { FamilyRow(it, if (active) "Connection details" else "Data usage",
                    if (active && s.live != null) "${Format.bytes(s.live.rx + s.live.tx)} this session · ${Format.bytes(s.monthBytes)} this month"
                    else "${Format.bytes(s.monthBytes)} this month",
                    leading = { EntryIcon(Glyph.SPEED) }, onClick = onDetails) },
                { FamilyRow(it, "App exclusions", exclusions(s.bypassCount),
                    leading = { EntryIcon(Glyph.APPS) }, onClick = onApps) },
                { FamilyRow(it, "Network rules", networkSummary(s.trustedCount, s.protectElsewhere, s.allowLan),
                    leading = { EntryIcon(Glyph.WIFI) }, onClick = onNetworks) },
            ))
        }
    }
}

@Composable
private fun subtitle(s: HomeState): String = when (s.kind) {
    Kind.SETUP -> "Choose a WireGuard .conf file. Your profile stays encrypted on this phone."
    Kind.OFF -> "Connect to your WireGuard server"
    Kind.CONNECTING -> "Reaching your WireGuard server"
    Kind.DISCONNECTING -> "Closing the tunnel"
    Kind.CHECKING -> "Verifying your public IP and DNS"
    Kind.PROTECTED -> s.routeSummary()
    Kind.PROBLEM -> if (s.check.portal) "Pause for 5 minutes to open the sign-in page. VPN resumes automatically."
        else s.check.message ?: "Your route could not be verified."
    Kind.PAUSED -> "Resumes at ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(s.pauseUntil))}"
}

@Composable
internal fun HomeState.routeSummary(): String {
    val network = listOfNotNull(check.transport, check.latencyMs?.let { "$it\u00a0ms" })
        .joinToString(" · ").ifEmpty { null }
    val separator = if (LocalDensity.current.fontScale > 1.3f) "\n" else " · "
    return listOfNotNull(check.place, network).joinToString(separator).ifEmpty { "Server IP verified" }
}

@Composable
private fun PauseButton(onPause: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FamilyButton("Pause", { open = true }, kind = ButtonKind.PRIMARY, glyph = Glyph.PAUSE)
        FamilyMenu(open, { open = false }, listOf("5 minutes", "15 minutes", "1 hour")) { index ->
            open = false
            onPause(listOf(5, 15, 60)[index])
        }
    }
}
