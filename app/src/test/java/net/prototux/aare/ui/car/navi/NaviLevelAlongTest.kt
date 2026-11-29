// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.ui.car.navi

import org.junit.Assert.assertEquals
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * Navi I-084 (29.11.2026: "Er zeigt den aktuellen Akkustand beim Laden hier an, aber nicht am Zwischenziel und
 * Endziel"): the level along the route - the way's use, each charging stop up to its level, the stop the car stands at
 * up to its target first.
 */
class NaviLevelAlongTest {
    /** 20 % per 100 km, from the start. */
    private val used: (Double) -> Double = { m -> m / 1000.0 * 0.2 }

    @Test fun throughAChargingStop() {
        val l = NaviTripPlan.levelAlong(50.0, 0.0, used, listOf(100_000.0 to 80.0))
        assertEquals(40.0, l(50_000.0), 1e-9)
        assertEquals("arriving at the stop: not charged yet", 30.0, l(100_000.0), 1e-9)
        assertEquals("after it: from its level", 70.0, l(150_000.0), 1e-9)
    }

    @Test fun standingAtAChargerChargesToItsTargetFirst() {
        val l = NaviTripPlan.levelAlong(45.0, 0.0, used, emptyList(), chargingTo = 70.0)
        assertEquals(60.0, l(50_000.0), 1e-9)
        val full = NaviTripPlan.levelAlong(75.0, 0.0, used, emptyList(), chargingTo = 70.0)
        assertEquals("charged beyond the target already: from the level now", 65.0, full(50_000.0), 1e-9)
    }

    @Test fun aStopReachedAboveItsLevelCharges(){
        val l = NaviTripPlan.levelAlong(90.0, 0.0, used, listOf(100_000.0 to 60.0))
        assertEquals(60.0, l(150_000.0), 1e-9)
    }

    @Test fun fromWhereTheCarIs() {
        val l = NaviTripPlan.levelAlong(50.0, 200_000.0, { m -> (m - 200_000.0) / 1000.0 * 0.2 }, listOf(100_000.0 to 90.0, 260_000.0 to 70.0))
        assertEquals("a stop behind the car does not count", 40.0, l(250_000.0), 1e-9)
        assertEquals(66.0, l(280_000.0), 1e-9)
    }

    @Test fun ownStopAndDestinationGetTheirLevel() {
        val stop = Position(longitude = 13.0, latitude = 52.5)
        val marks = listOf(NaviStops.Mark(stop, 50_000.0, 1800.0))
        val l = NaviTripPlan.levelAlong(50.0, 0.0, used, emptyList())
        val rows = NaviTripPlan.rows(marks, emptyList(), listOf(stop to "Freunde"), 0.0, 0.0, 120_000.0, 4000.0, 0L, "Ziel", null, levelAt = l)
        assertEquals(NaviTripPlan.Kind.OWN, rows[0].kind)
        assertEquals(40.0, rows[0].arrivePercent!!, 1e-9)
        assertEquals("the destination without the tile's figure", 26.0, rows[1].arrivePercent!!, 1e-9)
    }
}
