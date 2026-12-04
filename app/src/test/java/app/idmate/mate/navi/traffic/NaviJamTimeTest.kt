// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/** O237: the time a jam costs, from TomTom's delay or the flow's level, and the time left inside it. */
class NaviJamTimeTest {
    private val free = { _: Double -> 25.0 }      // 90 km/h
    private fun incident(from: Double, to: Double, delayS: Int?) =
        NaviTraffic.Ahead(NaviTraffic.Incident(6, Position(0.0, 0.0), delayS, "Stau"), from, to, along = true)

    @Test fun incidentDelayAsGiven() {
        val j = NaviTraffic.jams(listOf(incident(5_000.0, 7_000.0, 240)), emptyList(), 0.0, free).single()
        assertEquals(240.0, j.delayS, 1e-9)
    }

    @Test fun flowEstimatedFromItsLevel() {
        // 2 km at 15 % of 90 km/h: 80 s free, 533 s slow - 453 s more
        val j = NaviTraffic.jams(emptyList(), listOf(NaviFlowTiles.Slow(1_000.0, 3_000.0, 2, 0.15, NaviFlowTiles.FAST)), 0.0, free).single()
        assertEquals(2_000 / 25.0 * (1 / 0.15 - 1), j.delayS, 1.0)
    }

    /** Navi I-092: in town the wait at lights of any day is no jam - only what lies below the road's everyday state costs. */
    @Test fun aTownRoadCostsOnlyWhatLiesBelowItsEverydayState() {
        val town = { _: Double -> 13.9 }          // 50 km/h
        // 300 m at 15 % of 50 km/h against the everyday 65 %: 21.6 s free, 144 s now, 33 s on any day
        val jam = NaviFlowTiles.Slow(1_000.0, 1_300.0, 1, 0.15, NaviFlowTiles.TOWN)
        assertEquals(300 / 13.9 * (1 / 0.15 - 1 / 0.65), NaviTraffic.flowDelayS(jam, 13.9), 0.5)
        assertEquals(1, NaviTraffic.jams(emptyList(), listOf(jam), 0.0, town).size)
        // the same road a little slow (40 %): 20 s more than on any day - no sign for that
        val slow = NaviFlowTiles.Slow(1_000.0, 1_300.0, 0, 0.40, NaviFlowTiles.TOWN)
        assertTrue(NaviTraffic.flowDelayS(slow, 13.9) < 25.0)
        assertTrue(NaviTraffic.jams(emptyList(), listOf(slow), 0.0, town).isEmpty())
        // a road standing still for the moment is not a wait without end
        assertTrue(NaviTraffic.flowDelayS(NaviFlowTiles.Slow(0.0, 300.0, 2, 0.0, NaviFlowTiles.TOWN), 13.9) < 300.0)
    }

    @Test fun theFlowInOneLineForTheLog() {
        assertEquals("none", NaviTraffic.flowSaid(emptyList(), free))
        val said = NaviTraffic.flowSaid(listOf(NaviFlowTiles.Slow(0.0, 400.0, 0, 0.6, NaviFlowTiles.FAST), NaviFlowTiles.Slow(400.0, 1_400.0, 2, 0.2, NaviFlowTiles.FAST)), free)
        assertEquals("slow 400 m, jam 0 m, standing 1000 m, mean level 0.31, would cost 2.8 min", said)
    }

    @Test fun samePlaceCountsOnce() {
        val jams = NaviTraffic.jams(listOf(incident(1_000.0, 3_000.0, 300)), listOf(NaviFlowTiles.Slow(1_100.0, 2_900.0, 1, 0.37, NaviFlowTiles.FAST)), 0.0, free)
        assertEquals(1, jams.size)
        assertTrue(jams.single().delayS >= 300.0)
        assertTrue(jams.single().delayS < 600.0)
    }

    @Test fun smallAndPassedOnesLeftOut() {
        assertTrue(NaviTraffic.jams(listOf(incident(1_000.0, 1_200.0, 20)), emptyList(), 0.0, free).isEmpty())
        assertTrue(NaviTraffic.jams(listOf(incident(1_000.0, 3_000.0, 300)), emptyList(), 3_500.0, free).isEmpty())
    }

    @Test fun timeLeftInside() {
        val j = NaviTraffic.Jam(1_000.0, 3_000.0, 240.0)
        assertNull(j.leftS(500.0, 25.0))
        // half way: half of (80 s free + 240 s)
        assertEquals(160.0, j.leftS(2_000.0, 25.0)!!, 1e-9)
    }

    /** Navi L-068 (a): a route's traffic for the choice - the reports' own delays or the jams of reports and flow, the larger. */
    @Test fun aRoutesTrafficForTheChoice() {
        assertEquals(0.0, NaviTraffic.routeDelayS(emptyList(), emptyList(), free), 1e-9)
        assertEquals(540.0, NaviTraffic.routeDelayS(listOf(incident(5_000.0, 7_000.0, 240), incident(50_000.0, 52_000.0, 300)), emptyList(), free), 1e-9)
        // a slow stretch without a report counts too
        val slow = listOf(NaviFlowTiles.Slow(1_000.0, 3_000.0, 2, 0.15, NaviFlowTiles.FAST))
        org.junit.Assert.assertTrue(NaviTraffic.routeDelayS(emptyList(), slow, free) > 400.0)
    }
}
