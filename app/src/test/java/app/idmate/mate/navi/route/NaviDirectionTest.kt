// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * Navi L-068 (04.12.2026: "ich wähle die Alternativroute, dass ich über Berlin fahren möchte ... dann soll er auch bei dieser
 * groben Richtung bleiben ... Ladestation, aber Hannover ist besser, und dann sagt er wieder, ich soll über Hannover fahren").
 * Two roads from the same start to the same end: both go west-east for 40 km, then one east and north ("Berlin"), the other
 * north and east ("Hannover").
 */
class NaviDirectionTest {
    private fun line(vararg p: Pair<Double, Double>, step: Double = 0.01): List<Position> {
        val out = ArrayList<Position>()
        for (i in 1 until p.size) {
            val (ax, ay) = p[i - 1]; val (bx, by) = p[i]
            val n = Math.max(1, (Math.max(Math.abs(bx - ax), Math.abs(by - ay)) / step).toInt())
            for (k in 0 until n) out += Position(longitude = ax + (bx - ax) * k / n, latitude = ay + (by - ay) * k / n)
        }
        out += Position(longitude = p.last().first, latitude = p.last().second)
        return out
    }
    private val shared = arrayOf(11.0 to 52.0, 11.6 to 52.0)
    private val berlin = line(*shared, 13.4 to 52.0, 13.4 to 54.0)
    private val hannover = line(*shared, 11.6 to 54.0, 13.4 to 54.0)
    private val start = berlin.first(); private val end = berlin.last()
    /** a charger on the stretch both roads share */
    private val charger = Position(longitude = 11.5, latitude = 52.001)

    @Test fun pointsToDriveThroughOnTheChosenRoadBehindTheSharedStretch() {
        val a = NaviDirection.anchors(berlin, listOf(start, charger, end))
        // none on the short stretch to the charger, some on the long way on - and those on the Berlin road, not the other
        assertTrue(a.isNotEmpty() && a.all { it.first == 2 })
        assertTrue(a.all { NaviStops.offLineM(berlin, it.second) < 1.0 })
        assertTrue(a.any { NaviStops.offLineM(hannover, it.second) > 20_000 })
        // in the order driven
        val lons = a.map { it.second.longitude + it.second.latitude }
        assertEquals(lons.sorted(), lons)
    }

    @Test fun noneForAStopThatIsNotOnTheChosenRoad() {
        val elsewhere = Position(longitude = 12.0, latitude = 53.0)
        assertTrue(NaviDirection.anchors(berlin, listOf(start, charger, elsewhere)).isEmpty())
        // a short trip needs none
        assertTrue(NaviDirection.anchors(berlin, listOf(start, charger)).isEmpty())
    }

    /** Navi L-082 (a): a short alternative (two roads of some 24 km) has nothing but its line that keeps it. */
    @Test fun aShortAlternativeKeptCloseToItsLine() {
        val north = line(11.0 to 52.0, 11.0 to 52.08, 11.2 to 52.08, 11.2 to 52.0)
        val straight = line(11.0 to 52.0, 11.2 to 52.0)
        val ends = listOf(north.first(), north.last())
        assertTrue("as before without it", NaviDirection.anchors(north, ends).isEmpty())
        val a = NaviDirection.anchors(north, ends, close = true)
        assertTrue("${a.size}", a.size in 2..4)
        assertTrue(a.all { it.first == 1 && NaviStops.offLineM(north, it.second) < 1.0 })
        assertTrue(a.any { NaviStops.offLineM(straight, it.second) > 5_000 })
        assertTrue("round the corner: none", NaviDirection.anchors(north.take(3), listOf(north[0], north[2]), close = true).isEmpty())
        // a long stretch as before
        assertEquals(NaviDirection.anchors(berlin, listOf(start, end)), NaviDirection.anchors(berlin, listOf(start, end), close = true))
    }

    @Test fun aRouteLedAstrayByAPointDoesNotFit() {
        val road = line(11.0 to 52.0, 11.0 to 52.2)   // some 22 km
        assertTrue(NaviDirection.fits(road, 23_000.0))
        assertTrue(!NaviDirection.fits(road, 32_000.0))
    }

    @Test fun ofTwoNewRoutesTheOneOnTheChosenRoad() {
        // Valhalla's first is the other road
        assertEquals(1, NaviDirection.pick(berlin, listOf(hannover, berlin)))
        assertEquals(0, NaviDirection.pick(berlin, listOf(berlin, hannover)))
        // nothing chosen, or both alike: the choice made before (by jams) stays
        assertEquals(1, NaviDirection.pick(null, listOf(hannover, berlin), 1))
        assertEquals(1, NaviDirection.pick(berlin, listOf(berlin, berlin), 1))
    }

    @Test fun howMuchOfTheChosenRoadARouteRunsAlong() {
        assertEquals(1.0, NaviDirection.share(berlin, berlin), 0.01)
        val s = NaviDirection.share(berlin, hannover)
        assertTrue("share $s", s > 0.05 && s < 0.25)   // the shared 40 km of some 400
    }

    @Test fun theCarFarFromTheChosenRoadHasLeftIt() {
        val onIt = Position(longitude = 12.5, latitude = 52.003)
        val ahead = NaviDirection.ahead(berlin, onIt)
        assertNotNull(ahead)
        assertTrue(ahead!!.size < berlin.size && ahead.first().longitude > 12.4)
        assertNull(NaviDirection.ahead(berlin, Position(longitude = 11.6, latitude = 53.0)))
    }
}
