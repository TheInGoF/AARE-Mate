// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import android.content.Context
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.search.Places
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Assert.assertSame
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.spatialk.geojson.Position
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Navi L-055 (27.11.2026: "wenn die Route einfach fortgeführt werden kann und er nicht eine neue Route und Berechnung
 * berechnet … Problem ist natürlich jetzt unser App-Update"): the trip kept with its charging stops and its line, and the
 * stops still ahead of where the car is when it goes on. A made-up line north from Berlin.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class NaviResumeTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private fun north(km: Double) = Position(longitude = 13.4, latitude = 52.5 + km / 111.32)
    private val line = (0..300).map { north(it.toDouble()) }
    private val place = Places.Place("x", "", "Ziel", "", north(300.0).latitude, 13.4)
    private fun stop(km: Double) = ChargePlanner.Stop(Charger(Position(longitude = 13.401, latitude = north(km).latitude), 300, 6, "IONITY"),
        km * 1000, 12.0, 60.0, 22.0)

    @Before fun clean() { NaviResume.clear(ctx) }

    @Test fun theSpeedsPerStretchKept() {
        val legs = ChargeSpeed.Legs(listOf(stop(100.0).charger.at to 140, stop(220.0).charger.at to 120), 150)
        NaviResume.save(ctx, place, emptyList(), stops = listOf(stop(100.0), stop(220.0)), line = line, speeds = legs)
        val r = NaviResume.load(ctx)!!
        assertEquals(listOf(140, 120, 150), r.speeds!!.of(r.stops))
        NaviResume.save(ctx, place, emptyList(), line = line)
        assertEquals("none planned: none kept", null, NaviResume.load(ctx)!!.speeds)
    }

    /** Navi L-077 (c, e): the destination's least level and what the car took against the model go on with the trip. */
    @Test fun theLeastLevelAndWhatTheCarTookKept() {
        NaviResume.save(ctx, place, emptyList(), line = line, arriveLeast = 10.0,
            learned = app.idmate.mate.navi.charge.ChargeRolling.Learned(31.5, 25.0, 150.0))
        val r = NaviResume.load(ctx)!!
        assertEquals(10.0, r.arriveLeast!!, 1e-9)
        val l = r.learned!!
        assertEquals(31.5, l.takenPercent, 1e-9)
        assertEquals(25.0, l.modelPercent, 1e-9)
        assertEquals(150.0, l.km, 1e-9)
        NaviResume.save(ctx, place, emptyList(), line = line)
        assertNull("the reserve, nothing learned yet", NaviResume.load(ctx)!!.arriveLeast)
        assertNull(NaviResume.load(ctx)!!.learned)
        assertNull("nothing answered", NaviResume.load(ctx)!!.asked)
    }

    /** Navi L-077: the driver's answers on the way ("15 Min. Ruhe", "Weiter so") go on with the trip. */
    @Test fun theAnswersKept() {
        val kept = app.idmate.mate.navi.charge.NaviChargeAskRules.Problem(app.idmate.mate.navi.charge.NaviChargeAskRules.Kind.NOT_REACHED, "")
        NaviResume.save(ctx, place, emptyList(), line = line, asked = app.idmate.mate.navi.charge.NaviChargeAskRules.Saved(1_234_567L, mapOf(kept to 7.5)))
        val a = NaviResume.load(ctx)!!.asked!!
        assertEquals(1_234_567L, a.quietUntilMs)
        assertEquals(7.5, a.kept[kept]!!, 1e-9)
    }

    @Test fun keptWithStopsAndLine() {
        NaviResume.save(ctx, place, listOf(north(150.0) to "Halt"), kind = "FAST", stops = listOf(stop(100.0), stop(220.0)), line = line)
        val r = assertNotNull(NaviResume.load(ctx)).let { NaviResume.load(ctx)!! }
        assertEquals("FAST", r.kind)
        assertEquals(2, r.stops.size)
        assertEquals(300, r.stops[0].charger.kw); assertEquals("IONITY", r.stops[0].charger.operator)
        assertEquals(22.0, r.stops[0].chargeMinutes, 1e-9)
        assertTrue("thinned", r.line.size in 2..line.size)
        assertEquals(1, r.own.size)
    }

    @Test fun theStopTheCarStandsAtIsDone() {
        NaviResume.save(ctx, place, emptyList(), kind = "FAST", stops = listOf(stop(100.0), stop(220.0)), line = line)
        val r = NaviResume.load(ctx)!!
        // at the first charger (an update of the app while it charges): only the second is ahead
        assertEquals(listOf(220_000.0), r.stopsAhead(Position(longitude = 13.4012, latitude = north(100.05).latitude)).map { it.atM })
        // further on, past the first one: the same
        assertEquals(listOf(220_000.0), r.stopsAhead(north(140.0)).map { it.atM })
        // before the first: both
        assertEquals(2, r.stopsAhead(north(20.0)).size)
    }

    @Test fun anOldSaveHasNoPlan() {
        NaviResume.save(ctx, place, emptyList())
        val r = NaviResume.load(ctx)!!
        assertTrue(r.stops.isEmpty() && r.line.isEmpty())
        assertEquals(null, r.kind)
    }

    /**
     * Navi I-082 (29.11.2026: "wenn ich nach der Ladung losfahre, wäre es cool, wenn erstmal alles da ist wie vor der
     * Ladung auch"): the way on kept at a charging stop is taken where it was asked from, over the same stops, and goes
     * with the stop once the car left it or a new trip began.
     */
    @Test fun theWayOnKeptAtTheStop() {
        val at = north(100.0)
        val vias = listOf(NaviSession.Via(stop(220.0).charger.at, true), NaviSession.Via(north(250.0), false))
        NaviResume.saveWay(ctx, at, "FAST", vias, "{\"routes\":[]}".toByteArray(), nowMillis = 1_000_000)
        val w = NaviResume.loadWay(ctx)!!
        assertEquals("{\"routes\":[]}", String(w.bytes))
        assertEquals(listOf(true, false), w.vias.map { it.charger })
        assertTrue("the car where it was asked from", w.usableAt(north(100.1), nowMillis = 1_000_000 + 40 * 60_000))
        assertTrue("the car gone on: asked anew", !w.usableAt(north(101.0), nowMillis = 1_000_000))
        assertTrue("from the night before: asked anew", !w.usableAt(at, nowMillis = 1_000_000 + NaviResume.WAY_VALID_MS + 1))
        assertTrue("over the same charger", w.over(listOf(stop(220.0))))
        assertTrue("the plan changed since", !w.over(listOf(stop(200.0))))
        assertTrue("a stop more", !w.over(listOf(stop(220.0), stop(280.0))))
        NaviResume.clearKept(ctx)
        assertEquals(null, NaviResume.loadWay(ctx))
    }

    /** Navi I-082 ("mit wie viel Prozent ich dort abfahren sollte"): the charge target kept, the minutes from the level then. */
    @Test fun theChargeTargetKept() {
        val tg = NaviKeep.ChargeTarget(75.0, 18.0, 10.0, true, "IONITY Musterstadt", 120, false, false)
        NaviResume.saveTarget(ctx, stop(100.0).charger.at, 300, tg, soc = 40.0)
        val k = NaviResume.loadTarget(ctx)!!
        assertEquals(75.0, k.percent, 1e-9)
        assertEquals(120, k.kmh)
        val later = k.now(60.0) { from, to -> (to - from) / 2 }
        assertEquals("the minutes from the level now", 7.5, later.minutes, 1e-9)
        assertEquals(10.0, later.arrivePercent, 1e-9)
        val done = k.now(80.0) { _, _ -> 99.0 }
        assertTrue(done.ready)
        assertEquals("charged beyond: more at the end", 15.0, done.arrivePercent, 1e-9)
        // reached already when it was kept: the level at the end as charged to the target
        NaviResume.saveTarget(ctx, stop(100.0).charger.at, 300, NaviKeep.ChargeTarget(70.0, 0.0, 18.0, true, null, null, false, true), soc = 78.0)
        assertEquals(10.0, NaviResume.loadTarget(ctx)!!.arrivePercent, 1e-9)
        NaviResume.clear(ctx)
        assertEquals(null, NaviResume.loadTarget(ctx))
    }

    /** Navi I-090: a copy of the trip loaded while it was guided is no trip to go on with once the driver ended it. */
    @Test fun aCopyEndsWithTheTripKept() {
        val now = 1_800_000_000_000L
        NaviResume.save(ctx, place, listOf(north(50.0) to "Halt"), nowMillis = now, line = line)
        val held = NaviResume.load(ctx, now + 1_000)!!
        assertSame(held, NaviResume.current(ctx, held, now + 2_000))
        // saved again on the way (a stop reached, the backup every 2 min): the newer one takes the copy's place
        NaviResume.save(ctx, place, emptyList(), nowMillis = now + 120_000, line = line)
        val newer = NaviResume.current(ctx, held, now + 121_000)!!
        assertEquals(now + 120_000, newer.atMillis)
        assertEquals(0, newer.own.size)
        // "Navigation beenden": gone, whatever copy the screen holds
        NaviResume.clear(ctx)
        assertNull(NaviResume.current(ctx, held, now + 122_000))
        assertNull(NaviResume.current(ctx, newer, now + 122_000))
    }

    @Test fun aStationOnTheSameStraightIsStillAhead() {
        val road = listOf(north(0.0), north(10.0))
        val r = NaviResume.Saved(place, emptyList(), 0L, stops = listOf(stop(4.0)), line = road)
        assertEquals(listOf(4000.0), r.stopsAhead(north(2.0)).map { it.atM })
        assertTrue(r.stopsAhead(north(4.0)).isEmpty())
        assertTrue(r.stopsAhead(north(5.0)).isEmpty())
    }

    @Test fun aCachedWayRequiresTheSameStopsInOrder() {
        val stops = listOf(stop(100.0), stop(220.0))
        val vias = stops.map { NaviSession.Via(it.charger.at, true) }
        val way = NaviResume.Way(north(0.0), 0L, "FAST", vias, byteArrayOf())
        assertTrue(way.over(stops))
        assertTrue(!way.over(stops.reversed()))
        assertTrue(!way.over(listOf(stops.first(), stops.first())))
    }
}
