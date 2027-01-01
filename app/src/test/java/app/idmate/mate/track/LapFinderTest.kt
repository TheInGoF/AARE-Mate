// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import app.idmate.mate.core.GeoMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** System L-156: the laps found in the positions alone. */
class LapFinderTest {
    private val lat0 = 50.0; private val lon0 = 10.0

    /** An oval of two straights of [straight] m and two half circles of [r] m; the place after [d] m. */
    private fun oval(d: Double, straight: Double = 600.0, r: Double = 80.0): Pair<Double, Double> {
        val arc = PI * r; val whole = 2 * straight + 2 * arc
        var s = d % whole
        if (s < straight) return s to 0.0
        s -= straight
        if (s < arc) return straight + r * sin(s / r) to r - r * cos(s / r)
        s -= arc
        if (s < straight) return straight - s to 2 * r
        s -= straight
        return -r * sin(s / r) to r + r * cos(s / r)
    }
    private val whole = 1200 + 2 * PI * 80.0
    private fun place(x: Double, y: Double) = lat0 + y / GeoMath.M_PER_DEG to lon0 + x / (GeoMath.M_PER_DEG * cos(Math.toRadians(lat0)))

    /** Drives the oval from [from] m on with [speed] m/s by the lap, a position every [every] s, trembling by [noise] m. */
    private fun drive(f: LapFinder, laps: Double, every: Double, noise: Double = 0.0, from: Double = 0.0, speed: (Int) -> Double = { 30.0 }) {
        val rnd = Random(7); var d = 0.0; var t = 0.0
        while (d < laps * whole) {
            val (x, y) = oval(from + d); val (la, lo) = place(x + rnd.nextGaussian() * noise, y + rnd.nextGaussian() * noise)
            val v = speed((d / whole).toInt())
            f.add(t, la, lo, v); d += v * every; t += every
        }
    }

    @Test fun theLoopIsFoundAndCounted() {
        for (every in listOf(0.1, 0.5, 1.0)) {
            val f = LapFinder(); drive(f, 4.3, every)
            assertEquals("every $every s", 4, f.laps.size)
            f.laps.forEach { assertEquals(whole / 30, it.seconds, 0.12); assertEquals(whole, it.metres, 12.0) }
            assertNotNull(f.lapSince)
        }
    }

    /** With the trembling of a real GPS the times still hold to some tenths. */
    @Test fun withATremblingPosition() {
        val f = LapFinder(); drive(f, 5.3, 1.0, noise = 2.0)
        assertEquals(5, f.laps.size)
        f.laps.forEach { assertEquals(whole / 30, it.seconds, 0.4) }
    }

    @Test fun eachLapItsOwnTime() {
        val f = LapFinder(); drive(f, 3.2, 0.5) { listOf(25.0, 30.0, 35.0, 30.0)[it] }
        assertEquals(3, f.laps.size)
        assertEquals(whole / 25, f.laps[0].seconds, 0.4)
        assertEquals(whole / 30, f.laps[1].seconds, 0.4)
        assertEquals(whole / 35, f.laps[2].seconds, 0.4)
        assertEquals(35.0, f.laps[2].vMax, 0.01)
    }

    /** Less than a lap, or the same road back the other way: nothing is counted. */
    @Test fun noLoopNoLap() {
        val f = LapFinder(); drive(f, 0.95, 0.5)
        assertTrue(f.laps.isEmpty()); assertNull(f.gate)
        val back = LapFinder(); var t = 0.0
        for (d in (0..1500 step 20) + (1500 downTo 0 step 20)) { val (la, lo) = place(d.toDouble(), 0.0); back.add(t, la, lo, 20.0); t += 1 }
        assertTrue(back.laps.isEmpty()); assertNull(back.gate)
    }

    /** A crossing of the own way at an angle is no lap (a track like an eight). */
    @Test fun anEightIsOneLap() {
        val f = LapFinder(); var t = 0.0
        // x = a sin(s), y = a sin(s) cos(s): crosses itself in the middle
        var n = 0
        while (n < 2 * 400 + 60) { val s = 2 * PI * n / 400; val (la, lo) = place(400 * sin(s), 400 * sin(s) * cos(s)); f.add(t, la, lo, 15.0); t += 0.5; n++ }
        assertEquals(2, f.laps.size)
        f.laps.forEach { assertEquals(200.0, it.seconds, 0.5) }
    }

    /** From the pits onto the track: the loop is closed where the track itself was first driven. */
    @Test fun withAWayIn() {
        val f = LapFinder(); var t = 0.0
        for (d in 0 until 400 step 15) { val (la, lo) = place(100.0 + d * 0.5, -200.0 + d * 0.5); f.add(t, la, lo, 15.0); t += 1 }
        var d = 300.0
        while (d < 300 + 2.3 * whole) { val (x, y) = oval(d); val (la, lo) = place(x, y); f.add(t, la, lo, 30.0); d += 15.0; t += 0.5 }
        assertEquals(2, f.laps.size)
        f.laps.forEach { assertEquals(whole / 30, it.seconds, 0.6) }
    }

    /** A track from another day: known at its gate, counted from the first crossing. */
    @Test fun aKnownTrack() {
        val first = LapFinder(); drive(first, 2.3, 0.5)
        val known = KnownTrack(first.gate!!, first.laps[0].metres, first.laps[0])
        val again = LapFinder(listOf(known)); drive(again, 2.3, 0.5, from = 900.0) { 33.0 }
        assertEquals(known, again.track)
        assertEquals(1, again.laps.size.coerceAtMost(1)); assertEquals(whole / 33, again.laps[0].seconds, 0.2)
    }

    /** Ahead of the best lap is minus, and grows evenly with an even advantage. */
    @Test fun aheadAndBehind() {
        val f = LapFinder(); drive(f, 1.3, 0.5)
        val best = f.laps[0]; val c = LapCompare(best)
        val g = LapFinder(listOf(KnownTrack(f.gate!!, best.metres, best)))
        var d = -60.0; var t = 0.0; val seen = ArrayList<Pair<Double, Double>>()
        while (d < whole - 30) {
            val (x, y) = oval(d + whole); val (la, lo) = place(x, y); g.add(t, la, lo, 33.0)
            val since = g.lapSince
            if (since != null) c.delta(g.last!!, t - since)?.let { seen += (t - since) to it }
            d += 16.5; t += 0.5
        }
        assertTrue(seen.size > 60)
        for ((since, delta) in seen) assertEquals(since - since * 33 / 30, delta, 0.25)
        assertTrue(abs(seen.last().second) > 3)
    }

    @Test fun directionsAndTimes() {
        assertEquals(20.0, LapFinder.turn(350.0, 10.0), 1e-9); assertEquals(180.0, LapFinder.turn(0.0, 180.0), 1e-9)
        assertEquals(0.5, LapFinder.timeShare(0.5, 20.0, 20.0), 1e-9)
        // from 10 to 30 m/s in one second: after half the way more than half the time
        val s = LapFinder.timeShare(0.5, 10.0, 30.0)
        assertEquals(0.5 * 20, 10 * s + 10 * s * s, 1e-9)
    }
}
