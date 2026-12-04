// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.ferrostar.ManeuverType

/** Navi I-100: the step inside a roundabout (it ends at the exit) is not announced a second time. */
class NaviRoundaboutSpokenTest {
    @Test fun insideIsSilent() {
        assertTrue(NaviKeep.leavesRoundabout(ManeuverType.EXIT_ROUNDABOUT))
        assertTrue(NaviKeep.leavesRoundabout(ManeuverType.EXIT_ROTARY))
    }

    @Test fun theRestIsSaid() {
        assertFalse(NaviKeep.leavesRoundabout(ManeuverType.ROUNDABOUT))
        assertFalse(NaviKeep.leavesRoundabout(ManeuverType.ROTARY))
        assertFalse(NaviKeep.leavesRoundabout(ManeuverType.TURN))
        assertFalse(NaviKeep.leavesRoundabout(null))
    }
}
