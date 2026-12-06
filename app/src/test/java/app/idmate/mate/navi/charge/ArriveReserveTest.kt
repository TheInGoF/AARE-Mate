// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Navi L-076: no charging stop for the reserve alone - asked only where the battery reaches the destination anyway. */
class ArriveReserveTest {
    @Test fun askedBetweenTheLeastLevelAndTheReserve() {
        assertTrue(reachesBelowReserve(18.0, 10.0, 30.0))
        assertTrue(reachesBelowReserve(10.0, 10.0, 30.0))
    }

    @Test fun notAskedWhereAStopIsNeededAnywayOrTheReserveHolds() {
        assertFalse(reachesBelowReserve(6.0, 10.0, 30.0))      // would not arrive with what a charging stop needs: stops planned
        assertFalse(reachesBelowReserve(-4.0, 10.0, 30.0))
        assertFalse(reachesBelowReserve(30.0, 10.0, 30.0))     // the reserve holds
        assertFalse(reachesBelowReserve(29.7, 10.0, 30.0))     // within half a percent of it
        assertFalse(reachesBelowReserve(null, 10.0, 30.0))
    }
}
