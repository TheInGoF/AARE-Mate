// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import app.idmate.mate.navi.guide.NaviFarClosure.Known
import app.idmate.mate.navi.guide.NaviFarClosure.Stage
import app.idmate.mate.navi.traffic.NaviClosures
import app.idmate.mate.navi.traffic.NaviTraffic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/** Navi L-088, I-123: a road closed far ahead is gone round in time, but not for nothing. The car is 20 km along a route of 400 km. */
class NaviFarClosureTest {
    private val driven = 20_000.0
    private val length = 400_000.0
    private val clock = 1_800_000_000_000L
    private val now = 50_000_000L
    private val min = 60_000L
    private fun at(km: Double) = Position(longitude = 12.0, latitude = 48.0 + km / 111.2)
    /** A closure so many km ahead of the car. */
    private fun closed(km: Double, text: String = "Gesperrt", road: String = "A9", ends: Long? = null, closed: Boolean = true) =
        NaviTraffic.Ahead(NaviTraffic.Incident(8, at(km), null, text, 4, road, ends), driven + km * 1000, driven + km * 1000 + 3_000, along = true, closed = closed)
    private fun next(vararg c: NaviTraffic.Ahead, known: List<Known> = emptyList(), atMs: Long = now, drivenM: Double = driven) =
        NaviFarClosure.next(c.toList(), drivenM, length, known, atMs, clock)

    @Test fun aClosureIsLookedAtAsSoonAsItIsKnown() {
        for (km in listOf(20.0, 51.0, 120.0, 350.0)) assertEquals("$km km", driven + km * 1000, next(closed(km))!!.alongM, 0.0)
        // nearer than 20 km: gone round at once, as before
        assertNull(next(closed(19.9)))
    }

    @Test fun whatIsNoClosureIsLeftAlone() {
        assertNull("motorway works are driven through (E-035)", next(closed(80.0, closed = false)))
        assertNull("a closed road of the flow alone counts when near", next(closed(25.0, text = "", road = "")))
        assertNull("the destination itself", next(closed(379.5)))
    }

    @Test fun aClosureOverBeforeTheCarIsThereIsNotGoneRound() {
        // 120 km on: 55 min at the earliest
        assertNull(next(closed(120.0, ends = clock + 30 * min)))
        assertEquals(driven + 120_000, next(closed(120.0, ends = clock + 50 * min))!!.alongM, 0.0)
        assertEquals("closed for hours", driven + 120_000, next(closed(120.0, ends = clock + 180 * min))!!.alongM, 0.0)
        assertEquals("an end long past says nothing", driven + 120_000, next(closed(120.0, ends = clock - 60 * min))!!.alongM, 0.0)
        // the next closure counts all the same
        assertEquals(driven + 200_000, next(closed(120.0, ends = clock + 30 * min), closed(200.0))!!.alongM, 0.0)
    }

    @Test fun toldOnceThenAskedBeforeTheRoadsPart() {
        assertFalse(NaviFarClosure.offerNow(90_000.0))
        assertTrue(NaviFarClosure.offerNow(20_000.0))
        // the closure 120 km on, the roads part 40 km before it
        val told = listOf(Known(at(120.0), Stage.TOLD, now, forkBeforeM = 40_000.0))
        assertNull("just told", next(closed(120.0), known = told, atMs = now + 30 * min))
        // 59 km on: 21 km to the fork
        assertNull(next(closed(120.0), known = told, drivenM = driven + 59_000))
        // 61 km on: 19 km to the fork
        assertEquals(driven + 120_000, next(closed(120.0), known = told, drivenM = driven + 61_000)!!.alongM, 0.0)
    }

    @Test fun aNoHoldsAndAnOfferMissedComesBack() {
        assertNull(next(closed(80.0), known = listOf(Known(at(80.0), Stage.PUT_AWAY, now)), atMs = now + 120 * min))
        for (s in listOf(Stage.OFFERED, Stage.NO_WAY)) {
            assertNull(next(closed(80.0), known = listOf(Known(at(80.0), s, now)), atMs = now + 9 * min))
            assertEquals(s.name, driven + 80_000, next(closed(80.0), known = listOf(Known(at(80.0), s, now)), atMs = now + 10 * min)!!.alongM, 0.0)
        }
        // a closure the driver said no to does not keep the next one back, nor is it kept from
        val a = closed(80.0); val b = closed(150.0)
        val known = listOf(Known(at(80.0), Stage.PUT_AWAY, now))
        assertSame(b, next(a, b, known = known))
        assertEquals(listOf(b), NaviFarClosure.toAvoid(listOf(a, b), driven, length, known, clock))
        assertEquals(listOf(a, b), NaviFarClosure.toAvoid(listOf(a, b), driven, length, emptyList(), clock))
    }

    @Test fun aReportThatMovesALittleIsTheSameClosure() {
        val known = ArrayList(listOf(Known(at(80.0), Stage.PUT_AWAY, now)))
        assertNull(next(closed(81.0), known = known))
        assertEquals(driven + 83_000, next(closed(83.0), known = known)!!.alongM, 0.0)
        NaviFarClosure.put(known, Known(at(80.5), Stage.OFFERED, now))
        assertEquals(listOf(Stage.OFFERED), known.map { it.stage })
    }

    /** Valhalla takes 50 places to keep from: a long closure on top of the planned trip's went over it, and no way round was found at all. */
    @Test fun neverMorePointsThanTheRouteServerTakes() {
        val fresh = (0 until 48).map { at(it * 0.05) }; val trip = (0 until 44).map { at(200 + it * 0.05) }
        val all = NaviClosures.together(fresh, trip)
        assertEquals(NaviClosures.MAX_POINTS, all.size)
        assertEquals(all.size, all.distinct().size)
        assertTrue("both ends of each", listOf(fresh.first(), fresh.last(), trip.first(), trip.last()).all { it in all })
        assertEquals("few points: all of them", fresh.take(5) + trip.take(6), NaviClosures.together(fresh.take(5), trip.take(6)))
        assertEquals("none twice", trip, NaviClosures.together(trip.take(3), trip).sortedBy { it.latitude })
        assertEquals(NaviClosures.MAX_POINTS, NaviClosures.together(fresh.take(3), trip + fresh).size)
        assertEquals(trip, NaviClosures.together(emptyList(), trip))
    }
}
