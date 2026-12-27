// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.ChargeTestWorld
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.route.NaviSession.Kind
import app.idmate.mate.navi.route.Preview
import app.idmate.mate.navi.route.PreviewDrive
import app.idmate.mate.navi.vehicle.ChargeEnergy
import app.idmate.mate.navi.vehicle.EnergyModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NaviPreviewPlanningTest {
    @Test fun editingOneRoadDoesNotLeaveOtherChargingPlansPending() {
        val plans = PreviewPlans()
        val initial = plans.begin()
        val edit = plans.edit(Kind.FAST)
        assertFalse(plans.current(Kind.FAST, initial))
        assertTrue(plans.current(Kind.SHORT, initial))
        assertTrue(plans.current(Kind.FAST, edit))
        val next = plans.edit(Kind.FAST)
        assertFalse(plans.current(Kind.FAST, edit))
        plans.begin()
        assertFalse(plans.current(Kind.FAST, next))
        assertFalse(plans.current(Kind.SHORT, initial))
    }

    @Test fun aNewRouteDoesNotInheritThePreviousRoutesJam() {
        val traffic = PreviewTraffic<Any>()
        val first = Any(); val changed = Any()
        traffic.request(Kind.FAST, first)
        traffic.received(Kind.FAST, first, 18)
        traffic.request(Kind.SHORT, first)
        traffic.received(Kind.SHORT, first, 7)
        traffic.request(Kind.FAST, changed)
        assertNull(traffic.minutes[Kind.FAST])
        assertFalse(traffic.request(Kind.SHORT, first))
        assertEquals(7, traffic.minutes[Kind.SHORT])
        traffic.received(Kind.FAST, changed, 0)
        traffic.received(Kind.FAST, first, 18)
        assertEquals(0, traffic.minutes[Kind.FAST])
        traffic.clear()
        traffic.received(Kind.FAST, changed, 12)
        assertTrue(traffic.minutes.isEmpty())
    }

    @Test fun keepThePickedRoadEvenIfAnotherOneDisappears() {
        assertEquals(1, selectedRoad(listOf(Kind.FAST, Kind.ALT), Kind.ALT))
        assertEquals(0, selectedRoad(listOf(Kind.FAST, Kind.ECO), Kind.ALT))
        assertEquals(1, selectedRoad(listOf(Kind.FAST, Kind.ECO, Kind.ALT), Kind.ECO))
        // nothing picked by the driver: the first, the best (Navi L-081)
        assertEquals(0, selectedRoad(listOf(Kind.BEST, Kind.FAST, Kind.SHORT), null))
    }

    @Test fun successivePicksReplaceTheTimeAndNeverReuseTheOldBattery() {
        val estimates = mapOf(TravelSpeed.Style.EFFICIENT to (210.0 to 1),
            TravelSpeed.Style.OPTIMAL to (185.0 to 2), TravelSpeed.Style.FAST to (200.0 to 3))
        var p = Preview("Test", 300.0, 185.0, 50.0, 21.0, false, styles = estimates)
        for (style in TravelSpeed.Style.entries + TravelSpeed.Style.EFFICIENT) {
            p = p.estimating(style, p.styles)
            assertEquals(estimates.getValue(style).first, p.minutes, 0.0)
            assertTrue(p.pending)
            assertNull(p.arrivalPercent)
            assertNull(p.kwh)
            assertTrue(p.stops.isEmpty())
        }
    }

    // One hour on an open motorway at 120, followed by 10 km in town. A waypoint on each section.
    private fun drive(kmh: Int, limit: Int = NaviLimits.UNLIMITED): PreviewDrive {
        val points = listOf(0.0, 120.0, 130.0).map { ChargeTestWorld.pos(it) }
        return PreviewDrive.measure(points.size, ChargeSpeed.legs(listOf(kmh), listOf(130_000.0)) { limit }) { pace ->
            val speeds = doubleArrayOf(0.0, pace(120_000.0, points[1], 120.0), pace(130_000.0, points[2], 40.0))
            ChargeEnergy.track(points, speeds, EnergyModel.Car(capacityWh = 77_000, socPercent = 90.0))
        }
    }

    @Test fun thePlanChangesEnergyAndTimesWithoutRemovingTownDelay() {
        val efficient = drive(120)
        val quick = drive(150)
        assertTrue(quick.wh!! > efficient.wh!!)
        assertEquals(4_608.0, efficient.seconds(4_608.0), 0.001)
        assertEquals(3_888.0, quick.seconds(4_608.0), 0.001)
        assertEquals(1_440.0, quick.secondsAt(60_000.0, 1_800.0), 0.001)
        assertEquals(3_384.0, quick.secondsAt(125_000.0, 4_104.0), 0.001)
        assertEquals(3_888.0, quick.secondsAt(131_000.0, 4_608.0), 0.001)
    }

    @Test fun aSpeedLimitCanMakeTwoStylesEqual() {
        val efficient = drive(120, 110)
        val quick = drive(150, 110)
        assertEquals(efficient.seconds(4_608.0), quick.seconds(4_608.0), 0.001)
        assertEquals(efficient.wh!!, quick.wh!!, 0.001)
    }
}
