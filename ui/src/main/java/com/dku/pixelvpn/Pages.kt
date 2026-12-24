@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.dku.pixelvpn.Status.on
import ua.olex.family.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

@Composable
internal fun localTime(timestamp: Long): String {
    val context = LocalContext.current
    val use24Hour = DateFormat.is24HourFormat(context)
    return remember(context, timestamp, use24Hour) {
        DateFormat.getTimeFormat(context).format(Date(timestamp)).replace(' ', '\u00a0')
    }
}

@Composable
fun DetailsPage(s: HomeState, onBack: () -> Unit, onCheck: () -> Unit) {
    val c = s.check
    val active = s.kind.on
    val checking = s.kind == Status.Kind.CHECKING
    PageScaffold(if (active) "Connection" else "Data usage", onBack,
        onRefresh = onCheck, busy = checking, refreshEnabled = active && !checking, actions = {
            if (active && !checking) HeaderAction(Glyph.REFRESH, "Check again", onCheck)
        }) {
        if (active) {
            val tone = s.tone()
            val separator = if (LocalDensity.current.fontScale > 1.3f) "\n" else " · "
            val exit = listOfNotNull(c.place, c.exitIp).joinToString(separator)
            HeroCard(container = tone.paper) {
                Text(if (s.kind == Status.Kind.PROBLEM && c.unexpectedExit) "Unexpected exit IP" else Status.headline(s.kind),
                    style = MaterialTheme.typography.headlineSmallEmphasized, color = tone.ink)
                Text(when {
                    checking -> "Verifying your public IP and DNS"
                    s.kind == Status.Kind.STALE -> "Check the route to verify your connection"
                    c.message != null -> c.message
                    s.kind == Status.Kind.PROTECTED -> listOf("IPv4 verified", exit).filter { it.isNotEmpty() }.joinToString(separator)
                    else -> "Could not verify this route."
                }, color = tone.ink)
                if (!checking && s.bypassCount > 0) Text(exclusions(s.bypassCount),
                    style = MaterialTheme.typography.bodyMedium, color = tone.ink)
                if (!checking && c.at > 0) Text("Checked at ${localTime(c.at)}",
                    style = MaterialTheme.typography.bodyMedium, color = tone.ink)
            }
            s.live?.let { TrafficCard(it, s.now) }
            fun reading(value: String?, pending: Boolean = false) =
                if (checking || pending) "Checking…" else value ?: "Unavailable"
            FamilyGroup("Route", buildList {
                if (c.ipv4Verified && s.kind == Status.Kind.PROBLEM) {
                    add { FamilyRow(it, "IPv4 verified", exit) }
                }
                add { FamilyRow(it, "DNS", reading(c.dns?.let { ok ->
                    listOfNotNull(if (ok) "Name lookup succeeded" else "No response", c.dnsConfig).joinToString("\n")
                })) }
                add { FamilyRow(it, "IPv6", reading(c.ipv6, c.diagnosticsPending)) }
                add { FamilyRow(it, "Best of 3 · Cloudflare TCP", reading(c.latencyMs?.let { ms -> "$ms ms" }, c.diagnosticsPending)) }
                s.port?.let { port -> add { FamilyRow(it, "Fallback port", "UDP $port") } }
            })
            s.live?.let { live ->
                FamilyGroup("This session", listOf(
                    { FamilyRow(it, "Network", reading(c.transport)) },
                    { FamilyRow(it, "Downloaded", Format.bytes(live.rx)) },
                    { FamilyRow(it, "Uploaded", Format.bytes(live.tx)) },
                    { FamilyRow(it, "Last handshake", live.handshakeAt?.let { at -> Format.ago(s.now - at) } ?: "Not yet") },
                ))
            }
        }
        HeroCard {
            Text("This month", style = MaterialTheme.typography.titleMedium)
            Text(Format.bytes(s.monthBytes), style = MaterialTheme.typography.displaySmallEmphasized)
            Text("VPN downloads and uploads on this phone", style = MaterialTheme.typography.bodyMedium)
        }
        if (s.days.any { it > 0 }) DaysChart(s.days, s.now)
        else Text("Daily traffic will appear here after you use VPN.",
            Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TrafficCard(live: Vpn.Live, now: Long) {
    val cs = MaterialTheme.colorScheme
    val end = maxOf(now, live.history.lastOrNull()?.at ?: now)
    val points = remember(live.history, end) { Rates.recent(live.history, end) }
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(UiTokens.outerCorner), Surfaces.card) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Connected for", style = MaterialTheme.typography.titleMedium)
                if (live.since > 0) RollingNumber(Format.duration(now - live.since), MaterialTheme.typography.titleMedium,
                    color = cs.onSurfaceVariant, tabular = true)
            }
            val latest = points.lastOrNull()?.takeIf { end - it.at <= 5_000 }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val singleColumn = maxWidth < 280.dp * LocalDensity.current.fontScale
                if (singleColumn) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Legend("Download", latest?.down, cs.primary)
                        Legend("Upload", latest?.up, cs.tertiary, dashed = true)
                    }
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Legend("Download", latest?.down, cs.primary, Modifier.weight(1f))
                    Legend("Upload", latest?.up, cs.tertiary, Modifier.weight(1f), dashed = true)
                }
            }
            Canvas(Modifier.fillMaxWidth().height(96.dp)) {
                val peak = (points.maxOfOrNull { maxOf(it.down, it.up) } ?: 0L).coerceAtLeast(16_000L)
                val bottom = size.height - 4.dp.toPx()
                drawLine(cs.outlineVariant, Offset(0f, bottom), Offset(size.width, bottom), 1.dp.toPx())
                if (points.isEmpty()) return@Canvas
                fun trace(color: Color, dashed: Boolean = false, rate: (Rates.Sample) -> Long) {
                    fun x(p: Rates.Sample) = (size.width - 4.dp.toPx()) * (1f - (end - p.at).toFloat() / Rates.WINDOW_MS)
                    fun y(p: Rates.Sample) = bottom - rate(p).toFloat() / peak * (bottom - 4.dp.toPx())
                    val path = Path()
                    val first = points.first()
                    path.moveTo(x(first), y(first))
                    for (i in 1..points.lastIndex) {
                        val a = points[i - 1]
                        val b = points[i]
                        val mid = (x(a) + x(b)) / 2
                        path.cubicTo(mid, y(a), mid, y(b), x(b), y(b))
                    }
                    val last = points.last()
                    val dash = if (dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null
                    drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = dash))
                    drawCircle(color, 3.dp.toPx(), Offset(x(last), y(last)))
                    path.lineTo(x(last), bottom)
                    path.lineTo(x(first), bottom)
                    path.close()
                    drawPath(path, Brush.verticalGradient(listOf(color.copy(alpha = .20f), Color.Transparent)))
                }
                trace(cs.primary) { it.down }
                trace(cs.tertiary, dashed = true) { it.up }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("60 s ago", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Text("Now", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Legend(label: String, rate: Long?, ink: Color, modifier: Modifier = Modifier, dashed: Boolean = false) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(if (dashed) 2 else 1) {
                    Surface(shape = RoundedCornerShape(4.dp), color = ink, modifier = Modifier.size(if (dashed) 5.dp else 12.dp, 4.dp)) {}
                }
            }
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val style = MaterialTheme.typography.titleLarge
        if (rate == null) Text("Waiting", style = style)
        else RollingNumber(Format.rate(rate), style, color = ink, tabular = true)
    }
}

@Composable
private fun DaysChart(days: List<Long>, now: Long) {
    val cs = MaterialTheme.colorScheme
    val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
    val dates = remember(today, days.size) {
        val format = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
        days.indices.map { format.format(today.minusDays((days.lastIndex - it).toLong())) }
    }
    var picked by rememberSaveable(today, days.size) { mutableIntStateOf(days.lastIndex) }
    val peak = days.max().coerceAtLeast(1L)
    val label = dates[picked]
    val value = Format.bytes(days[picked])
    fun select(x: Float, width: Int) {
        picked = (x / width * days.size).toInt().coerceIn(0, days.lastIndex)
    }
    HeroCard(container = Surfaces.card) {
        Text("Last 30 days", style = MaterialTheme.typography.titleMedium)
        if (LocalDensity.current.fontScale > 1.3f) {
            Text(value, style = MaterialTheme.typography.headlineMediumEmphasized, color = cs.primary)
            Text(label, style = MaterialTheme.typography.titleMedium, color = cs.onSurfaceVariant)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(value, Modifier.weight(1f), style = MaterialTheme.typography.headlineMediumEmphasized, color = cs.primary)
                Text(label, style = MaterialTheme.typography.titleMedium, color = cs.onSurfaceVariant)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(120.dp)
            .pointerInput(days.size, today) { detectTapGestures { select(it.x, size.width) } }
            .pointerInput(days.size, today) {
                detectHorizontalDragGestures(onDragStart = { select(it.x, size.width) }) { change, _ ->
                    select(change.position.x, size.width)
                }
            }.semantics {
                contentDescription = "Daily traffic"
                stateDescription = "$label · $value"
                progressBarRangeInfo = ProgressBarRangeInfo(picked.toFloat(), 0f..days.lastIndex.toFloat(), (days.size - 2).coerceAtLeast(0))
                setProgress { requested ->
                    picked = kotlin.math.round(requested).toInt().coerceIn(0, days.lastIndex)
                    true
                }
            }) {
            val slot = size.width / days.size
            days.forEachIndexed { i, v ->
                val bar = slot * if (i == picked) .88f else .58f
                val h = (v.toFloat() / peak * size.height).coerceAtLeast(if (v > 0 || i == picked) 4.dp.toPx() else 1.dp.toPx())
                if (i == picked) {
                    drawRoundRect(cs.primaryContainer, Offset(i * slot + (slot - bar) / 2, 0f),
                        Size(bar, size.height), CornerRadius(bar / 2))
                }
                val color = when {
                    i == picked -> cs.primary
                    v > 0 -> cs.primary.copy(alpha = .38f)
                    else -> cs.outlineVariant
                }
                drawRoundRect(color, Offset(i * slot + (slot - bar) / 2, size.height - h), Size(bar, h), CornerRadius(bar / 2))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(dates.first(), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            Text("Today", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        }
    }
}
