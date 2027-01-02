// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a row is worth keeping: the stick's rules (IDTelemetry mod_telemetry.cpp). */
class RowCaptureTest {
    private var t = 1_000L
    private var lat = 52.0
    private fun go(c: RowCapture, secs: Int, kmh: Double, charging: Boolean = false, dc: Boolean = false, every: Int = 1): List<SendRow> {
        val out = mutableListOf<SendRow>()
        repeat(secs / every) {
            t += every; lat += kmh / 3.6 * every / 111_320.0
            c.feed(CarNow(t, kmh, lat, 13.0, charging = charging, dc = dc, soc = 50.0))?.let(out::add)
        }
        return out
    }

    @Test fun drivingByDistance() {
        for ((kmh, meters) in listOf(36.0 to 100, 72.0 to 150, 100.0 to 200, 130.0 to 350)) {
            val rows = go(RowCapture(), 600, kmh)
            val step = rows.zipWithNext { a, b -> (b.ts - a.ts) * kmh / 3.6 }
            assertTrue("$kmh km/h: $step", step.all { it >= meters && it < meters + 40 })
        }
    }

    @Test fun slowlyAtLeastOnceAMinute() {
        val rows = go(RowCapture(), 600, 3.6)
        assertTrue(rows.zipWithNext { a, b -> b.ts - a.ts }.all { it == 60L })
    }

    @Test fun atABend() {
        val c = RowCapture()
        assertNotNull(c.feed(CarNow(1, 30.0, 52.0, 13.0, heading = 0.0)))
        assertNull(c.feed(CarNow(2, 30.0, 52.0001, 13.0, heading = 11.0)))
        assertNotNull(c.feed(CarNow(3, 30.0, 52.0002, 13.0, heading = 13.0)))
        assertNull("two seconds between two bends", c.feed(CarNow(4, 30.0, 52.0003, 13.0, heading = 40.0)))
        assertNotNull(c.feed(CarNow(5, 30.0, 52.0003, 13.0, heading = 358.0)))
    }

    @Test fun theStandIsToldOnceAndAParkedCarIsSilent() {
        val c = RowCapture()
        go(c, 120, 50.0)
        assertEquals(1, go(c, 60, 0.0).size)
        assertTrue(go(c, 3600, 0.0, every = 30).isEmpty())
        assertNull(c.end())
    }

    @Test fun theStandIsNotLostWhenTheStickFallsAsleepAtOnce() {
        val c = RowCapture()
        go(c, 120, 50.0)
        assertTrue(go(c, 4, 0.0).isEmpty())
        assertEquals(0.0, c.end()!!.values["v"]!!, 0.0)
        assertNull(c.end())
        assertTrue("parked afterwards: nothing", go(c, 300, 0.0, every = 30).isEmpty())
        assertEquals("the next drive begins at once", t + 1, go(c, 5, 20.0).first().ts)
    }

    @Test fun charging() {
        val c = RowCapture()
        val dc = go(c, 600, 0.0, charging = true, dc = true)
        assertEquals(1L, dc.first().ts - (t - 600)); assertTrue(dc.zipWithNext { a, b -> b.ts - a.ts }.all { it == 15L })
        assertEquals(1.0, dc.first().values["dc"]!!, 0.0)
        val out = go(c, 120, 0.0)
        assertEquals("one row without the plug", 1, out.size); assertNull(out[0].values["c"])
        val ac = go(c, 3600, 0.0, charging = true, every = 30)
        assertTrue(ac.zipWithNext { a, b -> b.ts - a.ts }.all { it == 60L }); assertNull(ac[0].values["dc"])
    }

    @Test fun nothingNewSaysNothing() {
        val c = RowCapture()
        assertNotNull(c.feed(CarNow(100, 50.0, 52.0, 13.0)))
        assertNull(c.feed(CarNow(100, 50.0, 52.1, 13.0))); assertNull(c.feed(CarNow(90, 50.0, 52.1, 13.0)))
    }
}
