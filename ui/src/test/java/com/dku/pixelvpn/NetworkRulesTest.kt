package com.dku.pixelvpn

import com.dku.pixelvpn.NetworkRules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkRulesTest {
    private val home = setOf("Home")

    @Test fun trustedWifiTurnsTheVpnOffAndLeavingBringsItBack() {
        assertEquals(Action.OFF, NetworkRules.decide(true, "Home", home, protectElsewhere = false, up = true, offByRule = false))
        assertEquals(Action.ON, NetworkRules.decide(false, null, home, protectElsewhere = false, up = false, offByRule = true))
        assertEquals(Action.ON, NetworkRules.decide(true, "Cafe", home, protectElsewhere = false, up = false, offByRule = true))
    }

    @Test fun offByHandStaysOffUnlessProtectingElsewhere() {
        assertNull(NetworkRules.decide(true, "Cafe", home, protectElsewhere = false, up = false, offByRule = false))
        assertEquals(Action.ON, NetworkRules.decide(true, "Cafe", home, protectElsewhere = true, up = false, offByRule = false))
        // At home nothing comes on, and an unnamed Wi-Fi is never taken for home.
        assertNull(NetworkRules.decide(true, "Home", home, protectElsewhere = true, up = false, offByRule = false))
        assertEquals(Action.ON, NetworkRules.decide(true, null, home, protectElsewhere = true, up = false, offByRule = false))
    }
}
