@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
    onUseVpn: (Boolean) -> Unit = {}, onImport: () -> Unit = {}, onSettings: () -> Unit = {},
    onDetails: () -> Unit = {}, onDismissError: () -> Unit = {},
    onPause: (Int) -> Unit = {}, onCheck: () -> Unit = {},
    onApps: () -> Unit = {}, onNetworks: () -> Unit = {},
) {
    val active = s.kind.on
    PageScaffold("VPN", null, actions = { HeaderAction(Glyph.SETTINGS, "Settings", onSettings) },
        onRefresh = onCheck, busy = s.kind == Kind.CHECKING, refreshEnabled = active && s.kind != Kind.CHECKING) {
        val tone = s.tone()
        val failure = s.error.takeIf { s.kind == Kind.OFF }
        if (s.kind != Kind.SETUP) {
            val context = LocalContext.current
            // Pausing keeps the scheduled reconnect. Turning the switch off cancels it.
            MainSwitchBar(
                "Use VPN", checked = active || s.kind == Kind.CONNECTING || s.kind == Kind.PAUSED,
                modifier = Modifier.semantics {
                    if (s.kind == Kind.PAUSED) stateDescription = "Paused. Turn off to cancel automatic resume."
                },
                enabled = s.kind != Kind.DISCONNECTING,
                feedback = { Haptics.cue(context, Haptics.Cue.TAP) }, onChange = onUseVpn,
            )
        }
        // Resize the block as one unit. Old route and traffic data disappear immediately.
        Column(Modifier.fillMaxWidth().animatePanelSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HeroCard(container = Surfaces.page) {
                val center = Modifier.align(Alignment.CenterHorizontally)
                RouteIllustration(s.kind, tone)
                Text(
                    when {
                        failure != null -> "Couldn't connect"
                        s.kind == Kind.PROBLEM && s.check.portal -> "Sign in to Wi-Fi"
                        else -> Status.headline(s.kind)
                    },
                    center.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.headlineMediumEmphasized,
                )
                if (s.kind == Kind.PAUSED) {
                    RollingNumber(Format.duration((s.pauseUntil - s.now).coerceAtLeast(0) + 999),
                        MaterialTheme.typography.displaySmallEmphasized, center, color = tone.accent, tabular = true)
                }
                Text(failure ?: subtitle(s), center, style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                when {
                    failure != null -> FlowRow(Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                        FamilyButton("Try again", { onUseVpn(true) }, kind = ButtonKind.PRIMARY, glyph = Glyph.REFRESH)
                        FamilyButton("Dismiss", onDismissError, kind = ButtonKind.TEXT)
                    }
                    s.kind == Kind.SETUP -> FamilyButton("Import profile", onImport, center, ButtonKind.PRIMARY, Glyph.FOLDER_OPEN)
                    s.kind == Kind.PAUSED -> FamilyButton("Resume now", { onUseVpn(true) }, center, ButtonKind.PRIMARY, Glyph.PLAY_ARROW)
                    s.kind == Kind.PROBLEM && s.check.portal ->
                        FamilyButton("Pause to sign in", { onPause(5) }, center, ButtonKind.PRIMARY, Glyph.PAUSE)
                    s.kind == Kind.PROBLEM -> FamilyButton("Check again", onCheck, center, ButtonKind.PRIMARY, Glyph.REFRESH)
                    active -> PauseButton(onPause, center)
                }
            }
            if (active && s.error != null) {
                HeroCard(container = Tone.bad().paper) {
                    Text(s.error, color = Tone.bad().ink)
                    FamilyButton("Dismiss", onDismissError)
                }
            }
            if (active && s.live != null) TrafficCard(s.live, s.now, compact = true)
        }
        if (s.kind == Kind.SETUP) {
            FamilyGroup("Before you connect", listOf(
                { FamilyRow(it, "One server", "Use its IPv4 address as the WireGuard endpoint.") },
                { FamilyRow(it, "Full tunnel", "Include 0.0.0.0/0 and ::/0 in AllowedIPs.") },
                { FamilyRow(it, "Android permission", "Approve the VPN request on your first connection.") },
            ))
        } else {
            FamilyGroup(null, listOf(
                { FamilyRow(it, if (active) "Connection details" else "Data usage",
                    if (active && s.live != null) "${Format.bytes(s.live.rx + s.live.tx)} this session"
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
    Kind.PAUSED -> "Resumes at ${localTime(s.pauseUntil)}"
}

@Composable
internal fun HomeState.routeSummary(): String {
    val network = listOfNotNull(check.transport, check.latencyMs?.let { "$it\u00a0ms" })
        .joinToString(" · ").ifEmpty { null }
    val separator = if (LocalDensity.current.fontScale > 1.3f) "\n" else " · "
    return listOfNotNull(check.place, network).joinToString(separator).ifEmpty { "Server IP verified" }
}

@Composable
private fun PauseButton(onPause: (Int) -> Unit, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        FamilyButton("Pause VPN", { open = true }, glyph = Glyph.PAUSE)
        FamilyMenu(open, { open = false }, listOf("5 minutes", "15 minutes", "1 hour")) { index ->
            open = false
            onPause(listOf(5, 15, 60)[index])
        }
    }
}
