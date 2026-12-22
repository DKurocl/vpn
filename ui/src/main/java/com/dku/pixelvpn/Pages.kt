@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.dku.pixelvpn.Status.on
import ua.olex.family.*
import java.text.DateFormat
import java.util.Date

@Composable
fun DetailsPage(s: HomeState, onBack: () -> Unit, onCheck: () -> Unit) {
    val c = s.check
    val active = s.kind.on
    val checking = s.kind == Status.Kind.CHECKING
    PageScaffold(if (active) "Connection" else "Data usage", onBack, actions = {
        if (active && !checking) HeaderAction(Glyph.REFRESH, "Check again", onCheck)
    }) {
        if (active) {
            val tone = s.tone()
            HeroCard(container = tone.paper) {
                Text(Status.headline(s.kind),
                    style = MaterialTheme.typography.headlineSmallEmphasized, color = tone.ink)
                Text(when {
                    checking -> "Verifying your public IP and DNS"
                    c.message != null -> c.message
                    s.kind == Status.Kind.PROTECTED -> s.routeSummary()
                    else -> "Could not verify this route."
                }, color = tone.ink)
                if (!checking && c.at > 0) Text("Checked at ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(c.at))}",
                    style = MaterialTheme.typography.bodyMedium, color = tone.ink)
            }
            val pending = if (checking) "Checking…" else "Unavailable"
            fun reading(value: String?) = if (checking) pending else value ?: pending
            FamilyGroup("Route", buildList {
                add { FamilyRow(it, "Public IP", reading(c.exitIp)) }
                add { FamilyRow(it, "Location", reading(c.place)) }
                add { FamilyRow(it, "DNS", reading(c.dns?.let { ok -> if (ok) "Responding through VPN" else "No response" })) }
                add { FamilyRow(it, "IPv6", reading(c.ipv6)) }
                add { FamilyRow(it, "Latency", reading(c.latencyMs?.let { ms -> "$ms ms" })) }
                s.port?.let { port -> add { FamilyRow(it, "Fallback port", "UDP $port") } }
            })
            s.live?.let { live ->
                TrafficCard(live, s.now)
                FamilyGroup("This session", listOf(
                    { FamilyRow(it, "Network", c.transport ?: "Unknown") },
                    { FamilyRow(it, "Connected for", Format.duration(s.now - live.since)) },
                    { FamilyRow(it, "Downloaded", Format.bytes(live.rx)) },
                    { FamilyRow(it, "Uploaded", Format.bytes(live.tx)) },
                    { FamilyRow(it, "Last handshake", live.handshakeAt?.let { at -> Format.ago(s.now - at) } ?: "Not yet") },
                ))
            }
        }
        HeroCard(container = Surfaces.card) {
            Text("This month", style = MaterialTheme.typography.titleMedium)
            Text(Format.bytes(s.monthBytes), style = MaterialTheme.typography.headlineMediumEmphasized)
            LinearProgressIndicator(progress = { (s.monthBytes.toFloat() / Usage.FREE_BYTES).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth())
            Text("Traffic on this phone compared with 10 TB. Includes downloads and uploads.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (s.days.any { it > 0 }) DaysChart(s.days)
    }
}

@Composable
internal fun TrafficCard(live: Vpn.Live, now: Long, onDetails: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    val end = maxOf(now, live.history.lastOrNull()?.at ?: now)
    val points = remember(live.history, end) { Rates.recent(live.history, end) }
    val modifier = if (onDetails == null) Modifier else Modifier.cardPress().then(
        Modifier.semantics { onClick("Connection details", null) })
    val body: @Composable () -> Unit = {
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
                        Legend("Upload", latest?.up, cs.tertiary)
                    }
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Legend("Download", latest?.down, cs.primary, Modifier.weight(1f))
                    Legend("Upload", latest?.up, cs.tertiary, Modifier.weight(1f))
                }
            }
            Canvas(Modifier.fillMaxWidth().height(64.dp)) {
                val peak = (points.maxOfOrNull { maxOf(it.down, it.up) } ?: 0L).coerceAtLeast(16_000L)
                val bottom = size.height - 4.dp.toPx()
                drawLine(cs.outlineVariant, Offset(0f, bottom), Offset(size.width, bottom), 1.dp.toPx())
                if (points.isEmpty()) return@Canvas
                fun trace(color: Color, rate: (Rates.Sample) -> Long) {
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
                    drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                    drawCircle(color, 3.dp.toPx(), Offset(x(last), y(last)))
                    path.lineTo(x(last), bottom)
                    path.lineTo(x(first), bottom)
                    path.close()
                    drawPath(path, Brush.verticalGradient(listOf(color.copy(alpha = .20f), Color.Transparent)))
                }
                trace(cs.primary) { it.down }
                trace(cs.tertiary) { it.up }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("60 s ago", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Text("Now", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
        }
    }
    val shape = RoundedCornerShape(UiTokens.outerCorner)
    if (onDetails == null) Surface(Modifier.fillMaxWidth(), shape, Surfaces.card, content = body)
    else Surface(onClick = onDetails, modifier = modifier.fillMaxWidth(), shape = shape, color = Surfaces.card, content = body)
}

@Composable
private fun Legend(label: String, rate: Long?, ink: Color, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Surface(shape = RoundedCornerShape(4.dp), color = ink, modifier = Modifier.size(12.dp, 4.dp)) {}
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val style = MaterialTheme.typography.titleLarge
        if (rate == null) Text("Waiting", style = style)
        else RollingNumber(Format.rate(rate), style, color = ink, tabular = true)
    }
}

@Composable
private fun DaysChart(days: List<Long>) {
    val cs = MaterialTheme.colorScheme
    var picked by rememberSaveable(days.size) { mutableIntStateOf(days.lastIndex) }
    val peak = days.max().coerceAtLeast(1L)
    val label = when (val back = days.lastIndex - picked) { 0 -> "Today"; 1 -> "Yesterday"; else -> "$back days ago" }
    val value = "$label · ${Format.bytes(days[picked])}"
    HeroCard(container = Surfaces.card) {
        Text("Last 30 days", style = MaterialTheme.typography.titleMedium)
        Text(value, style = MaterialTheme.typography.bodyLarge)
        Canvas(Modifier.fillMaxWidth().height(112.dp)
            .pointerInput(days.size) {
                detectTapGestures { o -> picked = (o.x / size.width * days.size).toInt().coerceIn(0, days.lastIndex) }
            }.semantics {
                contentDescription = "Daily traffic"
                stateDescription = value
                progressBarRangeInfo = ProgressBarRangeInfo(picked.toFloat(), 0f..days.lastIndex.toFloat(), days.size - 2)
                setProgress { requested ->
                    picked = kotlin.math.round(requested).toInt().coerceIn(0, days.lastIndex)
                    true
                }
            }) {
            val slot = size.width / days.size
            val bar = slot * .62f
            days.forEachIndexed { i, v ->
                val h = (v.toFloat() / peak * size.height).coerceAtLeast(if (v > 0) 3.dp.toPx() else 1.dp.toPx())
                val color = when {
                    i == picked -> cs.primary
                    v > 0 -> cs.primary.copy(alpha = .38f)
                    else -> cs.outlineVariant
                }
                drawRoundRect(color, Offset(i * slot + (slot - bar) / 2, size.height - h), Size(bar, h), CornerRadius(bar / 2))
            }
        }
    }
}
