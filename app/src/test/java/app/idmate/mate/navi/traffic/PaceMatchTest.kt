// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.guide.NaviLimits
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Navi L-083: from a drive to the time from junction to junction. The answer is a real one of Valhalla 3.9 over a made-up
 * network (test resource valhalla/trace.json): from 100 m on along way 100 (limit 50, driven at 50, 30 s standing 20 m
 * before the junction at 1400 m), way 101 from 2000 m on (limit 100, driven at 90), then a motorway without a limit at 150.
 */
@RunWith(RobolectricTestRunner::class)
class PaceMatchTest {
    private val sample = JSONObject(javaClass.getResource("/valhalla/trace.json")!!.readText())
    private val track = sample.getJSONArray("track").let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { PaceMatch.At(it.getDouble(0), it.getDouble(1), it.getDouble(2)) } } }
    private val answer get() = JSONObject(sample.getJSONObject("answer").toString())
    private fun PaceMatch.Stretch.kmh(part: Int) = metres / parts.size / parts[part] * 3.6
    private fun PaceMatch.Found.pieces() = stretches.sumOf { it.parts.size }

    @Test fun eachRoadWithItsTime() {
        val f = PaceMatch.find(track, answer, began = true).stretches
        // whole roads only: 500-1400, 1400-2000 and way 101; not the first one (began within) and not the motorway (still on it)
        assertEquals(listOf(100L, 100L, 101L), f.map { it.way })
        assertEquals(listOf(50, 50, 100), f.map { it.limit })
        assertEquals(listOf(5, 3, 16), f.map { it.parts.size })
        for ((s, m) in f.zip(listOf(900.0, 600.0, 3_162.0))) assertEquals(m, s.metres, m * 0.01)
        assertTrue(f.all { it.metres / it.parts.size <= PaceMatch.PART_M })
        for (p in 0..3) assertEquals(50.0, f[0].kmh(p), 3.0)
        for (p in 0..2) assertEquals(50.0, f[1].kmh(p), 3.0)
        for (p in 1..15) assertEquals(90.0, f[2].kmh(p), 4.0)
        // standing before the junction counts to the road before it: 180 m in 13 + 30 s, 900 m in 65 + 30 s
        assertEquals(43.0, f[0].parts[4], 1.5)
        assertEquals(95.0, f[0].seconds, 2.0)
        // one after another without a gap, each as long as it says
        for ((a, b) in f.zipWithNext()) assertEquals(0.0, GeoMath.metres(a.line.last(), b.line.first()), 0.5)
        for (s in f) assertEquals(s.metres, s.line.zipWithNext { a, b -> GeoMath.metres(a, b) }.sum(), s.metres * 0.01)
    }

    /** The drive's first and last 300 m stay out; the road after the last one used comes with the next track, once. */
    @Test fun theNextTrackGoesOnWhereThisOneEnded() {
        val short = track.filter { it.t < 200 }
        val cut = answer.apply { /* the track as it was at 200 s: on way 101 */
            val m = getJSONArray("matched_points"); while (m.length() > short.size) m.remove(m.length() - 1) }
        val first = PaceMatch.find(short, cut, began = true)
        assertEquals(listOf(100L), first.stretches.map { it.way }.distinct())
        assertEquals(8, first.pieces())
        // kept from the end of way 100, so that way 101 is whole next time
        assertTrue(track[first.keepFrom].t in 160.0..169.0)
        // nothing whole yet: all of it is kept
        assertEquals(0, PaceMatch.find(track.take(30), answer.apply { val m = getJSONArray("matched_points"); while (m.length() > 30) m.remove(m.length() - 1) }, true).keepFrom)
    }

    @Test fun theStartStaysQuiet() {
        // as if the drive had begun 50 m before the junction: the road after it lies within the first 300 m
        val a = answer.apply { getJSONArray("edges").getJSONObject(0).put("length", 0.05).put("source_percent_along", 0.9) }
        assertEquals(19, PaceMatch.find(track, a, began = true).pieces())
        assertEquals(24, PaceMatch.find(track, a, began = false).pieces())
    }

    @Test fun nonsenseGivesNothing() {
        assertTrue(PaceMatch.find(track, JSONObject(), true).stretches.isEmpty())
        // a position far off in time: 1400 m in two seconds
        val jumped = track.map { PaceMatch.At(it.t / 50, it.lat, it.lon) }
        assertTrue(PaceMatch.find(jumped, answer, true).stretches.all { s -> s.parts.indices.all { s.kmh(it) < 300 } })
    }

    /** The few metres inside a junction, passed fast: nothing that could be refused as too quick. */
    @Test fun theInsideOfAJunctionIsLeftOut() {
        val a = answer.apply { getJSONArray("edges").getJSONObject(2).put("length", 0.004) }
        assertTrue(PaceMatch.find(track, a, began = false).stretches.all { it.metres > 5 })
    }

    @Test fun whatIsSent() {
        val s = PaceMatch.find(track, answer, began = true).stretches
        val j = s.first().json()
        assertEquals(setOf("weg", "limit", "m", "teile", "linie"), j.keys().asSequence().toSet())
        assertEquals(s.first().seconds, (0 until 5).sumOf { j.getJSONArray("teile").getDouble(it) }, 0.05)
        assertEquals(NaviLimits.UNLIMITED, NaviLimits.limitOf(JSONObject("""{"speed_limit":"unlimited"}""")))
        assertEquals(0, NaviLimits.limitOf(JSONObject()))
        assertEquals("map_snap", JSONObject(PaceMatch.request(track)).getString("shape_match"))
    }
}
