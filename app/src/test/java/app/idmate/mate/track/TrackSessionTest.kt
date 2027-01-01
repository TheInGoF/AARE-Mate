// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/** System L-156: a recording from its first metre to the next day. */
@RunWith(RobolectricTestRunner::class)
class TrackSessionTest {
    @get:Rule val folder = TemporaryFolder()

    private fun round(s: TrackSession, laps: Double, ms: Double, t0: Double = 0.0): Double {
        var t = t0; var d = 0.0
        while (d < laps * TrackSample.METRES) {
            val (la, lo) = TrackSample.place(d)
            s.speed(t, ms); s.position(t, la, lo, ms, 100.0); d += ms * 0.5; t += 0.5
        }
        return t
    }

    @Test fun lapsBestAndLine() {
        val s = TrackSession(emptyList(), emptyMap()) { 2450.0 }
        round(s, 0.9, 30.0)
        assertTrue(s.view.laps.isEmpty()); assertNull(s.view.lapSince); assertTrue("the way so far is drawn", s.view.line.size > 50)
        val two = TrackSession(emptyList(), emptyMap()) { 2450.0 }
        round(two, 3.3, 30.0)
        assertEquals(3, two.view.laps.size); assertNotNull(two.view.lapSince); assertNotNull(two.view.delta)
        assertSame(two.bestLap!!.points, two.view.line)
        assertEquals("an even speed on the flat", 108.0, two.view.speedKmh!!, 0.1)
        assertEquals(15.0, two.view.powerKw!!, 2.0)
    }

    /** The next day: the track is known from its gate, yesterday's best lap is the one to beat. */
    @Test fun keptForTheNextDay() {
        val file = folder.newFile("track.json").also { it.delete() }
        val kept = TrackStore(file)
        val s = TrackSession(kept.tracks, kept.drag) { 2450.0 }
        round(s, 2.3, 30.0)
        kept.keepTrack(s.gate!!, s.bestLap!!); kept.keepDrag(mapOf(DragKind.TO_100 to DragResult(DragKind.TO_100, 5.4, 78.0, 100.0)))
        val next = TrackStore(file)
        assertEquals(1, next.tracks.size); assertEquals(5.4, next.drag.getValue(DragKind.TO_100).seconds, 1e-9)
        assertEquals(s.bestLap!!.seconds, next.tracks[0].best.seconds, 1e-9)
        val again = TrackSession(next.tracks, next.drag) { 2450.0 }
        round(again, 1.5, 33.0)
        assertEquals(1, again.view.laps.size); assertEquals(s.bestLap!!.seconds, again.view.before!!, 1e-9)
        assertSame("faster than yesterday", again.laps[0], again.view.best); assertTrue(again.changed)
        // kept once more: still one track
        next.keepTrack(again.gate!!, again.bestLap!!); assertEquals(1, next.tracks.size)
        next.clear(); assertTrue(TrackStore(file).tracks.isEmpty())
    }

    /** A file cut off or of another make: begins anew instead of failing. */
    @Test fun aBrokenFile() {
        val file = folder.newFile("track.json"); file.writeText("{\"tracks\":[{\"gate\":[1]")
        assertTrue(TrackStore(file).tracks.isEmpty())
        file.writeText("{\"tracks\":[{\"gate\":[1]}]}"); assertTrue(TrackStore(file).tracks.isEmpty())
    }

    /** No speed from the car: the position's own gives the drag values. */
    @Test fun withoutTheCarsSpeed() {
        val s = TrackSession(emptyList(), emptyMap()) { 2450.0 }
        var t = 0.0; var d = 0.0
        while (t < 15) { val v = ((t - 4) * 5).coerceAtLeast(0.0); val (la, lo) = TrackSample.place(d); s.position(t, la, lo, v, null); d += v * 0.5; t += 0.5 }
        assertEquals(100 / 3.6 / 5, s.view.drag.getValue(DragKind.TO_100).seconds, 0.1); assertTrue(s.changed)
    }

    /** Nothing but places: the laps with their speeds all the same, no drag values. */
    @Test fun placesAlone() {
        val s = TrackSession(emptyList(), emptyMap()) { 2450.0 }
        var t = 0.0; var d = 0.0
        while (d < 2.3 * TrackSample.METRES) { val (la, lo) = TrackSample.place(d); s.position(t, la, lo, null, null); d += 30.0; t += 1.0 }
        assertEquals(2, s.view.laps.size); assertEquals(30.0, s.view.laps[1].vMean, 0.3); assertEquals(108.0, s.view.speedKmh!!, 2.0)
        assertEquals(TrackSample.METRES / 30, s.view.laps[1].seconds, 0.3); assertTrue(s.view.drag.isEmpty())
        // one handed on a moment after the last: no thousands of km/h
        val (la, lo) = TrackSample.place(d); s.position(t - 0.99, la, lo, null, null); assertEquals(108.0, s.view.speedKmh!!, 3.0)
    }

    @Test fun timesAsText() {
        assertEquals("1:23,46", lapTime(83.456, 2, Locale.GERMANY)); assertEquals("0:59.9", lapTime(59.98, 1, Locale.UK))
        assertEquals("2:00.00", lapTime(119.997, 2, Locale.UK)); assertEquals("0:05.0", lapTime(5.0, 1, Locale.UK))
    }
}
