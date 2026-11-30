// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.map.waypointsOver
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.vehicle.EnergyModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * Navi L-064 (29.11.2026: "hier würde ich gerne bis 80 % laden oder weiter … für meine Montagewoche vorratsladen") and
 * Navi I-088 (own stops at chargers shown and counted as charging stops).
 */
class ChargeLevelSetTest {
    private val car = EnergyModel.Car(capacityWh = 77_000, socPercent = 60.0)
    private val w = ChargeTestWorld

    @Test fun theChainLeavesWithTheLevelSet() {
        val track = w.track(400)
        val c = w.charger(200.0)
        val plain = ChargeChain.plan(track, car, 60.0, w.near(listOf(c)), ChargePlanner.Rules(chargeUpTo = 80.0), mandatory = listOf(c))
        val set = ChargeChain.plan(track, car, 60.0, w.near(listOf(c)), ChargePlanner.Rules(chargeUpTo = 80.0, targetAt = { if (it === c) 95.0 else null }),
            mandatory = listOf(c))
        val leavePlain = plain.links.single().leave
        val leaveSet = set.links.single().leave
        assertTrue("planned below the level set ($leavePlain)", leavePlain < 90.0)
        assertTrue("left with at least the level set, beyond the highest level ($leaveSet)", leaveSet >= 95.0 - 1e-6)
        assertEquals("not marked as over the driver's highest level - he set it", false, set.links.single().overLimit)
        assertTrue("more at the destination", set.arrivePercent > plain.arrivePercent)
    }

    @Test fun replayKeepsTheLevelSet() {
        val track = w.track(300)
        val c = w.charger(150.0)
        val p = ChargePlanner.replay(track, car, 60.0, listOf(c), ChargePlanner.Rules(chargeUpTo = 80.0, targetAt = { 100.0 }))
        assertEquals(100.0, p.stops.single().leavePercent, 1e-6)
        assertEquals(false, p.stops.single().overLimit)
    }

    @Test fun theChargeTargetAtTheStopTakesTheLevelSet() {
        val tg = NaviKeep.targetFrom(50.0, 20.0, 10.0, 80.0, false, "Ziel", 120, atLeast = 85.0) { _ -> 30.0 }
        assertEquals(85.0, tg.percent, 1e-9)
        assertEquals("the level at the end from the level set", 65.0, tg.arrivePercent, 1e-9)
        assertEquals(false, tg.beyondMax)
    }

    /** Navi I-088: a waypoint asked as a charger (the driver's own stop at it, a little off) is the planned stop there. */
    @Test fun anOwnStopAtAChargerIsItsChargingStop() {
        val charger = Charger(Position(longitude = 13.0, latitude = 52.0), 300, 6, "IONITY")
        val ownAt = Position(longitude = 13.0012, latitude = 52.0)          // about 80 m off the charger's own point
        val stop = ChargePlanner.Stop(charger, 50_000.0, 18.0, 70.0, 22.0)
        val marks = listOf(NaviStops.Mark(ownAt, 50_000.0, 1800.0))
        val rows = NaviTripPlan.rows(marks, listOf(stop), listOf(ownAt to "IONITY Raststätte"), 0.0, 0.0, 120_000.0, 4000.0, 0L, "Ziel", 30.0,
            vias = listOf(NaviSession.Via(ownAt, true)))
        assertEquals(NaviTripPlan.Kind.CHARGE, rows[0].kind)
        assertEquals(70.0, rows[0].leavePercent!!, 1e-9)
        // without the waypoints' meaning (an older route): the own stop at the charger is still its charging stop
        val old = NaviTripPlan.rows(marks, listOf(stop), listOf(ownAt to "IONITY Raststätte"), 0.0, 0.0, 120_000.0, 4000.0, 0L, "Ziel", 30.0)
        assertEquals(NaviTripPlan.Kind.CHARGE, old[0].kind)
    }

    /** Navi I-089 ("zweimal Tesla drin"): an own stop at a charger and the charger itself are one waypoint and one row. */
    @Test fun anOwnStopAtAChargerIsThereOnce() {
        val charger = Charger(Position(longitude = 13.0, latitude = 52.0), 250, 12, "Tesla")
        val ownAt = Position(longitude = 13.0010, latitude = 52.0)
        val other = Position(longitude = 13.5, latitude = 52.0)
        assertEquals("the own stop, not the charger beside it again", listOf(ownAt, other),
            waypointsOver(listOf(ownAt), listOf(charger.at, other)))
        val stop = ChargePlanner.Stop(charger, 50_000.0, 20.0, 70.0, 20.0)
        val marks = listOf(NaviStops.Mark(ownAt, 50_000.0, 1800.0), NaviStops.Mark(charger.at, 50_050.0, 1805.0))
        val rows = NaviTripPlan.rows(marks, listOf(stop), listOf(ownAt to "Tesla"), 0.0, 0.0, 120_000.0, 4000.0, 0L, "Ziel", 30.0,
            vias = listOf(NaviSession.Via(ownAt, true), NaviSession.Via(charger.at, true)))
        assertEquals("one charging row and the destination", listOf(NaviTripPlan.Kind.CHARGE, NaviTripPlan.Kind.DESTINATION), rows.map { it.kind })
    }
}
