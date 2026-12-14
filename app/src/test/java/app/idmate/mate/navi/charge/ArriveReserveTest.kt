// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import org.junit.Assert.assertEquals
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

    /** Navi L-079: a trip that reaches without a stop looks for no charger by itself - before the trip and on the way. */
    @Test fun aTripThatReachesCountsWithTheLeastLevelOfAStop() {
        // arrives above the reserve: on the way no stop for the reserve either, while it reaches with what a stop needs
        assertEquals(10.0, arriveLeast(45.0, 10.0, 30.0, ownStops = false, wantsFull = false), 0.0)
        // arrives below the reserve: as before (L-076)
        assertEquals(10.0, arriveLeast(22.0, 10.0, 30.0, ownStops = false, wantsFull = false), 0.0)
        // home with a wallbox, below the driver's value for home: no stop for that alone
        assertEquals(10.0, arriveLeast(15.0, 10.0, 20.0, ownStops = false, wantsFull = false), 0.0)
    }

    @Test fun theWantedLevelHoldsWhereAStopIsNeededOrAskedFor() {
        assertEquals(30.0, arriveLeast(6.0, 10.0, 30.0, ownStops = false, wantsFull = false), 0.0)    // does not reach: stops planned, for the reserve
        assertEquals(30.0, arriveLeast(null, 10.0, 30.0, ownStops = false, wantsFull = false), 0.0)   // not known
        assertEquals(30.0, arriveLeast(22.0, 10.0, 30.0, ownStops = false, wantsFull = true), 0.0)    // "Ladestopp planen für Ankunft mit 30 %"
        assertEquals(30.0, arriveLeast(45.0, 10.0, 30.0, ownStops = false, wantsFull = true), 0.0)
        // a charging stop of the driver's own and the reserve holds: the trip is planned with charging, the reserve stays
        assertEquals(30.0, arriveLeast(45.0, 10.0, 30.0, ownStops = true, wantsFull = false), 0.0)
        // with his own stop still below the reserve: no further stop for that alone (L-076)
        assertEquals(10.0, arriveLeast(22.0, 10.0, 30.0, ownStops = true, wantsFull = false), 0.0)
    }

    @Test fun neverAboveWhatTheDriverWantsThere() {
        // home with a value below that of a charging stop: his value for home holds
        assertEquals(5.0, arriveLeast(12.0, 10.0, 5.0, ownStops = false, wantsFull = false), 0.0)
        assertEquals(5.0, arriveLeast(7.0, 10.0, 5.0, ownStops = false, wantsFull = false), 0.0)
        // the destination is a charger: the level of a charging stop either way
        assertEquals(10.0, arriveLeast(18.0, 10.0, 10.0, ownStops = false, wantsFull = false), 0.0)
    }
}
