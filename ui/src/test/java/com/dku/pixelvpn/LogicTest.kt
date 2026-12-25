package com.dku.pixelvpn

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class LogicTest {
    private val good = ProfileShape(1, listOf("0.0.0.0/0", "::/0"), "141.147.10.20", 0)

    @Test fun aFullTunnelToAnIpv4ServerIsAccepted() = assertNull(ProfileRules.problem(good))

    @Test fun profilesThatWouldLeakOrCannotBeCheckedAreRefused() {
        assertNotNull(ProfileRules.problem(good.copy(peers = 2)))
        assertNotNull(ProfileRules.problem(good.copy(endpointHost = null)))
        assertNotNull(ProfileRules.problem(good.copy(endpointHost = "vpn.example.com")))
        assertNotNull(ProfileRules.problem(good.copy(allowedIps = listOf("10.0.0.0/8", "::/0"))))
        assertNotNull(ProfileRules.problem(good.copy(allowedIps = listOf("0.0.0.0/0"))))
        assertNotNull(ProfileRules.problem(good.copy(perAppRules = 1)))
    }

    @Test fun onlyRechecksKeepTheRouteAndClearPreviousEvidence() {
        assertFalse(Health.Check().checking().rechecking)
        val verified = Health.Check(Health.State.PROTECTED, exitIp = "192.0.2.1", dns = true)
        val checking = verified.checking().checking()
        assertTrue(checking.rechecking)
        assertNull(checking.exitIp)
        assertNull(checking.dns)
        assertFalse(checking.ipv4Verified)
    }

    @Test fun verifyDnsAndIpv6RoutesIndependentlyFromTheExit() {
        val exit = Health.Check(Health.State.PROTECTED, exitIp = "192.0.2.1", dns = true)
        val expected = setOf(java.net.InetAddress.getByName("10.0.0.1"))
        val link = Health.Link(expected, privateDns = true, ipv6Route = true)
        val verified = Health.checkLink(exit, expected, link)
        assertEquals(Health.State.PROTECTED, verified.state)
        assertTrue(verified.dnsConfig!!.contains("Private DNS active"))
        for (incomplete in listOf(Health.checkLink(exit, emptySet(), link),
            Health.checkLink(exit, expected, link.copy(dns = emptySet())), Health.checkLink(exit, expected, null),
            Health.checkLink(exit, expected, link.copy(ipv6Route = false)))) {
            assertEquals(Health.State.PROBLEM, incomplete.state)
            assertTrue(incomplete.ipv4Verified)
            assertFalse(incomplete.unexpectedExit)
            assertNotNull(incomplete.message)
        }
        val mismatch = Health.Check(Health.State.PROBLEM, exitIp = "192.0.2.2", message = "Wrong exit")
        assertEquals("Wrong exit", Health.checkLink(mismatch, emptySet(), link).message)
    }

    @Test fun requireAnActualIpv6ExitInTheTrace() {
        assertEquals("2001:db8::1", Health.ipv6Exit("ip=2001:db8::1\nloc=GB"))
        for (body in listOf(null, "OK", "ip=192.0.2.1", "ip=example.com", "ip=:::",
            "ip=::1\nip=::2")) assertNull(Health.ipv6Exit(body))
    }

    @Test fun ipv4LiteralsOnly() {
        assertTrue(ProfileRules.isIpv4("1.2.3.4"))
        assertFalse(ProfileRules.isIpv4("256.1.1.1"))
        assertFalse(ProfileRules.isIpv4("01.2.3.4"))
        assertFalse(ProfileRules.isIpv4("example.com"))
    }

    @Test fun localNetworkReplacesTheDefaultRouteWithPublicRanges() {
        val routes = Routes.allowed(listOf("0.0.0.0/0", "::/0"), allowLan = true, dns = listOf("10.8.0.1", "1.1.1.1"))
        assertFalse("0.0.0.0/0" in routes)
        assertTrue("::/0" in routes)
        assertTrue(Routes.PUBLIC_V4.all { it in routes })
        // The server's own resolver on a private address stays reachable through the tunnel.
        assertTrue("10.8.0.1/32" in routes)
        assertFalse("1.1.1.1/32" in routes)
    }

    @Test fun withoutLocalNetworkRoutesAreUntouched() =
        assertEquals(listOf("0.0.0.0/0", "::/0"), Routes.allowed(listOf("0.0.0.0/0", "::/0"), allowLan = false, dns = emptyList()))

    @Test fun publicRangesSkipExactlyThePrivateNetworks() {
        fun covered(ip: String): Boolean {
            val v = ip.split('.').fold(0L) { a, p -> a * 256 + p.toLong() }
            return Routes.PUBLIC_V4.any { cidr ->
                val (base, bits) = cidr.split('/')
                val b = base.split('.').fold(0L) { a, p -> a * 256 + p.toLong() }
                val mask = if (bits.toInt() == 0) 0L else (0xFFFFFFFFL shl (32 - bits.toInt())) and 0xFFFFFFFFL
                (v and mask) == (b and mask)
            }
        }
        listOf("10.0.0.1", "172.16.5.4", "172.31.255.255", "192.168.1.1").forEach { assertFalse(it, covered(it)) }
        listOf("1.1.1.1", "8.8.8.8", "172.15.0.1", "172.32.0.1", "192.167.1.1", "141.147.10.20").forEach { assertTrue(it, covered(it)) }
    }

    @Test fun graphUsesElapsedTimeAcrossBackgroundSampling() {
        val samples = listOf(0L, 30_000L, 60_000L, 61_000L).map { Rates.Sample(1, 2, it) }
        assertEquals(samples.drop(1), Rates.recent(samples, 61_000))
        assertEquals(samples.take(3), Rates.recent(samples, 60_000))
        assertTrue(Rates.recent(samples, 122_000).isEmpty())
    }

    @Test fun ratesPerSecondAndCounterResets() {
        val a = Rates.Reading(1_000, 500, 10_000)
        assertEquals(1000L to 500L, Rates.between(a, Rates.Reading(3_000, 1_500, 12_000)))
        // A new session restarts the counters: count from zero, never negative.
        assertEquals(250L to 100L, Rates.between(a, Rates.Reading(500, 200, 12_000)))
        assertEquals(0L to 0L, Rates.between(null, a))
        assertEquals(3_000L, Rates.added(a, Rates.Reading(3_000, 1_500, 12_000)))
        assertEquals(1_500L, Rates.added(null, a))
    }

    @Test fun monthKeysFollowTheLocalCalendar() {
        val kyiv = ZoneId.of("Europe/Kyiv")
        assertEquals("202611", Usage.monthKey(1_794_484_800_000L, kyiv))
        // 30 Nov 23:30 UTC is already 1 December in Kyiv.
        assertEquals("202612", Usage.monthKey(1_796_081_400_000L, kyiv))
    }

    @Test fun watchdogOnlyForASilentTunnelOnAWorkingNetwork() {
        val now = 10_000_000L
        val stuck = { net: Boolean, last: Long? -> Watchdog.shouldRestart(now, now - 5_000, now - 120_000, now - 300_000, now - 600_000, { net }, last) }
        assertTrue(stuck(true, null))
        assertFalse("no network", stuck(false, null))
        assertFalse("restarted recently", stuck(true, now - 60_000))
        val noQuery = { error("Healthy tunnels must not query Android networks") }
        // Idle (nothing sent) is not stuck, however old the handshake.
        assertFalse(Watchdog.shouldRestart(now, now - 600_000, now - 600_000, now - 900_000, now - 3_600_000, noQuery, null))
        // Answers keep coming: fine.
        assertFalse(Watchdog.shouldRestart(now, now - 1_000, now - 2_000, now - 300_000, now - 600_000, noQuery, null))
        // Just connected: give it time.
        assertFalse(Watchdog.shouldRestart(now, now - 1_000, null, null, now - 30_000, noQuery, null))
    }

    @Test fun openingTheScreenInterruptsTheBackgroundInterval() = runBlocking {
        val sampling = Sampling()
        val next = async(start = CoroutineStart.UNDISPATCHED) { sampling.awaitNext() }
        assertFalse(next.isCompleted)
        sampling.watch()
        withTimeout(1_000) { next.await() }
        sampling.watch()
        sampling.unwatch()
        assertTrue(sampling.visible)
        sampling.unwatch()
        assertFalse(sampling.visible)
    }

    @Test fun verifiedIpv4DoesNotWaitForOtherProbes() = runBlocking {
        var requests = 0
        val result = Health.verifyExit("192.0.2.1", "Wi-Fi") {
            requests++
            "ip=192.0.2.1\nloc=DE\ncolo=FRA"
        }
        assertEquals(1, requests)
        assertEquals(Health.State.PROTECTED, result.state)
        assertEquals("Germany", result.place)
        assertNull(result.latencyMs)
    }

    @Test fun conflictingIpv4CannotBeOverriddenByFallback() = runBlocking {
        val result = Health.verifyExit("192.0.2.1", null) { url ->
            if ("ipify" in url) "192.0.2.1" else "ip=192.0.2.2"
        }
        assertEquals(Health.State.PROBLEM, result.state)
        assertEquals("192.0.2.2", result.exitIp)
    }

    @Test fun fallbackRequiresAValidIpv4AndSkipsCancelledChecks() = runBlocking {
        for (response in listOf("192.0.2.1", "error", null)) {
            val result = Health.verifyExit("192.0.2.1", null) { url ->
                if ("ipify" in url) response else "ip=2001:db8::1\nloc=DE\ncolo=FRA"
            }
            assertNull(result.place)
            assertEquals(if (response == "192.0.2.1") Health.State.PROTECTED else Health.State.PROBLEM, result.state)
        }
        var requests = 0
        val job = async {
            Health.verifyExit("192.0.2.1", null) {
                requests++
                cancel()
                null
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, requests)
    }

    @Test fun exportsRequireBothProfileAndDestination() {
        val file = java.io.ByteArrayOutputStream()
        assertFalse(writeProfile(null) { error("Should not open the destination") })
        assertFalse(writeProfile("sample") { null })
        assertTrue(writeProfile("sample") { file })
        assertEquals("sample", file.toString("UTF-8"))
    }

    @Test fun formats() {
        assertEquals("0 B", Format.bytes(0))
        assertEquals("999 B", Format.bytes(999))
        assertEquals("1.4 KB", Format.bytes(1_400))
        assertEquals("23 MB", Format.bytes(23_000_000))
        assertEquals("1.2 GB/s", Format.rate(1_200_000_000))
        assertEquals("0:42", Format.duration(42_000))
        assertEquals("1:02:33", Format.duration(3_753_000))
        assertEquals("3 min ago", Format.ago(200_000))
    }

    @Test fun exitCountryIgnoresTheCloudflareDataCenter() = runBlocking {
        val result = Health.verifyExit("192.0.2.1", null) { "ip=192.0.2.1\nloc=PT\ncolo=FRA" }
        assertEquals("Portugal", result.place)
        assertNull(exitCountry("XX"))
        assertNull(exitCountry(null))
    }

    @Test fun exclusionSearchUsesBothLabelAndPackageName() {
        val app = AppEntry("ua.gov.diia.app", "Дія", null)
        assertTrue(app.matches("діЯ"))
        assertTrue(app.matches("GOV.diia"))
        assertTrue(app.matches(""))
        assertFalse(app.matches("Bank"))
    }

    @Test fun oneStatusFromPhaseAndCheck() {
        assertEquals(Status.Kind.PROTECTED, Status.of(Vpn.Phase.ON, Health.State.PROTECTED))
        assertEquals(Status.Kind.CHECKING, Status.of(Vpn.Phase.ON, Health.State.IDLE))
        assertEquals(Status.Kind.OFF, Status.of(Vpn.Phase.OFF, Health.State.PROTECTED))
        assertEquals(Status.Kind.SETUP, Status.of(Vpn.Phase.NO_PROFILE, Health.State.IDLE))
    }

    @Test fun verificationHasALimitedLifetimeAndAStaleTunnelStaysOn() {
        val verified = Health.Check(Health.State.PROTECTED, elapsedAt = 12_000L)
        assertFalse(verified.expired(611_999))
        assertTrue(verified.expired(612_000))
        assertTrue(verified.expired(11_999))
        assertFalse(Health.Check(Health.State.CHECKING).expired(612_000))
        val stale = Status.of(Vpn.Phase.ON, Health.State.STALE)
        assertEquals(Status.Kind.STALE, stale)
        assertTrue(Status.acceptsSwitch(stale, false))
        assertEquals("VPN on", Status.short(stale, verified))
        assertFalse(Health.Check(Health.State.PROBLEM).unexpectedExit)
        assertTrue(Health.Check(Health.State.PROBLEM, exitIp = "192.0.2.2").unexpectedExit)
    }

    @Test fun problemLabelsExplainTheRouteWithoutChangingTheSwitch() {
        val kind = Status.Kind.PROBLEM
        val failed = Health.Check(Health.State.PROBLEM)
        assertEquals("Sign in to Wi-Fi", Status.short(kind, failed.copy(portal = true, dns = false)))
        assertEquals("IP mismatch", Status.short(kind, failed.copy(exitIp = "192.0.2.2")))
        assertEquals("DNS failed", Status.short(kind, failed.copy(dns = false)))
        assertEquals("IP check failed", Status.short(kind, failed.copy(dns = true)))
        assertEquals("Not verified", Status.short(kind, failed.copy(ipv4Verified = true, exitIp = "192.0.2.1")))
        assertEquals("Disconnect", Status.switchAction(kind))
    }

    @Test fun delayedSwitchRequestsRespectTheCurrentState() {
        assertFalse(Status.acceptsSwitch(Status.Kind.PAUSING, true))
        assertFalse(Status.acceptsSwitch(Status.Kind.PAUSING, false))
        assertFalse(Status.acceptsSwitch(Status.Kind.PAUSED, false))
        assertTrue(Status.acceptsSwitch(Status.Kind.PAUSED, true))
        assertTrue(Status.acceptsSwitch(Status.Kind.CONNECTING, false))
        assertFalse(Status.acceptsSwitch(Status.Kind.DISCONNECTING, true))
        assertFalse(Status.acceptsSwitch(Status.Kind.SETUP, true))
        assertFalse(Status.acceptsSwitch(Status.Kind.OFF, false))
        assertFalse(Status.acceptsSwitch(Status.Kind.PROTECTED, true))
        assertTrue(Status.acceptsSwitch(Status.Kind.PROBLEM, false))
    }

    @Test fun bufferedTrafficStaysInItsOriginalMonth() {
        val saved = mutableListOf<Pair<String, Long>>()
        val zone = ZoneId.of("Europe/Kyiv")
        val midnight = java.time.LocalDate.of(2027, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val pending = Usage.Pending { at, bytes -> saved += Usage.dayKey(at, zone) to bytes }
        pending.add(midnight - 30_000, 8, zone)
        pending.add(midnight - 1, 12, zone)
        pending.add(midnight, 15, zone)
        pending.flush()
        pending.flush()
        assertEquals(listOf("20261231" to 20L, "20270101" to 15L), saved)
    }

    @Test fun lastThirtyDaysEndToday() {
        val kyiv = ZoneId.of("Europe/Kyiv")
        val days = Usage.lastDays(1_794_484_800_000L, 30, kyiv)
        assertEquals(30, days.size)
        assertEquals("20261112", days.last())
        assertEquals("20261014", days.first())
        assertEquals("20261112", Usage.dayKey(1_794_484_800_000L, kyiv))
    }

    @Test fun portsFallBackTo443Then53ThenGiveUp() {
        assertEquals(listOf(51820, 443, 53), Ports.ladder(51820))
        assertEquals(listOf(53, 51820, 443), Ports.ladder(51820, 53))
        assertEquals(listOf(443, 51820, 53), Ports.ladder(51820, 443))
        assertEquals(listOf(51820, 443, 53), Ports.ladder(51820, 12345))
        assertEquals(listOf(53, 443), Ports.ladder(443, 53))
        // A profile already on 443 does not try it twice.
        assertEquals(listOf(443, 53), Ports.ladder(443))
    }
}
