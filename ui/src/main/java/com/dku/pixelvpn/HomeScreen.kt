@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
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
    val offByRule: Boolean = false,
    val lockdown: Boolean = false,
    val unreadableProfile: Boolean = false,
)

@Composable
internal fun HomeState.tone(): StatusColors {
    val cs = MaterialTheme.colorScheme
    return when {
        error != null && kind == Kind.OFF -> Tone.bad()
        kind == Kind.PROTECTED -> Tone.good()
        kind == Kind.PAUSED || (kind == Kind.PROBLEM && !check.unexpectedExit) -> Tone.warn()
        kind == Kind.PROBLEM -> Tone.bad()
        else -> StatusColors(cs.primaryContainer, cs.onPrimaryContainer, cs.primary, cs.onPrimary)
    }
}

@Composable
fun HomeScreen(
    s: HomeState,
    onUseVpn: (Boolean) -> Unit = {}, onStayOff: () -> Unit = { onUseVpn(false) }, onImport: () -> Unit = {}, onSettings: () -> Unit = {},
    onDetails: () -> Unit = {}, onDismissError: () -> Unit = {},
    onPause: (Int) -> Unit = {}, onCheck: () -> Unit = {},
    onApps: () -> Unit = {}, onNetworks: () -> Unit = {},
    opening: State<Float>? = null,
) {
    val active = s.kind.on
    val retryCheck = s.kind == Kind.PROBLEM && !s.check.portal && !s.check.unexpectedExit
    PageScaffold("VPN", null, actions = { HeaderAction(Glyph.SETTINGS, "Settings", onSettings) },
        onRefresh = onCheck, busy = s.kind == Kind.CHECKING, refreshEnabled = active && s.kind != Kind.CHECKING) {
        val tone = s.tone()
        val failure = s.error.takeIf { s.kind == Kind.OFF }
        val headline = when {
            failure != null -> "Couldn't connect"
            s.kind == Kind.SETUP && s.unreadableProfile -> "Can't open profile"
            s.kind == Kind.PROBLEM && s.check.portal -> "Sign in to Wi-Fi"
            s.kind == Kind.PROBLEM && s.check.unexpectedExit -> "Unexpected exit IP"
            else -> Status.headline(s.kind)
        }
        val extra = if (LocalDensity.current.fontScale > 1.3f) 0.dp
            else ((LocalWindowInfo.current.containerDpSize.height - 720.dp) / 5).coerceIn(0.dp, 48.dp)
        Column(Modifier.fillMaxWidth().animatePanelSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp + extra, bottom = 4.dp + extra / 2),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RouteButton(s.kind, tone, headline, retry = failure != null, retryCheck = retryCheck, opening = opening,
                    rechecking = s.check.rechecking) {
                    when (s.kind) {
                        Kind.SETUP -> onImport()
                        Kind.OFF, Kind.PAUSED -> onUseVpn(true)
                        Kind.LOADING, Kind.DISCONNECTING, Kind.PAUSING -> Unit
                        Kind.PROBLEM -> if (retryCheck) onCheck() else onUseVpn(false)
                        Kind.CONNECTING, Kind.CHECKING, Kind.PROTECTED, Kind.STALE -> onUseVpn(false)
                    }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
                    val style = MaterialTheme.typography.headlineMediumEmphasized
                    Text(headline, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center, style = style)
                    if (s.kind == Kind.PAUSED) {
                        RollingNumber(Format.duration((s.pauseUntil - s.now).coerceAtLeast(0) + 999),
                            style, color = tone.accent, tabular = true)
                    }
                }
                FlowRow(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(failure ?: subtitle(s), style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    if (s.kind == Kind.PAUSED) FamilyButton("Stay off", onStayOff, kind = ButtonKind.TEXT)
                }
                when {
                    failure != null -> FamilyButton("Dismiss", onDismissError, kind = ButtonKind.TEXT)
                    s.kind == Kind.PROBLEM && s.check.portal && !s.lockdown ->
                        FamilyButton("Pause to sign in", { onPause(5) }, kind = ButtonKind.PRIMARY, glyph = Glyph.PAUSE)
                    retryCheck -> FamilyButton("Disconnect", { onUseVpn(false) }, kind = ButtonKind.TEXT)
                    s.kind == Kind.PROBLEM || s.kind == Kind.STALE -> FamilyButton("Check again", onCheck, kind = ButtonKind.PRIMARY, glyph = Glyph.REFRESH)
                }
            }
            if (active && s.error != null) {
                HeroCard(container = Tone.bad().paper) {
                    Text(s.error, color = Tone.bad().ink)
                    FamilyButton("Dismiss", onDismissError)
                }
            }
            if (s.kind == Kind.SETUP) ProfileHelp()
            else ConnectionSummary(s, onDetails, onPause)
        }
        if (s.kind != Kind.SETUP) {
            FamilyGroup(null, listOf(
                { FamilyRow(it, "App exclusions", exclusions(s.bypassCount),
                    leading = { EntryIcon(Glyph.APPS) }, onClick = onApps) },
                { FamilyRow(it, "Network rules", networkSummary(s.trustedCount, s.protectElsewhere, s.allowLan),
                    leading = { EntryIcon(Glyph.WIFI) }, onClick = onNetworks) },
            ))
        }
    }
}

@Composable
private fun ProfileHelp() {
    var expanded by rememberSaveable { mutableStateOf(false) }
    FamilyGroup(null, buildList {
        add { place ->
            FamilyRow(place, "Profile requirements", null,
                Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
                leading = { EntryIcon(Glyph.INFO) },
                trailing = { Symbol(if (expanded) Glyph.EXPAND_LESS else Glyph.EXPAND_MORE) }) { expanded = !expanded }
        }
        if (expanded) {
            add { FamilyRow(it, "One server", "Use its IPv4 address as the WireGuard endpoint.") }
            add { FamilyRow(it, "Full tunnel", "Include 0.0.0.0/0 and ::/0 in AllowedIPs.") }
            add { FamilyRow(it, "DNS", "Set DNS in the profile so VPN can check the assigned servers.") }
            add { FamilyRow(it, "Android permission", "Approve the VPN request on your first connection.") }
        }
    })
}

@Composable
private fun ConnectionSummary(s: HomeState, details: () -> Unit, pause: (Int) -> Unit) {
    val active = s.kind.on
    val cs = MaterialTheme.colorScheme
    val live = s.live.takeIf { active }
    val latest = live?.history?.lastOrNull()?.takeIf { s.now - it.at <= 5_000 }
    Surface(onClick = details, modifier = Modifier.fillMaxWidth().testTag("vpn-summary"),
        shape = RoundedCornerShape(UiTokens.outerCorner), color = Surfaces.card) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f).heightIn(min = 52.dp),
                    verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (active) "Connection" else "Data usage", Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.titleMediumEmphasized)
                        Symbol(Glyph.CHEVRON_RIGHT, size = 20.dp, color = cs.onSurfaceVariant)
                    }
                    if (live != null && live.since > 0) {
                        RollingNumber(Format.duration(s.now - live.since), MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant, tabular = true)
                    }
                }
                if ((active && !s.check.portal && !s.lockdown) || s.kind == Kind.PAUSING) {
                    PauseButton(s.kind == Kind.PAUSING, pause)
                }
            }
            val values = if (active) listOf(
                "Download" to (latest?.let { Format.rate(it.down) } ?: "Waiting"),
                "Upload" to (latest?.let { Format.rate(it.up) } ?: "Waiting"),
            ) else listOfNotNull("This month" to Format.bytes(s.monthBytes),
                s.days.lastOrNull()?.let { "Today" to Format.bytes(it) })
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stack = maxWidth < 260.dp * LocalDensity.current.fontScale
                FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (stack) 1 else 2,
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    values.forEachIndexed { index, (label, value) ->
                        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                            val color = if (index == 0) cs.primary else cs.tertiary
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (active) Symbol(if (index == 0) Glyph.ARROW_DOWNWARD else Glyph.ARROW_UPWARD,
                                    size = 16.dp, color = color)
                                Text(label, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                            }
                            if (active && latest != null) {
                                RollingNumber(value, MaterialTheme.typography.titleLarge, color = color, tabular = true)
                            } else Text(value, style = MaterialTheme.typography.titleLarge, color = color)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun subtitle(s: HomeState): String = when (s.kind) {
    Kind.LOADING -> "Reading VPN settings"
    Kind.SETUP -> if (s.unreadableProfile) "Your saved profile is still on this phone. Unlock to replace it."
        else "Choose a WireGuard .conf file. Your profile stays encrypted on this phone."
    Kind.OFF -> if (s.offByRule) "VPN turned off on trusted Wi-Fi" else "Connect to your WireGuard server"
    Kind.CONNECTING -> "Reaching your WireGuard server"
    Kind.DISCONNECTING, Kind.PAUSING -> "Closing the tunnel"
    Kind.CHECKING -> "Verifying your public IP and DNS"
    Kind.PROTECTED -> listOfNotNull(s.check.place, s.check.transport, when (s.bypassCount) {
        0 -> null
        1 -> "1 exclusion"
        else -> "${s.bypassCount} exclusions"
    }).joinToString(" · ").ifEmpty { "Server IP verified" }
    Kind.STALE -> "Check the route to verify your connection"
    Kind.PROBLEM -> if (s.check.portal && s.lockdown) "Android blocks connections without VPN. Check your VPN settings to sign in."
        else if (s.check.portal) "Pause for 5 minutes to open the sign-in page. VPN resumes automatically."
        else s.check.message ?: "Your route could not be verified."
    Kind.PAUSED -> "Resumes at ${localTime(s.pauseUntil)}"
}

@Composable
private fun PauseButton(pausing: Boolean, onPause: (Int) -> Unit) {
    var open by remember(pausing) { mutableStateOf(false) }
    BoxWithConstraints {
        val scale = LocalDensity.current.fontScale
        val size = 128.dp * scale.coerceAtLeast(1f)
        if (maxWidth >= size + 140.dp * scale) {
            FamilyButton("Pause", { open = true }, Modifier.width(size).testTag("vpn-pause"),
                kind = ButtonKind.TONAL, glyph = Glyph.PAUSE, enabled = !pausing)
        } else if (pausing) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { EntryIcon(Glyph.PAUSE) }
        } else {
            HeaderAction(Glyph.PAUSE, "Pause VPN", { open = true }, filled = true)
        }
        FamilyMenu(open, { open = false }, listOf("5 minutes", "15 minutes", "1 hour")) { index ->
            open = false
            onPause(listOf(5, 15, 60)[index])
        }
    }
}
