// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * System I-150 (27.11.2026: "der Mini-Pfeil zeigt die ganze Zeit Richtung Norden … es läuft immer nur ein bisschen mit und
 * dann pausiert das wieder"): the car carried on between places, its direction from its moves.
 */
class CarMotionTest {
    private fun east(m: Double) = Position(longitude = 12.5 + m / (111_320.0 * Math.cos(Math.toRadians(52.5))), latitude = 52.5)

    @Test fun carriedOnBetweenPlacesAndHeadingEast() {
        val d = CarMotion()
        // 36 m/s (130 km/h) to the east, a place every 5 s, no heading from the stick
        d.place(east(0.0), null, 0)
        d.place(east(180.0), null, 5_000)
        val (p, h) = d.at(7_500)!!
        assertEquals(90.0, h!!, 1.0)
        // half way to the next place, not standing at the last one
        assertEquals(270.0, GeoMath.metres(east(0.0), p), 15.0)
        // and on after the next one without a stop
        d.place(east(360.0), null, 10_000)
        val later = d.at(12_000)!!.first
        assertTrue(GeoMath.metres(east(0.0), later) > 400)
    }

    @Test fun placesFarApartCarriedOnTillTheNext() {
        // System I-151: the stick's places 10 s apart at 30 m/s - not standing after 6 s, then jumping
        val d = CarMotion()
        for (k in 0..4) d.place(east(300.0 * k), null, 10_000L * k)
        val at9 = d.at(40_000 + 9_000)!!.first
        assertEquals(1200.0 + 270.0, GeoMath.metres(east(0.0), at9), 20.0)
        // and still at most the longest look ahead when nothing comes
        val gone = d.at(40_000 + 60_000)!!.first
        assertTrue(GeoMath.metres(east(0.0), gone) <= 1200.0 + 30.0 * CarMotion.AHEAD_MAX_MS / 1000 + 1)
    }

    @Test fun aNewPlaceCorrectsSoftly() {
        val d = CarMotion()
        d.place(east(0.0), null, 0); d.place(east(180.0), null, 5_000)
        val before = d.at(9_999)!!.first
        d.place(east(330.0), null, 10_000)                          // a bit behind what was carried on
        val right = d.at(10_000)!!.first
        assertTrue("no jump back", GeoMath.metres(before, right) < 5)
        val settled = d.at(11_100)!!.first
        assertEquals(330.0 + 30.0 * 1.1, GeoMath.metres(east(0.0), settled), 25.0)
    }

    @Test fun standingStaysAndTheSticksHeadingCounts() {
        val d = CarMotion()
        d.place(east(0.0), 45.0, 0)
        assertEquals(GeoMath.metres(east(0.0), d.at(4_000)!!.first), 0.0, 0.5)
        d.place(east(150.0), 80.0, 5_000)
        assertEquals(80.0, d.at(5_500)!!.second!!, 1e-9)
    }

    /** Navi I-126: the largest step and the largest way back on the map at 30 pictures a second, a place each second. */
    private fun steps(speedMs: Double, every: Long, carried: Boolean): Double {
        val d = CarMotion(); var at: Position? = null; var most = 0.0; var shown: Position? = null
        for (ms in 0L..30_000L step 33L) {
            if (ms / every != (ms - 33) / every || ms == 0L) {
                val fix = east(speedMs * ms / 1000 + if ((ms / every) % 2 == 0L) 1.0 else -1.0)       // the GPS's own noise
                at = fix; d.place(fix, 90.0, ms, speedMs)
            }
            val now = if (carried) d.at(ms)!!.first else at!!
            if (ms > 2_000) shown?.let { most = maxOf(most, GeoMath.metres(it, now)) }
            shown = now
        }
        return most
    }

    @Test fun withoutARouteTheCarRunsInsteadOfJumping() {
        for (every in listOf(1_000L, 2_000L)) for (v in listOf(8.3, 13.9, 27.8, 36.1)) {
            assertTrue("before: jumps", steps(v, every, carried = false) > v * every / 1000 * 0.8)
            val now = steps(v, every, carried = true)
            assertTrue("$v m/s every $every ms: step $now m", now < v * 0.033 * 1.6 + 0.1)
        }
    }

    @Test fun stoppedStandsAtItsPlace() {
        val d = CarMotion()
        for (k in 0..5) d.place(east(10.0 * k), 90.0, 1_000L * k, 10.0)
        d.place(east(55.0), 90.0, 6_000, 0.0)
        assertTrue(d.moving(6_500))
        for (ms in listOf(7_100L, 9_000L, 30_000L)) assertEquals(55.0, GeoMath.metres(east(0.0), d.at(ms)!!.first), 0.3)
        assertTrue("nothing to draw while standing", !d.moving(7_100))
        // the very same place again, now standing: not carried on past it either
        d.place(east(60.0), 90.0, 8_000, 5.0); d.place(east(60.0), 90.0, 9_000, 0.0)
        assertEquals(60.0, GeoMath.metres(east(0.0), d.at(12_000)!!.first), 0.3)
    }

    @Test fun theArrowTurnsTheShortWay() {
        val a = CarMotion.turned(350.0, 20.0, 100)
        assertTrue("$a", a > 350.0 && a < 360.0)
        assertEquals(20.0, CarMotion.turned(350.0, 20.0, 5_000), 0.01)
    }
}
