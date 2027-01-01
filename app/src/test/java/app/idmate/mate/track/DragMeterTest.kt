// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import app.idmate.mate.navi.vehicle.EnergyModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** System L-156: the drag values and the power at the road, out of the speed. */
class DragMeterTest {
    private fun feed(m: DragMeter, every: Double, until: Double, from: Double = 0.0, v: (Double) -> Double): List<DragResult> {
        val out = ArrayList<DragResult>(); var t = from
        while (t <= until) { out += m.add(t, v(t)); t += every }
        return out
    }
    private fun List<DragResult>.of(k: DragKind) = filter { it.kind == k }

    /** 5 m/s2 from a standstill at 3.37 s: started by itself, the same values at every rate of the reports. */
    @Test fun fromAStandstill() {
        for (every in listOf(0.1, 0.25, 1.0)) {
            val r = feed(DragMeter(), every, 20.0) { t -> ((t - 3.37) * 5).coerceIn(0.0, 60.0) }
            val why = "every $every s"
            assertEquals(why, 50 / 3.6 / 5, r.of(DragKind.TO_50).single().seconds, 0.02)
            assertEquals(why, 100 / 3.6 / 5, r.of(DragKind.TO_100).single().seconds, 0.02)
            assertEquals(why, 40 / 3.6 / 5, r.of(DragKind.FROM_80).single().seconds, 0.02)
            assertEquals(why, 100 / 3.6 / 5, r.of(DragKind.FROM_100).single().seconds, 0.05)
            assertEquals(why, sqrt(2 * 201.168 / 5), r.of(DragKind.EIGHTH).single().seconds, 0.05)
            val quarter = r.of(DragKind.QUARTER).single()
            assertEquals(why, 60 / 5 + (402.336 - 360) / 60, quarter.seconds, 0.1)
        }
    }

    /** 100 to the top: ends where the speed no longer rises; the hold itself does not count. */
    @Test fun toTheTop() {
        val m = DragMeter()
        val r = feed(m, 0.2, 30.0) { t -> minOf(20 + 2.0 * t, 50.0) }
        val top = r.of(DragKind.TO_TOP).single()
        assertEquals(180.0, top.endKmh, 1.5); assertEquals((50 - 100 / 3.6) / 2, top.seconds, 0.2)
        // let off at 150: no top
        assertTrue(feed(DragMeter(), 0.2, 20.0) { t -> if (t < 11) 20 + 2 * t else 42 - 3 * (t - 11) }.of(DragKind.TO_TOP).isEmpty())
    }

    /** Rolled along in traffic, or let off in between: no value. */
    @Test fun notEverythingCounts() {
        assertTrue(feed(DragMeter(), 0.5, 80.0) { t -> 20 + 0.2 * t }.isEmpty())
        val off = feed(DragMeter(), 0.2, 20.0) { t -> if (t < 4) 20 + 2 * t else if (t < 6) 28 - 2 * (t - 4) else 24 + 3 * (t - 6) }
        assertEquals("only the second pull would do, and it began above 80", 0, off.of(DragKind.FROM_80).size)
        // an interruption of the reports: nothing across it
        val m = DragMeter(); feed(m, 0.2, 2.0) { t -> 5 * t }
        assertTrue(feed(m, 0.2, 12.0, from = 8.0) { t -> 30 + (t - 8) }.none { it.kind == DragKind.TO_100 })
    }

    /** Some cars report nothing while they stand. */
    @Test fun afterALongSilence() {
        val m = DragMeter(); m.add(0.0, 0.0)
        val r = feed(m, 0.2, 40.0, from = 30.1) { t -> (t - 30) * 5 }
        assertEquals(100 / 3.6 / 5, r.of(DragKind.TO_100).single().seconds, 0.02)
    }

    @Test fun braking() {
        for (every in listOf(0.1, 0.5)) {
            val r = feed(DragMeter(), every, 12.0) { t -> (35 - 9 * (t - 1).coerceAtLeast(0.0)).coerceAtLeast(0.0) }.of(DragKind.BRAKE).single()
            val x = 100 / 3.6
            assertEquals(x / 9, r.seconds, 0.05); assertEquals(x * x / 18, r.metres, 1.5)
        }
        assertTrue("rolled out", feed(DragMeter(), 0.5, 40.0) { t -> (35 - 1.5 * t).coerceAtLeast(0.0) }.isEmpty())
    }

    @Test fun theBetterOne() {
        fun r(k: DragKind, s: Double, m: Double = 0.0, v: Double = 0.0) = DragResult(k, s, m, v)
        assertTrue(DragKind.TO_100.better(r(DragKind.TO_100, 5.4), r(DragKind.TO_100, 5.6)))
        assertTrue(DragKind.BRAKE.better(r(DragKind.BRAKE, 3.0, 35.0), r(DragKind.BRAKE, 2.9, 36.0)))
        assertTrue(DragKind.TO_TOP.better(r(DragKind.TO_TOP, 12.0, v = 180.0), r(DragKind.TO_TOP, 4.0, v = 140.0)))
        assertFalse(DragKind.TO_TOP.better(r(DragKind.TO_TOP, 12.0, v = 180.5), r(DragKind.TO_TOP, 11.0, v = 180.0)))
    }

    /** The example given: the ID.7 GTX at 100 km/h gaining 3.5 m/s2 puts about 250 kW on the road. */
    @Test fun powerAtTheRoad() {
        val mass = EnergyModel.Car(capacityWh = 86_000, socPercent = 50.0, gtx = true).massKg
        assertEquals(251.0, EnergyModel.roadW(100 / 3.6, 3.5, 0.0, mass, 15.0) / 1000, 1.0)
        val p = RoadPower()
        assertNull(p.watts(mass, 15.0))
        var t = 0.0; while (t < 3) { p.speed(t, 25 + 3.5 * t); t += 0.2 }
        val v = 25 + 3.5 * 2.3
        assertEquals(EnergyModel.roadW(v, 3.5, 0.0, mass, 15.0), p.watts(mass, 15.0)!!, 15_000.0)
        // at an even 100 km/h only the air and the tyres; one in a hundred uphill takes 6.7 kW more
        val even = RoadPower(); var s = 0.0; while (s < 5) { even.speed(s, 100 / 3.6); s += 0.2 }
        val flat = even.watts(mass, 15.0)!!
        assertEquals(12.8, flat / 1000, 0.3)
        for (m in 0..400 step 10) even.height(m.toDouble(), 100 + m * 0.01)
        assertEquals(6.7, (even.watts(mass, 15.0)!! - flat) / 1000, 0.2)
    }
}
