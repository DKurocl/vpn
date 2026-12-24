package com.dku.pixelvpn

import com.dku.pixelvpn.NetworkRules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkRulesTest {
    private val router = WifiPoint("Home", "02:aa:bb:cc:dd:10", 4)
    private val home = setOf(router)
    private val cafe = router.copy(name = "Cafe")

    @Test fun aMatchingNameAloneNeverDisablesVpn() {
        for (other in listOf(router.copy(bssid = "02:aa:bb:cc:dd:11"), router.copy(security = 2), null)) {
            assertNull(NetworkRules.decide(true, other, home, true, Vpn.Phase.ON, false))
            assertEquals(Action.ON, NetworkRules.decide(true, other, home, false, Vpn.Phase.OFF, true))
        }
        assertNull(NetworkRules.decide(false, router, home, false, Vpn.Phase.ON, false))
        val open = router.copy(security = 0)
        assertNull(NetworkRules.decide(true, open, setOf(open), true, Vpn.Phase.ON, false))
    }

    @Test fun legacyCorruptAndRedactedRulesFailClosed() {
        assertNull(WifiPoint.decode("Home"))
        assertNull(WifiPoint.read("Home", "02:00:00:00:00:00", 4))
        assertNull(WifiPoint.read("<unknown ssid>", router.bssid, 4))
        assertNull(WifiPoint.decode("4|ff:ff:ff:ff:ff:ff|Home"))
        val saved = router.copy(name = "\"Flat | 2\"")
        assertEquals(saved, WifiPoint.decode(saved.key))
    }

    @Test fun trustedWifiTurnsTheVpnOffAndLeavingBringsItBack() {
        assertEquals(Action.OFF, NetworkRules.decide(true, router, home, protectElsewhere = false, phase = Vpn.Phase.ON, offByRule = false))
        assertEquals(Action.ON, NetworkRules.decide(false, null, home, protectElsewhere = false, phase = Vpn.Phase.OFF, offByRule = true))
        assertEquals(Action.ON, NetworkRules.decide(true, cafe, home, protectElsewhere = false, phase = Vpn.Phase.OFF, offByRule = true))
    }

    @Test fun automaticRulesLeavePausesAndTransitionsAlone() {
        for (phase in Vpn.Phase.entries.filter { it != Vpn.Phase.ON && it != Vpn.Phase.OFF }) {
            assertNull(NetworkRules.decide(true, router, home, true, phase, false))
            assertNull(NetworkRules.decide(false, null, home, true, phase, true))
        }
    }

    @Test fun onlyAnActivePauseCanBeResumedEarlyByHand() {
        assertEquals(false, pauseCanEnd(0, 500, manualUntil = 900))
        assertEquals(false, pauseCanEnd(0, 500, manualUntil = null))
        assertEquals(false, pauseCanEnd(900, 500, manualUntil = null))
        assertEquals(false, pauseCanEnd(900, 500, manualUntil = 600))
        assertEquals(true, pauseCanEnd(900, 500, manualUntil = 900))
        assertEquals(true, pauseCanEnd(500, 500, manualUntil = null))
        assertEquals(true, pauseCanEnd(500, 700, manualUntil = null))
    }

    @Test fun offByHandStaysOffUnlessProtectingElsewhere() {
        assertNull(NetworkRules.decide(true, cafe, home, protectElsewhere = false, phase = Vpn.Phase.OFF, offByRule = false))
        assertEquals(Action.ON, NetworkRules.decide(true, cafe, home, protectElsewhere = true, phase = Vpn.Phase.OFF, offByRule = false))
        // At home nothing comes on, and an unnamed Wi-Fi is never taken for home.
        assertNull(NetworkRules.decide(true, router, home, protectElsewhere = true, phase = Vpn.Phase.OFF, offByRule = false))
        assertEquals(Action.ON, NetworkRules.decide(true, null, home, protectElsewhere = true, phase = Vpn.Phase.OFF, offByRule = false))
    }
}
