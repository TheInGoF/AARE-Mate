// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import app.idmate.mate.navi.route.NaviRouteDiff
import app.idmate.mate.navi.traffic.NaviTraffic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * Navi I-115 (14.12.2026: "schlägt er mir … ständig neue Routen vor. Also sagt hier zwölf Minuten schneller … dann sagt
 * er auf einmal sieben Minuten schneller"), L-078, L-080: the rules of the faster route's offer. The car is 20 km along
 * the guided route; the other road leaves it 10 km ahead and comes back 30 km ahead (after 25 km of its own).
 */
class NaviFasterTest {
    private val lat = 53.0
    private val perKmLon = 1000.0 / (111_320.0 * Math.cos(Math.toRadians(lat)))
    private fun at(kmEast: Double, kmNorth: Double = 0.0) = Position(longitude = 10.0 + kmEast * perKmLon, latitude = lat + kmNorth / 111.32)
    private val driven = 20_000.0
    private val looked = 50_000.0
    private val diff = NaviRouteDiff.Diff(forkM = 10_000.0, joinM = 30_000.0, otherForkM = 10_000.0, otherJoinM = 35_000.0,
        oursLine = (10..30).map { at(it.toDouble()) }, otherLine = (10..30).map { at(it.toDouble(), 3.0) })

    private fun jam(fromKm: Double, toKm: Double, min: Double) = NaviTraffic.Jam(fromKm * 1000, toKm * 1000, min * 60)
    private fun report(atKm: Double, min: Int) = NaviTraffic.Ahead(NaviTraffic.Incident(6, at(atKm), min * 60, "Stau"), atKm * 1000, atKm * 1000 + 500, along = true)
    private fun counted(jams: List<NaviTraffic.Jam>, reports: List<NaviTraffic.Ahead> = emptyList()) =
        NaviFaster.delayS(reports, jams, driven, NaviFaster.counted(driven, diff, looked)) / 60

    @Test fun aJamFarAheadOnTheCommonRoadCountsForNeither() {
        // 120 km along the route: 100 km ahead, long after the roads met again and beyond what the other road was looked
        // at for - it made every other route 12 min "faster" before
        assertEquals(0.0, counted(listOf(jam(120.0, 123.0, 12.0))), 0.01)
        assertEquals(0.0, counted(emptyList(), listOf(report(120.0, 12))), 0.01)
    }

    @Test fun aJamTheOtherRoadGoesRoundCounts() {
        // 35 to 38 km along: on the stretch between fork (30 km) and join (50 km)
        assertEquals(9.0, counted(listOf(jam(35.0, 38.0, 9.0))), 0.01)
        assertEquals(9.0, counted(emptyList(), listOf(report(36.0, 9))), 0.01)
        // far ahead but still on the stretch the other road goes round: known, and counted
        val far = NaviRouteDiff.Diff(60_000.0, 90_000.0, 60_000.0, 95_000.0, diff.oursLine, diff.otherLine)
        assertEquals(7.0, NaviFaster.delayS(emptyList(), listOf(jam(100.0, 102.0, 7.0)), driven, NaviFaster.counted(driven, far, looked)) / 60, 0.01)
    }

    @Test fun theCommonRoadCountsAsFarAsTheOtherWasLookedAt() {
        // before the fork: both roads have it, and the other road's look saw it too
        assertEquals(4.0, counted(listOf(jam(24.0, 25.0, 4.0))), 0.01)
        // after the join: the other road's look reaches 50 - 35 = 15 km beyond it (to 65 km along ours)
        assertEquals(5.0, counted(listOf(jam(55.0, 56.0, 5.0))), 0.01)
        assertEquals(0.0, counted(listOf(jam(70.0, 71.0, 5.0))), 0.01)
    }

    @Test fun reportsAndJamsAreNotAdded() {
        // the same jam as a report and in the flow: the larger, as the whole delay is counted
        assertEquals(9.0, counted(listOf(jam(35.0, 38.0, 6.0)), listOf(report(36.0, 9))), 0.01)
        // in a jam: its part still ahead
        assertEquals(5.0, NaviFaster.delayS(emptyList(), listOf(jam(15.0, 25.0, 10.0)), driven, NaviFaster.counted(driven, diff, looked)) / 60, 0.01)
    }

    @Test fun aRoadPutAwayIsNotOfferedAgainForTheSame() {
        val left = listOf(NaviFaster.Left(diff.mid, 12))
        assertTrue(NaviFaster.leftBefore(left, diff, 7))
        assertTrue(NaviFaster.leftBefore(left, diff, 16))
        // it saves 5 min more than when it was put away: worth asking again
        assertFalse(NaviFaster.leftBefore(left, diff, 17))
        // another road
        val elsewhere = NaviRouteDiff.Diff(10_000.0, 30_000.0, 10_000.0, 35_000.0, diff.oursLine, (10..30).map { at(it.toDouble(), -4.0) })
        assertFalse(NaviFaster.leftBefore(left, elsewhere, 7))
        assertTrue(NaviFaster.sameRoad(diff, diff.mid))
        assertFalse(NaviFaster.sameRoad(elsewhere, diff.mid))
        // the road a faster one was taken from is not offered back at once either (its middle is ours)
        val back = NaviRouteDiff.Diff(0.0, 20_000.0, 0.0, 20_000.0, diff.otherLine, diff.oursLine)
        assertTrue(NaviFaster.leftBefore(listOf(NaviFaster.Left(diff.oursMid, 12)), back, 6))
    }

    @Test fun anOfferIsGoneOnceItsForkIsPassed() {
        // found at 20 km, the roads part at 30 km
        assertFalse(NaviFaster.passed(30_000.0, 20_000.0, 20_000.0))
        assertFalse(NaviFaster.passed(30_000.0, 20_000.0, 29_800.0))
        assertTrue(NaviFaster.passed(30_000.0, 20_000.0, 29_950.0))
        assertTrue(NaviFaster.passed(30_000.0, 20_000.0, 31_000.0))
        // a fork right ahead (a standing jam): the offer holds for the first metres
        assertFalse(NaviFaster.passed(20_060.0, 20_000.0, 20_030.0))
        assertTrue(NaviFaster.passed(20_060.0, 20_000.0, 20_080.0))
        // a way round a closure has no fork kept: never gone by that
        assertFalse(NaviFaster.passed(null, 20_000.0, 90_000.0))
    }

    @Test fun countdownStartsWhenAnOfferIsReadyAndResetsOnPreview() {
        val requested = 100_000L
        for (latency in listOf(0L, 12_000L, 32_000L)) {
            val shown = requested + latency
            assertEquals(30_000L, NaviFaster.deadline(shown) - shown)
            val preview = shown + 27_000L
            assertEquals(30_000L, NaviFaster.deadline(preview) - preview)
        }
    }

    @Test fun onlyConfirmedClosuresAheadTakePriority() {
        val point = Position(longitude = 0.0, latitude = 0.0)
        val incident = NaviTraffic.Incident(8, point, 0, "")
        val ahead = NaviTraffic.Ahead(incident, 2_500.0, closed = true)
        val reports = listOf(NaviTraffic.Ahead(incident, 800.0, closed = true),
            NaviTraffic.Ahead(incident, 1_500.0, closed = false), ahead)
        assertEquals(ahead, NaviFaster.closureAhead(reports, 1_000.0, false))
        assertEquals(null, NaviFaster.closureAhead(reports, 1_000.0, true))
        assertEquals(null, NaviFaster.closureAhead(reports, 3_000.0, false))
    }

    @Test fun refreshingTheSameClosureDoesNotInvalidateTheDetour() {
        fun closed(end: Double) = NaviTraffic.Ahead(NaviTraffic.Incident(8, Position(longitude = 0.0, latitude = 0.0), 0, ""),
            2_500.0, end, closed = true)
        val before = closed(3_000.0)
        assertTrue(NaviFaster.sameClosure(before, closed(3_000.0)))
        assertFalse(NaviFaster.sameClosure(before, null))
        assertFalse(NaviFaster.sameClosure(before, closed(4_000.0)))
    }
}
