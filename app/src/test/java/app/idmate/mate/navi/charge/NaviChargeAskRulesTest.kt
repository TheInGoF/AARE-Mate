// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import app.idmate.mate.navi.charge.NaviChargeAskRules.Answer
import app.idmate.mate.navi.charge.NaviChargeAskRules.Kind
import app.idmate.mate.navi.charge.NaviChargeAskRules.Problem
import app.idmate.mate.navi.vehicle.EnergyModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * Navi L-077: the rolling planning asks instead of changing the route by itself - when it asks again ("Weiter so": only
 * 3 points worse or another problem; "15 Min. Ruhe"), when a planned stop counts as driven past, and what the car took
 * against the model going on with a new plan of the same trip.
 */
class NaviChargeAskRulesTest {
    private val w = ChargeTestWorld
    private val stopA = Problem(Kind.NOT_REACHED, "a")
    private val t0 = 1_000_000L

    @Test fun whatIsAsked() {
        assertEquals(Kind.NOT_REACHED, NaviChargeAskRules.kindOf(ChargeRolling.Kind.LOW, true))
        assertEquals(Kind.NOT_REACHED, NaviChargeAskRules.kindOf(ChargeRolling.Kind.MOVE, true))
        assertEquals(Kind.BETTER, NaviChargeAskRules.kindOf(ChargeRolling.Kind.MOVE, false))
        assertNull(NaviChargeAskRules.kindOf(ChargeRolling.Kind.KEEP, false))
    }

    @Test fun keptUntilThreePointsWorse() {
        val m = NaviChargeAskRules.Memory()
        assertTrue(m.mayAsk(stopA, 22.0, t0))
        m.answer(Answer.KEEP, stopA, 22.0, t0)
        assertFalse("the same again", m.mayAsk(stopA, 22.0, t0 + 60_000))
        assertFalse("a little worse", m.mayAsk(stopA, 19.5, t0 + 60_000))
        assertFalse("better", m.mayAsk(stopA, 25.0, t0 + 60_000))
        assertTrue("3 points worse", m.mayAsk(stopA, 19.0, t0 + 60_000))
        // another kind of problem, or another place, is asked at once
        assertTrue(m.mayAsk(Problem(Kind.BETTER, "a"), 22.0, t0 + 60_000))
        assertTrue(m.mayAsk(Problem(Kind.NOT_REACHED, "b"), 22.0, t0 + 60_000))
        assertTrue(m.mayAsk(Problem(Kind.NOT_REACHED, ""), 22.0, t0 + 60_000))
        // asked again 3 points worse and kept once more: from there on
        m.answer(Answer.KEEP, stopA, 19.0, t0 + 60_000)
        assertFalse(m.mayAsk(stopA, 17.0, t0 + 120_000))
        assertTrue(m.mayAsk(stopA, 16.0, t0 + 120_000))
    }

    @Test fun quietForAQuarterOfAnHour() {
        val m = NaviChargeAskRules.Memory()
        m.answer(Answer.QUIET, stopA, 22.0, t0)
        assertEquals(t0 + 15 * 60_000L, m.quietUntilMs)
        assertTrue(m.quiet(t0 + 14 * 60_000L))
        assertFalse("nothing, not even another problem", m.mayAsk(Problem(Kind.NOT_REACHED, "b"), 5.0, t0 + 14 * 60_000L))
        // then back to normal: the same problem is asked again (quiet is no "Weiter so")
        assertFalse(m.quiet(t0 + 15 * 60_000L))
        assertTrue(m.mayAsk(stopA, 22.0, t0 + 15 * 60_000L))
    }

    @Test fun takenForgetsWhatWasKept() {
        val m = NaviChargeAskRules.Memory()
        m.answer(Answer.KEEP, stopA, 22.0, t0)
        m.answer(Answer.TAKE, Problem(Kind.BETTER, "b"), 30.0, t0)
        assertTrue(m.mayAsk(stopA, 22.0, t0))
        m.answer(Answer.QUIET, stopA, 22.0, t0)
        m.clear()
        assertTrue("a new trip", m.mayAsk(stopA, 22.0, t0))
    }

    @Test fun useAgainstTheModel() {
        assertEquals(24, NaviChargeAskRules.usePercent(1.24))
        assertEquals(26, NaviChargeAskRules.usePercent(1.26))
        assertEquals(-10, NaviChargeAskRules.usePercent(0.9))
        assertEquals(0, NaviChargeAskRules.usePercent(1.0))
    }

    @Test fun seenOnlyWhileOnTheScreen() {
        val seen = NaviChargeAskRules.Seen()
        seen.on(t0)
        assertEquals(60_000L, seen.ms(t0 + 60_000))
        // the navigation behind another area for ten minutes: that does not count
        seen.off(t0 + 60_000)
        assertEquals(60_000L, seen.ms(t0 + 660_000))
        seen.on(t0 + 660_000)
        assertEquals(120_000L, seen.ms(t0 + 720_000))
        // a new question on the screen counts from now
        seen.restart(t0 + 720_000)
        assertEquals(10_000L, seen.ms(t0 + 730_000))
    }

    @Test fun theAnswersKeptOverARestart() {
        val m = NaviChargeAskRules.Memory()
        m.answer(Answer.KEEP, stopA, 22.0, t0)
        m.answer(Answer.QUIET, Problem(Kind.BETTER, "b"), 30.0, t0)
        val again = NaviChargeAskRules.Memory()
        again.load(m.save())
        assertEquals(t0 + NaviChargeAskRules.QUIET_MS, again.quietUntilMs)
        assertFalse(again.mayAsk(stopA, 22.0, t0 + NaviChargeAskRules.QUIET_MS))
        assertTrue(again.mayAsk(stopA, 19.0, t0 + NaviChargeAskRules.QUIET_MS))
    }

    /**
     * A motorway east to the destination at 60 km; the planned stop 300 m beside it at 20 km - the route leaves the
     * motorway at 19.8 km, goes to it and comes back on at 20.2 km. The car stays on the motorway.
     */
    private val stop = w.pos(20.0, 300.0)
    private val way = (0..198).map { w.pos(it / 10.0) } + listOf(w.pos(19.9, 150.0), stop, w.pos(20.1, 150.0)) + (202..600 step 2).map { w.pos(it / 10.0) }
    private fun drive(watch: NaviChargeAskRules.PassWatch, from: Double, to: Double, back: Boolean = false, off: Double = 0.0): Double? {
        var km = from
        while (km <= to) { if (watch.look("s", w.pos(km, off), stop, back)) return km; km += 0.15 }
        return null
    }

    @Test fun aStopDrivenPastCountsOnlyWellBehind() {
        val watch = NaviChargeAskRules.PassWatch()
        watch.route("s", way, 0.0, w.pos(0.0), stop)
        val passedAt = drive(watch, 0.0, 30.0)
        // back on the route 1 km beyond the stop's place on it (it lies 160 m further along than the motorway's 20 km)
        assertTrue("passed at $passedAt", passedAt != null && passedAt > 20.8 && passedAt < 21.2)
    }

    @Test fun nothingPassedWhileComingNearerOrStanding() {
        val watch = NaviChargeAskRules.PassWatch()
        watch.route("s", way, 0.0, w.pos(0.0), stop)
        assertNull(drive(watch, 0.0, 19.9, back = true))
        // standing at a red light, then a little on and back again: no way away from it
        repeat(20) { assertFalse(watch.look("s", w.pos(19.9), stop)) }
        assertFalse(watch.look("s", w.pos(20.0), stop))
    }

    @Test fun soonerWhenTheRouteLeadsBack() {
        val watch = NaviChargeAskRules.PassWatch()
        watch.route("s", way, 15_000.0, w.pos(15.0), stop)
        val passedAt = drive(watch, 15.0, 30.0, back = true)
        assertTrue("passed at $passedAt", passedAt != null && passedAt < 20.6)
    }

    /** Straight lines alone would say passed: the road loops round, the stop lies ahead along it while the car gets farther from it. */
    @Test fun aStopAheadOnAWindingRoadStays() {
        val loopStop = Position(longitude = 10.0 / 111.32, latitude = 10_000.0 / 111_320.0)
        fun p(x: Double, y: Double) = Position(longitude = x / 111.32, latitude = y * 1000 / 111_320.0)
        // east 30 km, north 10 km, back west to the stop at 10 km, on north to 20 km, east to the destination
        val line = (0..300).map { p(it / 10.0, 0.0) } + (1..100).map { p(30.0, it / 10.0) } + (299 downTo 100).map { p(it / 10.0, 10.0) } +
            (101..200).map { p(10.0, it / 10.0) } + (101..600).map { p(it / 10.0, 20.0) }
        val watch = NaviChargeAskRules.PassWatch()
        watch.route("s", line, 0.0, line.first(), loopStop)
        for (pt in line.subList(0, 300 + 100 + 199)) assertFalse("at $pt", watch.look("s", pt, loopStop))
    }

    @Test fun theWayDrivenByStays() {
        val watch = NaviChargeAskRules.PassWatch()
        watch.route("s", way, 0.0, w.pos(0.0), stop)
        assertNull(drive(watch, 0.0, 20.0))
        // between the exit and the way back on (off the route): the new route back to the stop is not its way
        val car = w.pos(20.0)
        val uTurn = (200..230).map { w.pos(it / 10.0) } + (230 downTo 200).map { w.pos(it / 10.0, 40.0) } + listOf(stop) + (202..600 step 2).map { w.pos(it / 10.0) }
        watch.route("s", uTurn, 0.0, car, stop)
        // beyond the stop, back on its way: a route round over other roads is not taken either
        assertNull(drive(watch, 20.15, 20.6))
        val round = (206..250).map { w.pos(it / 10.0) } + (250 downTo 200).map { w.pos(it / 10.0, 3_000.0) } + listOf(stop) + (202..600 step 2).map { w.pos(it / 10.0) }
        watch.route("s", round, 0.0, w.pos(20.6), stop)
        val passedAt = drive(watch, 20.6, 30.0)
        assertTrue("passed at $passedAt", passedAt != null && passedAt < 21.2)
    }

    @Test fun aNewRouteBeforeTheStopIsItsWay() {
        val watch = NaviChargeAskRules.PassWatch()
        watch.route("s", way, 0.0, w.pos(0.0), stop)
        assertNull(drive(watch, 0.0, 10.0))
        // from 10 km on a road 500 m south of the motorway, to the stop from there and on along it
        val south = listOf(w.pos(10.0)) + (101..199).map { w.pos(it / 10.0, -500.0) } + listOf(stop) + (201..600 step 2).map { w.pos(it / 10.0, -500.0) }
        watch.route("s", south, 0.0, w.pos(10.0), stop)
        val passedAt = drive(watch, 10.15, 30.0, off = -500.0)
        assertTrue("passed at $passedAt", passedAt != null && passedAt > 20.5 && passedAt < 21.5)
    }

    @Test fun theRouteBackThroughTheCar() {
        val car = w.pos(22.0)
        // on to the next junction at 25 km, back to the stop at 20 km, then east again through where the car is
        val back = (220..250).map { w.pos(it / 10.0, 30.0) } + (250 downTo 200).map { w.pos(it / 10.0, 60.0) } + listOf(stop) +
            (200..600 step 5).map { w.pos(it / 10.0) }
        assertTrue(NaviChargeAskRules.backThrough(back, car, stop))
        // a stop ahead: the route goes there and on, never through the car's place again
        val ahead = (0..600 step 5).map { w.pos(it / 10.0) }
        assertFalse(NaviChargeAskRules.backThrough(ahead, w.pos(10.0), stop))
        // a route that does not go to the stop at all
        assertFalse(NaviChargeAskRules.backThrough(ahead, car, w.pos(20.0, 3_000.0)))
    }

    @Test fun eachPassOfTheLine() {
        // out along a road and back the same way: two places along it by the same point
        val line = (0..10).map { w.pos(it.toDouble()) } + (9 downTo 0).map { w.pos(it.toDouble(), 20.0) }
        val cum = DoubleArray(line.size).also { m -> for (i in 1 until line.size) m[i] = m[i - 1] + app.idmate.mate.core.GeoMath.metres(line[i - 1], line[i]) }
        val passes = NaviChargeAskRules.onLine(line, cum, w.pos(4.5, 10.0), 60.0)
        assertEquals(2, passes.size)
        assertEquals(4_500.0, passes[0], 20.0)
        assertEquals(15_500.0, passes[1], 30.0)
        assertTrue(NaviChargeAskRules.onLine(line, cum, w.pos(4.5, 500.0), 60.0).isEmpty())
    }

    /** Navi L-077 (e): a new plan of the same trip (a stop dropped, a restart of Mate) starts with what the car took so far. */
    @Test fun whatTheCarTookGoesOnWithTheNewPlan() {
        val car = EnergyModel.Car(capacityWh = 77_000, socPercent = 80.0)
        val track = w.track(200)
        val first = ChargeRolling(track, car, ChargePlanner.Rules(), w.near(emptyList()), 80.0, emptyList())
        val model60 = first.modelUsed(0.0, 60_000.0)
        val soc = 80.0 - model60 * 1.26
        first.check(60_000.0, soc, force = true)
        assertEquals(1.26, first.scale(60_000.0, soc), 1e-6)
        val learned = first.learned()
        assertEquals(model60 * 1.26, learned.takenPercent, 1e-6)
        assertEquals(model60, learned.modelPercent, 1e-6)
        assertEquals(60.0, learned.km, 1e-6)
        // the plan from here on a new route: the same factor at once, not 1 again
        val fresh = ChargeRolling(w.track(140), car, ChargePlanner.Rules(), w.near(emptyList()), soc, emptyList())
        assertEquals(1.0, fresh.scale(0.0, soc), 1e-9)
        val next = ChargeRolling(w.track(140), car, ChargePlanner.Rules(), w.near(emptyList()), soc, emptyList(), earlier = learned)
        assertEquals(1.26, next.scale(0.0, soc), 1e-6)
        // and it goes on learning: 20 km more at the model's use
        val model20 = next.modelUsed(0.0, 20_000.0)
        val s2 = (model60 * 1.26 + model20) / (model60 + model20)
        assertEquals(s2, next.scale(20_000.0, soc - model20), 1e-6)
    }

    /** Navi L-077: a plan made anew on a route partly driven starts where the car is - not from the route's start with nothing taken. */
    @Test fun aPlanOnARoutePartlyDriven() {
        val car = EnergyModel.Car(capacityWh = 77_000, socPercent = 80.0)
        val track = w.track(200)
        val first = ChargeRolling(track, car, ChargePlanner.Rules(), w.near(emptyList()), 80.0, emptyList())
        val model60 = first.modelUsed(0.0, 60_000.0)
        val soc = 80.0 - model60 * 1.26
        first.check(60_000.0, soc, force = true)
        val again = ChargeRolling(track, car, ChargePlanner.Rules(), w.near(emptyList()), soc, emptyList(), earlier = first.learned(), startM = 60_000.0)
        assertEquals(1.26, again.scale(60_000.0, soc), 1e-6)
        val model20 = again.modelUsed(60_000.0, 80_000.0)
        again.check(80_000.0, soc - model20, force = true)
        assertEquals((model60 * 1.26 + model20) / (model60 + model20), again.scale(80_000.0, soc - model20), 1e-6)
        val l = again.learned()
        assertEquals(80.0, l.km, 1e-6)
        assertEquals(model60 + model20, l.modelPercent, 1e-6)
    }

    /** Navi L-077: a charging on the way - what the car took stays what it took, the charge is no use. */
    @Test fun whatTheCarTookOverACharge() {
        val car = EnergyModel.Car(capacityWh = 77_000, socPercent = 80.0)
        val roll = ChargeRolling(w.track(200), car, ChargePlanner.Rules(), w.near(emptyList()), 80.0, emptyList())
        val model60 = roll.modelUsed(0.0, 60_000.0)
        val soc = 80.0 - model60 * 1.2
        roll.check(60_000.0, soc, force = true)
        roll.check(60_300.0, soc + 50, force = true)
        val l = roll.learned()
        assertEquals(model60 * 1.2, l.takenPercent, 0.05)
        assertEquals(60.3, l.km, 1e-6)
        assertTrue(l.modelPercent >= model60)
    }

    /** Navi L-077: a move asked about and undone leaves the plan as it was; taken later it counts. */
    @Test fun aMoveUndoneLeavesThePlanAsItWas() {
        val car = EnergyModel.Car(capacityWh = 77_000, socPercent = 70.0)
        val track = w.track(400)
        val all = (1..19).map { w.charger(it * 20.0, 300) }
        val rules = ChargePlanner.Rules()
        val chain = ChargeChain.plan(track, car, 70.0, w.near(all), rules).links.map { it.cand.charger }
        val roll = ChargeRolling(track, car, rules, w.near(all), 70.0, chain)
        var soc = 70.0
        var moved = false
        for (i in 1..400) {
            soc -= (track.wh[i] - track.wh[i - 1]) * 1.3 / car.capacityWh * 100
            val before = roll.chain
            val d = roll.check(i * 1000.0, soc) ?: continue
            if (d.kind == ChargeRolling.Kind.MOVE) {
                assertTrue("the figures of the question", d.asIs != null)
                roll.undo(before)
                assertEquals(before, roll.chain)
                assertEquals(0, roll.moves)
                moved = true
                break
            }
        }
        assertTrue("a move came with 30 % more use", moved)
    }
}
