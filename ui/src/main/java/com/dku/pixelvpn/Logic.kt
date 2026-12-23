package com.dku.pixelvpn

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/*
 * The app's decisions as plain functions on plain data: unit-tested without Android or WireGuard.
 */

/** What import looks at in a WireGuard profile. */
data class ProfileShape(
    val peers: Int,
    val allowedIps: List<String>,
    val endpointHost: String?,
    val perAppRules: Int,
)

object ProfileRules {
    private val IPV4 = Regex("""^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$""")

    fun isIpv4(host: String) = IPV4.matches(host)

    /** Null when the profile is usable; otherwise what to fix, in one sentence. */
    fun problem(p: ProfileShape): String? = when {
        p.peers != 1 -> "The profile needs exactly one server ([Peer])."
        p.endpointHost == null -> "The profile has no server address (Endpoint)."
        // The connection check compares the exit IP with this address.
        !isIpv4(p.endpointHost) -> "Use the server's IPv4 address as Endpoint, not a name."
        "0.0.0.0/0" !in p.allowedIps -> "The profile must send all IPv4 traffic to the server (AllowedIPs 0.0.0.0/0)."
        p.allowedIps.none { ':' in it && it.endsWith("/0") } -> "The profile must also take IPv6 (AllowedIPs ::/0), so nothing leaks."
        p.perAppRules > 0 -> "Remove the per-app lines from the profile; choose apps in VPN settings instead."
        else -> null
    }
}

object Routes {
    /**
     * 0.0.0.0/0 without the private ranges (10/8, 172.16/12, 192.168/16) and multicast (224/3):
     * the set WireGuard's own app uses for "Exclude private IPs".
     */
    val PUBLIC_V4 = listOf(
        "0.0.0.0/5", "8.0.0.0/7", "11.0.0.0/8", "12.0.0.0/6", "16.0.0.0/4", "32.0.0.0/3", "64.0.0.0/2",
        "128.0.0.0/3", "160.0.0.0/5", "168.0.0.0/6", "172.0.0.0/12", "172.32.0.0/11", "172.64.0.0/10",
        "172.128.0.0/9", "173.0.0.0/8", "174.0.0.0/7", "176.0.0.0/4", "192.0.0.0/9", "192.128.0.0/11",
        "192.160.0.0/13", "192.169.0.0/16", "192.170.0.0/15", "192.172.0.0/14", "192.176.0.0/12",
        "192.192.0.0/10", "193.0.0.0/8", "194.0.0.0/7", "196.0.0.0/6", "200.0.0.0/5", "208.0.0.0/4",
    )

    private fun privateV4(ip: String): Boolean {
        val p = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        return p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168)
    }

    /**
     * The peer's routes with "Allow local network": everything stays in the tunnel except the
     * home network. DNS servers on a private address (the server's own resolver) stay routed.
     */
    fun allowed(routes: List<String>, allowLan: Boolean, dns: List<String>): List<String> {
        if (!allowLan || "0.0.0.0/0" !in routes) return routes
        val keep = dns.filter { ProfileRules.isIpv4(it) && privateV4(it) }.map { "$it/32" }
        return routes.filter { it != "0.0.0.0/0" } + PUBLIC_V4 + keep
    }
}

/** Bytes per second between two readings of WireGuard's counters. */
object Rates {
    data class Reading(val rx: Long, val tx: Long, val at: Long)
    data class Sample(val down: Long, val up: Long, val at: Long)

    const val WINDOW_MS = 60_000L

    // Samples are 1 s apart in the foreground and 30 s apart in the background.
    fun recent(history: List<Sample>, now: Long) = history.filter { now - it.at in 0..WINDOW_MS }

    /** Per-second rates; counters that went backwards (a new session) count from zero. */
    fun between(a: Reading?, b: Reading): Pair<Long, Long> {
        if (a == null || b.at <= a.at) return 0L to 0L
        val seconds = (b.at - a.at) / 1000.0
        val rx = if (b.rx >= a.rx) b.rx - a.rx else b.rx
        val tx = if (b.tx >= a.tx) b.tx - a.tx else b.tx
        return (rx / seconds).toLong() to (tx / seconds).toLong()
    }

    /** New bytes since [a], for the monthly total. */
    fun added(a: Reading?, b: Reading): Long {
        if (a == null) return b.rx + b.tx
        val rx = if (b.rx >= a.rx) b.rx - a.rx else b.rx
        val tx = if (b.tx >= a.tx) b.tx - a.tx else b.tx
        return rx + tx
    }
}

object Usage {
    /** Oracle Cloud's free outbound data per month (10 TB). */
    const val FREE_BYTES = 10_000_000_000_000L

    fun monthKey(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val d = Instant.ofEpochMilli(epochMs).atZone(zone)
        return "%04d%02d".format(Locale.ROOT, d.year, d.monthValue)
    }

    fun dayKey(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val d = Instant.ofEpochMilli(epochMs).atZone(zone)
        return "%04d%02d%02d".format(Locale.ROOT, d.year, d.monthValue, d.dayOfMonth)
    }

    /** The last [n] days' keys, oldest first, today last. */
    fun lastDays(now: Long, n: Int, zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return (n - 1 downTo 0).map { back ->
            val d = today.minusDays(back.toLong())
            "%04d%02d%02d".format(Locale.ROOT, d.year, d.monthValue, d.dayOfMonth)
        }
    }
}

/**
 * When to rebuild a tunnel that looks stuck. WireGuard roams between networks by itself; this only
 * steps in when packets go out for a minute and nothing comes back, the last handshake is old, and
 * a usable network exists, at most once every ten minutes.
 */
object Watchdog {
    fun shouldRestart(
        now: Long, lastTxAt: Long?, lastRxAt: Long?, handshakeAt: Long?, upSince: Long,
        networkUsable: () -> Boolean, lastRestartAt: Long?,
    ): Boolean {
        if (now - upSince < 90_000) return false
        if (lastRestartAt != null && now - lastRestartAt < 10 * 60_000) return false
        val sending = lastTxAt != null && now - lastTxAt < 30_000
        val silent = lastRxAt == null || (lastTxAt ?: 0) - lastRxAt > 60_000
        val stale = handshakeAt == null || now - handshakeAt > 180_000
        return sending && silent && stale && networkUsable()
    }
}

object Format {
    private val units = listOf("B", "KB", "MB", "GB", "TB")

    /** 0 B, 512 B, 1.4 KB, 23 MB, 1.2 GB: two significant digits at most, like Android settings. */
    fun bytes(n: Long): String {
        var v = n.toDouble()
        var u = 0
        while (v >= 1000 && u < units.lastIndex) { v /= 1000; u++ }
        val num = if (u == 0 || v >= 10) "%.0f".format(Locale.ROOT, v) else "%.1f".format(Locale.ROOT, v)
        return "$num ${units[u]}"
    }

    fun rate(bytesPerSecond: Long) = bytes(bytesPerSecond) + "/s"

    /** 0:42, 12:05, 1:02:33. */
    fun duration(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60)
        else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
    }

    /** "just now", "40 s ago", "3 min ago". */
    fun ago(ms: Long): String = when {
        ms < 5_000 -> "just now"
        ms < 60_000 -> "${ms / 1000} s ago"
        ms < 3_600_000 -> "${ms / 60_000} min ago"
        else -> "${ms / 3_600_000} h ago"
    }
}

/** Countries a Cloudflare trace reports (loc=), the ones this server can plausibly be in. */
object Places {
    private val names = mapOf(
        "DE" to "Germany", "NL" to "Netherlands", "FR" to "France", "GB" to "United Kingdom", "PL" to "Poland",
        "UA" to "Ukraine", "US" to "United States", "CH" to "Switzerland", "SE" to "Sweden", "FI" to "Finland",
        "AT" to "Austria", "IT" to "Italy", "ES" to "Spain", "JP" to "Japan", "SG" to "Singapore", "CA" to "Canada",
    )
    /** Cloudflare's airport codes for the data centre that answered (colo=). */
    private val cities = mapOf(
        "FRA" to "Frankfurt", "AMS" to "Amsterdam", "CDG" to "Paris", "LHR" to "London", "WAW" to "Warsaw",
        "KBP" to "Kyiv", "MUC" to "Munich", "DUS" to "Düsseldorf", "HAM" to "Hamburg", "BER" to "Berlin",
        "ZRH" to "Zurich", "VIE" to "Vienna", "ARN" to "Stockholm", "HEL" to "Helsinki", "MAD" to "Madrid",
        "MXP" to "Milan", "NRT" to "Tokyo", "SIN" to "Singapore", "IAD" to "Ashburn", "YYZ" to "Toronto",
    )

    fun describe(country: String?, colo: String?): String? {
        val city = colo?.let { cities[it.uppercase()] }
        val land = country?.let { names[it.uppercase()] ?: it.uppercase() }
        return when {
            city != null && land != null -> "$city, $land"
            else -> land ?: city
        }
    }

    fun city(colo: String?) = colo?.let { cities[it.uppercase()] }
}

/** Apps likely to want a Ukrainian IP: well-known ones, and Ukrainian package names. */
object BypassHints {
    private val KNOWN = setOf("com.ftband.mono", "ua.privatbank.ap24", "ua.gov.diia.app")

    fun ukrainian(pkg: String) = pkg in KNOWN || pkg.startsWith("ua.") || ".ua." in pkg
}

/**
 * Ports to try when a network blocks the profile's own one: the same server, then UDP 443 (what
 * HTTPS/QUIC uses, almost never blocked) and 53 (DNS). The server forwards both to WireGuard
 * (server/alt-ports.sh).
 */
object Ports {
    val FALLBACKS = listOf(443, 53)

    fun ladder(profilePort: Int) = (listOf(profilePort) + FALLBACKS).distinct()

    /** The port to try after [current], or null when every one has been tried. */
    fun next(profilePort: Int, current: Int): Int? {
        val l = ladder(profilePort)
        val i = l.indexOf(current)
        return if (i < 0) l.first() else l.getOrNull(i + 1)
    }
}
