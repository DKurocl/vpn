@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

// ---- Connection ----------------------------------------------------------------------------

@Composable
fun DetailsPage(s: HomeState, onBack: () -> Unit, onCheck: () -> Unit) {
    val c = s.check
    val live = s.live
    PageScaffold("Connection", onBack, actions = {
        IconButton(onClick = onCheck, enabled = s.kind != Status.Kind.OFF && c.state != Health.State.CHECKING,
            modifier = Modifier.semantics { contentDescription = "Check again" }) { AppIcon(Glyph.REFRESH) }
    }) {
        if (live != null) TrafficGraph(live)
        ListGroup("Protection") {
            item { InfoRow(it, if (c.state == Health.State.PROBLEM) Glyph.WARNING else Glyph.SHIELD, "Status", statusLine(s)) }
            item { InfoRow(it, Glyph.IP, "Public IP", c.exitIp ?: "\u2014") }
            item { InfoRow(it, Glyph.LOCATION, "Location", c.place ?: "\u2014") }
            item {
                InfoRow(it, Glyph.DNS, "DNS", when (c.dns) {
                    false -> "Not answering"
                    true -> "Answers through the VPN"
                    null -> "\u2014"
                })
            }
            item { InfoRow(it, Glyph.IPV6, "IPv6", c.ipv6 ?: "\u2014") }
            item { InfoRow(it, Glyph.LATENCY, "Latency", c.latencyMs?.let { ms -> "$ms ms" } ?: "\u2014") }
            s.port?.let { port -> item { InfoRow(it, Glyph.PORT, "Port", "$port: this network blocked the usual one") } }
        }
        if (live != null) ListGroup("This session") {
            item { InfoRow(it, if (c.transport == "Wi-Fi") Glyph.WIFI else Glyph.CELLULAR, "Network", c.transport ?: "\u2014") }
            item { InfoRow(it, Glyph.TIMER, "Connected for", Format.duration(s.now - live.since)) }
            item { InfoRow(it, Glyph.DOWN, "Downloaded", Format.bytes(live.rx)) }
            item { InfoRow(it, Glyph.UP, "Uploaded", Format.bytes(live.tx)) }
            item { InfoRow(it, Glyph.HANDSHAKE, "Last handshake", live.handshakeAt?.let { at -> Format.ago(s.now - at) } ?: "Not yet") }
        }
        ListGroup("This month") {
            item {
                Surface(color = Surfaces.card, shape = it.shape, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(Format.bytes(s.monthBytes), style = MaterialTheme.typography.headlineSmallEmphasized)
                        LinearWavyProgressIndicator(
                            progress = { (s.monthBytes.toFloat() / Usage.FREE_BYTES).coerceIn(0.002f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text("of Oracle Cloud's 10 TB free outbound data", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (s.days.any { it > 0 }) item {
                Surface(color = Surfaces.card, shape = it.shape, modifier = Modifier.fillMaxWidth()) { DaysChart(s.days) }
            }
        }
        if (c.at > 0) Text(
            "Checked at ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(c.at))}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}

private fun statusLine(s: HomeState) = when (s.kind) {
    Status.Kind.PROTECTED -> "Protected: traffic leaves through your server"
    Status.Kind.PROBLEM -> s.check.message ?: "Not verified"
    Status.Kind.CHECKING -> "Checking…"
    else -> Status.headline(s.kind)
}

/** The last minute of download (primary) and upload (tertiary), drawn as smooth lines. */
@Composable
private fun TrafficGraph(live: Vpn.Live) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(PageMotion.CARD_CORNER), color = Surfaces.card, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Legend("Down", Format.rate(live.rxRate), cs.primary)
                Legend("Up", Format.rate(live.txRate), cs.tertiary)
            }
            val points = live.history
            val peak = (points.maxOfOrNull { maxOf(it.first, it.second) } ?: 0L).coerceAtLeast(16_000L)
            Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "Traffic in the last minute" }) {
                if (points.size < 2) return@Canvas
                fun line(pick: (Pair<Long, Long>) -> Long, color: androidx.compose.ui.graphics.Color) {
                    val path = Path()
                    val step = size.width / 59f
                    val offset = (60 - points.size) * step
                    points.forEachIndexed { i, p ->
                        val x = offset + i * step
                        val y = size.height - (pick(p).toFloat() / peak) * size.height * 0.92f
                        if (i == 0) path.moveTo(x, y) else {
                            val px = offset + (i - 1) * step
                            val py = size.height - (pick(points[i - 1]).toFloat() / peak) * size.height * 0.92f
                            path.cubicTo((px + x) / 2, py, (px + x) / 2, y, x, y)
                        }
                    }
                    drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
                    val last = points.last()
                    drawCircle(color, 4.dp.toPx(), Offset(size.width, size.height - (pick(last).toFloat() / peak) * size.height * 0.92f))
                }
                line({ it.second }, cs.tertiary)
                line({ it.first }, cs.primary)
            }
        }
    }
}

/** Last 30 days as bars, today in the primary color; tap a bar to read it. */
@Composable
private fun DaysChart(days: List<Long>) {
    val cs = MaterialTheme.colorScheme
    var picked by remember { mutableIntStateOf(days.lastIndex) }
    val peak = (days.maxOrNull() ?: 0L).coerceAtLeast(1L)
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("Last 30 days", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            val label = when (val back = days.lastIndex - picked) { 0 -> "Today"; 1 -> "Yesterday"; else -> "$back days ago" }
            Text("$label · ${Format.bytes(days.getOrElse(picked) { 0 })}", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
        }
        Canvas(
            Modifier.fillMaxWidth().height(96.dp)
                .pointerInput(days.size) {
                    detectTapGestures { o -> picked = (o.x / size.width * days.size).toInt().coerceIn(0, days.lastIndex) }
                }
                .semantics { contentDescription = "Traffic per day, last 30 days" },
        ) {
            val slot = size.width / days.size
            val bar = slot * 0.62f
            days.forEachIndexed { i, v ->
                val h = (v.toFloat() / peak * size.height).coerceAtLeast(if (v > 0) 3.dp.toPx() else 1.dp.toPx())
                val color = when {
                    i == picked -> cs.primary
                    v > 0 -> cs.primary.copy(alpha = 0.38f)
                    else -> cs.outlineVariant
                }
                drawRoundRect(color, Offset(i * slot + (slot - bar) / 2, size.height - h), androidx.compose.ui.geometry.Size(bar, h),
                    androidx.compose.ui.geometry.CornerRadius(bar / 2))
            }
        }
    }
}

@Composable
private fun Legend(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = RoundedCornerShape(4.dp), color = color, modifier = Modifier.size(12.dp, 4.dp)) {}
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        RollingText(value, MaterialTheme.typography.titleSmallEmphasized)
    }
}

// ---- Settings ------------------------------------------------------------------------------

data class SettingsState(
    val allowLan: Boolean = false,
    val bypassCount: Int = 0,
    /** Always-on and "Block connections without VPN" from Android, when it can tell (tunnel up). */
    val system: Pair<Boolean, Boolean>? = null,
    val server: String? = null,
    val haptics: Boolean = true,
    val version: String = "",
    val trusted: Set<String> = emptySet(),
    /** The Wi-Fi the phone is on, when Android names it; null otherwise. */
    val wifiName: String? = null,
    /** On Wi-Fi but Android hides its name (no location access yet). */
    val wifiUnnamed: Boolean = false,
    val protectElsewhere: Boolean = false,
)

@Composable
fun SettingsPage(
    s: SettingsState, onBack: () -> Unit,
    onAllowLan: (Boolean) -> Unit = {}, onApps: () -> Unit = {},
    onAndroidVpn: () -> Unit = {}, onReplace: () -> Unit = {}, onExport: () -> Unit = {},
    onTile: () -> Unit = {}, onWidget: () -> Unit = {}, onHaptics: (Boolean) -> Unit = {}, onLog: () -> Unit = {},
    onVibrations: () -> Unit = {},
    onTrust: (String) -> Unit = {}, onUntrust: (String) -> Unit = {}, onNameWifi: () -> Unit = {},
    onProtectElsewhere: (Boolean) -> Unit = {},
) {
    PageScaffold("Settings", onBack) {
        ListGroup("Protection") {
            item {
                NavRow(it, Glyph.APPS, "Apps that skip the VPN",
                    if (s.bypassCount == 0) "None: every app goes through your server" else "${s.bypassCount} app${if (s.bypassCount == 1) "" else "s"} use your own connection",
                    onClick = onApps)
            }
            item { SwitchRow(it, Glyph.LAN, "Allow local network", "Reach your router, printer and TV while connected", s.allowLan, onChange = onAllowLan) }
        }
        ListGroup("Networks") {
            item {
                SwitchRow(it, Glyph.SHIELD_LOCK, "Protect on other networks", "Connects by itself on any network you don't trust",
                    s.protectElsewhere, onChange = onProtectElsewhere)
            }
            s.trusted.sorted().forEach { name ->
                item { NavRow(it, Glyph.WIFI, name, "Trusted: the VPN goes off here. Tap to stop trusting", onClick = { onUntrust(name) }) }
            }
            when {
                s.wifiName != null && s.wifiName !in s.trusted -> item {
                    NavRow(it, Glyph.VERIFIED, "Trust \"${s.wifiName}\"", "The VPN goes off on this Wi-Fi and back on when you leave", onClick = { onTrust(s.wifiName) })
                }
                s.wifiUnnamed -> item {
                    NavRow(it, Glyph.VERIFIED, "Trust this Wi-Fi", "Android names Wi-Fi networks only with location access", onClick = onNameWifi)
                }
                else -> {}
            }
        }
        ListGroup("Android") {
            item {
                NavRow(it, Glyph.ALWAYS_ON, "Always-on VPN", when (s.system?.first) {
                    true -> "On: Android keeps the VPN running"
                    false -> "Off: turn it on so the VPN starts by itself"
                    null -> "Keeps the VPN running, also after a restart"
                }, onClick = onAndroidVpn)
            }
            item {
                NavRow(it, Glyph.LOCK, "Block connections without VPN", when (s.system?.second) {
                    true -> "On: nothing leaves without the tunnel"
                    false -> "Off: apps can go online while the VPN reconnects"
                    null -> "Stops traffic outside the tunnel"
                }, onClick = onAndroidVpn)
            }
        }
        ListGroup("Profile") {
            item { InfoRow(it, Glyph.SERVER, "Server", s.server ?: "\u2014") }
            item { NavRow(it, Glyph.IMPORT, "Replace profile", "Import another .conf file", onClick = onReplace) }
            item { NavRow(it, Glyph.EXPORT, "Export profile", "Save the .conf file, after your fingerprint", onClick = onExport) }
        }
        ListGroup("Shortcuts") {
            item { NavRow(it, Glyph.TILE, "Add Quick Settings tile", "On and off from the notification shade", onClick = onTile) }
            item { NavRow(it, Glyph.WIDGET, "Add widget", "Status and a switch on your home screen", onClick = onWidget) }
        }
        ListGroup("App") {
            item { SwitchRow(it, Glyph.HAPTICS, "Haptics", "A tap when you switch, a pulse when protected", s.haptics, onChange = onHaptics) }
            if (s.haptics) item { NavRow(it, Glyph.TUNE, "Vibrations", "How each change feels: try and choose", onClick = onVibrations) }
            item { NavRow(it, Glyph.LOG, "Diagnostics", "What the VPN did, to copy", onClick = onLog) }
            item { InfoRow(it, Glyph.INFO, "Version", s.version) }
        }
    }
}

// ---- Apps that skip the VPN -------------------------------------------------------------------

data class AppEntry(val pkg: String, val label: String, val icon: ImageBitmap?, val suggested: Boolean)

@Composable
fun AppsPage(apps: List<AppEntry>?, selected: Set<String>, onBack: () -> Unit, onChange: (String, Boolean) -> Unit) {
    var query by remember { mutableStateOf("") }
    PageScaffold("Apps that skip the VPN", onBack) {
        Text(
            "These apps use your own connection with your Ukrainian IP, for banks and services that refuse foreign addresses. Everything else goes through your server.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        OutlinedTextField(
            query, { query = it }, singleLine = true, shape = RoundedCornerShape(28.dp),
            leadingIcon = { AppIcon(Glyph.SEARCH, color = MaterialTheme.colorScheme.onSurfaceVariant) },
            placeholder = { Text("Search apps") }, modifier = Modifier.fillMaxWidth(),
        )
        if (apps == null) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
            return@PageScaffold
        }
        val shown = apps.filter { query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true) }
        val chosen = shown.filter { it.pkg in selected }
        val suggested = shown.filter { it.suggested && it.pkg !in selected }
        val rest = shown.filter { !it.suggested && it.pkg !in selected }
        if (chosen.isNotEmpty()) ListGroup("Skipping the VPN") { chosen.forEach { a -> item { AppRow(it, a, true, onChange) } } }
        if (suggested.isNotEmpty()) ListGroup("Ukrainian apps on this phone") { suggested.forEach { a -> item { AppRow(it, a, false, onChange) } } }
        if (rest.isNotEmpty()) ListGroup("All apps") { rest.forEach { a -> item { AppRow(it, a, false, onChange) } } }
    }
}

@Composable
private fun AppRow(shape: ListItemShapes, app: AppEntry, checked: Boolean, onChange: (String, Boolean) -> Unit) {
    SegmentedListItem(
        checked = checked, onCheckedChange = { onChange(app.pkg, it) }, shapes = shape,
        colors = ListItemDefaults.segmentedColors(containerColor = Surfaces.card),
        leadingContent = {
            if (app.icon != null) Image(app.icon, null, Modifier.size(36.dp)) else AppIcon(Glyph.APPS)
        },
        supportingContent = { Text(app.pkg, maxLines = 1) },
        trailingContent = { Checkbox(checked = checked, onCheckedChange = null) },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(app.label, maxLines = 1) }
}

// ---- Diagnostics --------------------------------------------------------------------------------

@Composable
fun LogPage(lines: List<String>, onBack: () -> Unit, onCopy: () -> Unit, onClear: () -> Unit) {
    PageScaffold("Diagnostics", onBack, actions = {
        IconButton(onClick = onCopy, modifier = Modifier.semantics { contentDescription = "Copy" }) { AppIcon(Glyph.COPY) }
        IconButton(onClick = onClear, modifier = Modifier.semantics { contentDescription = "Clear" }) { AppIcon(Glyph.REFRESH) }
    }) {
        Surface(shape = RoundedCornerShape(PageMotion.CARD_CORNER), color = Surfaces.card, modifier = Modifier.fillMaxWidth()) {
            Text(
                if (lines.isEmpty()) "Nothing yet. Connect, and what the VPN does shows here." else lines.joinToString("\n"),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.padding(20.dp),
            )
        }
    }
}

// ---- Vibrations -----------------------------------------------------------------------------

/**
 * The haptics lab: every cue with its three takes. Tapping a take plays it and makes it the one
 * used everywhere. [shaped] says whether this phone plays the shaped (envelope) versions.
 */
@Composable
fun VibrationsContent(chosen: Map<Haptics.Cue, Int>, shaped: Boolean, onBack: () -> Unit = {}, onTry: (Haptics.Cue, Int) -> Unit = { _, _ -> }) {
    val cs = MaterialTheme.colorScheme
    PageScaffold("Vibrations", onBack) {
        Text(
            if (shaped) "Shaped for this phone's vibration motor. Tap a take to feel it; the last one you tap is used."
            else "Tap a take to feel it; the last one you tap is used.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp),
        )
        Haptics.Cue.entries.forEach { cue ->
            ListGroup(cue.title) {
                item { shape ->
                    Surface(shape = shape.shape, color = Surfaces.card, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(cue.meaning, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                            val takes = Haptics.takes.getValue(cue)
                            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                                takes.forEachIndexed { i, take ->
                                    ToggleButton(
                                        checked = chosen[cue] == i, onCheckedChange = { onTry(cue, i) },
                                        shapes = when (i) {
                                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                            takes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                        },
                                        colors = ToggleButtonDefaults.colors(containerColor = cs.surfaceContainerHighest),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier.weight(1f).semantics { role = Role.RadioButton; selected = chosen[cue] == i },
                                    ) { Text(take.name, maxLines = 1, style = MaterialTheme.typography.labelLarge) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
