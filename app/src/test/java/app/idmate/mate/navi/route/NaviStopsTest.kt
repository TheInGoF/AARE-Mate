// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/** O206: what is left to the next stop on the way. A straight 10 km, a stop at 4 km; 2 km at 60 km/h, then 8 km at 120. */
class NaviStopsTest {
    private fun p(km: Double) = Position(longitude = km * 1000 / 111_320.0, latitude = 0.0)
    private val points = (0..100).map { p(it / 10.0) }
    private val steps = listOf(2000.0 to 120.0, 8000.0 to 240.0)
    private val marks = NaviStops.marks(points, steps, listOf(p(4.0)))

    @Test fun stopPlacedWithItsTime() {
        assertEquals(4000.0, marks.single().metres, 1.0)
        assertEquals(120.0 + 60.0, marks.single().seconds, 0.5)   // 2 km in 120 s, 2 km more at 120 km/h = 60 s
    }

    @Test fun leftFromHalfWay() {
        val a = NaviStops.next(marks, 1000.0, 60.0)!!
        assertEquals(3000.0, a.metresLeft, 1.0)
        assertEquals(120.0, a.secondsLeft, 0.5)
    }

    @Test fun noneAfterTheStop() {
        assertNull(NaviStops.next(marks, 4100.0, 190.0))
    }

    /** I-192: a motorway's straight (its points 12 km apart) or start and destination only: the stops in their order between. */
    @Test fun orderedBetweenFarPoints() {
        assertEquals(listOf(p(7.0), p(9.0)), NaviStops.inOrder(listOf(p(0.0), p(12.0)), listOf(p(9.0), p(7.0))))
        assertEquals(listOf(p(1.0), p(3.0), p(5.0)), NaviStops.inOrder(listOf(p(0.0), p(12.0)), listOf(p(5.0), p(1.0), p(3.0))))
    }

    @Test fun stopsBetweenSparsePointsHaveTheirOwnDistanceAndTime() {
        val road = listOf(p(0.0), p(10.0))
        val stops = listOf(p(2.0), p(4.0), p(9.0))
        val marks = NaviStops.marks(road, listOf(5000.0 to 600.0, 5000.0 to 300.0), stops)
        assertEquals(2000.0, marks[0].metres, 1.0)
        assertEquals(480.0, marks[1].seconds, 0.1)
        assertEquals(840.0, marks[2].seconds, 0.1)
        assertEquals(1000.0, NaviStops.next(marks, 3000.0, 360.0)!!.metresLeft, 1.0)
    }

    @Test fun projectedStopsStayInOrderOnTheWayBack() {
        val road = listOf(p(0.0), p(10.0), p(0.0))
        val stops = listOf(p(9.0), p(2.0), p(1.0))
        val marks = NaviStops.marks(road, listOf(20_000.0 to 1800.0), stops)
        assertEquals(9000.0, marks[0].metres, 1.0)
        assertEquals(18000.0, marks[1].metres, 1.0)
        assertEquals(19000.0, marks[2].metres, 1.0)
    }
}
