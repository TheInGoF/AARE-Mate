// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * Navi L-078, I-115: where two routes to the same place run on different roads - and that the same road is no other
 * route. A road runs east for 30 km; the other one leaves it after 10 km, runs 2 km further north and comes back at 20 km.
 */
class NaviRouteDiffTest {
    private val lat = 53.0
    private val perKmLon = 1000.0 / (111_320.0 * Math.cos(Math.toRadians(lat)))
    private val perKmLat = 1000.0 / 111_320.0
    private fun at(kmEast: Double, kmNorth: Double = 0.0) = Position(longitude = 10.0 + kmEast * perKmLon, latitude = lat + kmNorth * perKmLat)

    private val ours = (0..30).map { at(it.toDouble()) }
    private val other = (0..10).map { at(it.toDouble()) } + listOf(at(10.5, 1.0), at(11.0, 2.0)) + (12..18).map { at(it.toDouble(), 2.0) } +
        listOf(at(19.0, 2.0), at(19.5, 1.0)) + (20..30).map { at(it.toDouble()) }

    @Test fun whereTheRoadsPartAndMeet() {
        val d = NaviRouteDiff.of(ours, other)
        assertNotNull(d); d!!
        assertEquals(10_000.0, d.forkM, 150.0)
        assertEquals(20_000.0, d.joinM, 150.0)
        assertEquals(10_000.0, d.otherForkM, 150.0)
        // the other road: 2 x 2.2 km up and down and 8 km along
        assertEquals(d.otherForkM + 2 * Math.hypot(1000.0, 2000.0) + 8_000.0, d.otherJoinM, 300.0)
        // its middle lies on the road 2 km north, ours on the straight one
        assertEquals(2_000.0, GeoMath.metres(d.mid, Position(longitude = d.mid.longitude, latitude = lat)), 60.0)
        assertEquals(0.0, GeoMath.metres(d.oursMid, Position(longitude = d.oursMid.longitude, latitude = lat)), 5.0)
        // each line with a piece of the common road before and after
        assertEquals(10_000.0 + 2 * NaviRouteDiff.LEAD_M, NaviRouteDiff.length(d.oursLine), 350.0)
        assertTrue(NaviRouteDiff.length(d.otherLine) > NaviRouteDiff.length(d.oursLine))
    }

    @Test fun theSameRoadIsNoOtherRoute() {
        assertNull(NaviRouteDiff.of(ours, ours))
        // the other carriageway of a motorway, 15 m beside it, and cut into other points
        val beside = (0..60).map { at(it / 2.0, 0.015) }
        assertNull(NaviRouteDiff.of(ours, beside))
    }

    @Test fun aShortWayAroundIsTheSameRoad() {
        // 200 m apart for 200 m (a ramp taken another way): below what counts as another road
        val ramp = (0..10).map { at(it.toDouble()) } + listOf(at(10.1, 0.2), at(10.2, 0.2), at(10.3, 0.0)) + (11..30).map { at(it.toDouble()) }
        assertNull(NaviRouteDiff.of(ours, ramp))
    }

    @Test fun fromTheCarOn() {
        // the car 4 km along: the roads part 6 km ahead of it
        val d = NaviRouteDiff.of(NaviRouteDiff.tail(ours, 4_000.0), other.drop(4))
        assertNotNull(d)
        assertEquals(6_000.0, d!!.forkM, 150.0)
        assertEquals(26_000.0, NaviRouteDiff.length(NaviRouteDiff.tail(ours, 4_000.0)), 5.0)
    }

    @Test fun partsAndDistances() {
        val part = NaviRouteDiff.sub(ours, 2_500.0, 7_250.0)
        assertEquals(4_750.0, NaviRouteDiff.length(part), 2.0)
        assertEquals(2_500.0, GeoMath.metres(ours.first(), part.first()), 2.0)
        assertEquals(100.0, NaviRouteDiff.offM(ours, at(12.4, 0.1)), 2.0)
        assertEquals(1_000.0, NaviRouteDiff.offM(ours, at(31.0)), 5.0)
    }

    @Test fun aLongTripIsQuick() {
        // 600 km each, points every 50 m: both roads walked once
        val a = (0..12_000).map { at(it / 20.0) }
        val b = a.take(4_000) + (4_000..8_000).map { at(it / 20.0, 3.0) } + a.drop(8_001)
        val began = System.nanoTime()
        assertNotNull(NaviRouteDiff.of(a, b))
        assertTrue("took ${(System.nanoTime() - began) / 1_000_000} ms", System.nanoTime() - began < 3_000_000_000L)
    }
}
