// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.ui.car.navi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Navi L-062 ("lad bitte bis 75 %, dann kommst du mit deinen 5 % an"): the level to charge to - what the next stretch
 * takes on top of the least level at its end - the minutes to it, and when it is reached.
 */
class ChargeTargetTest {
    @Test fun chargeToWhatTheNextStretchTakes() {
        val t = NaviKeep.targetFrom(soc = 40.0, used = 70.0, least = 5.0, chargeUpTo = 80.0, toCharger = false, name = "Ziel", kmh = 120) { (it - 40.0) / 2 }
        assertEquals(75.0, t.percent, 1e-9)
        assertEquals(17.5, t.minutes, 1e-9)
        assertEquals(5.0, t.arrivePercent, 1e-9)
        assertFalse(t.ready); assertFalse(t.beyondMax)
        assertEquals(120, t.kmh)
    }

    @Test fun enoughAlready() {
        val t = NaviKeep.targetFrom(soc = 82.0, used = 70.0, least = 5.0, chargeUpTo = 80.0, toCharger = true, name = null, kmh = null) { 99.0 }
        assertTrue(t.ready)
        assertEquals(0.0, t.minutes, 1e-9)
        assertEquals("the level at the end as it would be", 12.0, t.arrivePercent, 1e-9)
    }

    @Test fun beyondTheChargeLimit() {
        val t = NaviKeep.targetFrom(soc = 30.0, used = 85.0, least = 10.0, chargeUpTo = 80.0, toCharger = true, name = null, kmh = null) { 30.0 }
        assertTrue(t.beyondMax)
        assertEquals(95.0, t.percent, 1e-9)
    }
}
