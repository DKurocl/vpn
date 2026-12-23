package com.dku.pixelvpn

import com.dku.pixelvpn.NetworkRules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkRulesTest {
    private val home = setOf("Home")

    @Test fun trustedWifiTurnsTheVpnOffAndLeavingBringsItBack() {
        assertEquals(Action.OFF, NetworkRules.decide(true, "Home", home, protectElsewhere = false, phase = Vpn.Phase.ON, offByRule = false))
        assertEquals(Action.ON, NetworkRules.decide(false, null, home, protectElsewhere = false, phase = Vpn.Phase.OFF, offByRule = true))
        assertEquals(Action.ON, NetworkRules.decide(true, "Cafe", home, protectElsewhere = false, phase = Vpn.Phase.OFF, offByRule = true))
    }

    @Test fun automaticRulesLeavePausesAndTransitionsAlone() {
        for (phase in Vpn.Phase.entries.filter { it != Vpn.Phase.ON && it != Vpn.Phase.OFF }) {
            assertNull(NetworkRules.decide(true, "Home", home, true, phase, false))
            assertNull(NetworkRules.decide(false, null, home, true, phase, true))
        }
    }

    @Test fun onlyAnActivePauseCanBeResumedEarlyByHand() {
        assertEquals(false, pauseCanEnd(0, 500, manual = true))
        assertEquals(false, pauseCanEnd(0, 500, manual = false))
        assertEquals(false, pauseCanEnd(900, 500, manual = false))
        assertEquals(true, pauseCanEnd(900, 500, manual = true))
        assertEquals(true, pauseCanEnd(500, 500, manual = false))
        assertEquals(true, pauseCanEnd(500, 700, manual = false))
    }

    @Test fun offByHandStaysOffUnlessProtectingElsewhere() {
        assertNull(NetworkRules.decide(true, "Cafe", home, protectElsewhere = false, phase = Vpn.Phase.OFF, offByRule = false))
        assertEquals(Action.ON, NetworkRules.decide(true, "Cafe", home, protectElsewhere = true, phase = Vpn.Phase.OFF, offByRule = false))
        // At home nothing comes on, and an unnamed Wi-Fi is never taken for home.
        assertNull(NetworkRules.decide(true, "Home", home, protectElsewhere = true, phase = Vpn.Phase.OFF, offByRule = false))
        assertEquals(Action.ON, NetworkRules.decide(true, null, home, protectElsewhere = true, phase = Vpn.Phase.OFF, offByRule = false))
    }
}
