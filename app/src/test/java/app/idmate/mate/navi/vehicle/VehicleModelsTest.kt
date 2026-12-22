// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** System L-119: the vehicle page shows what the planning reckons with - the same figures, in the right direction. */
class VehicleModelsTest {
    private val car = EnergyModel.Car(capacityWh = 86_000, socPercent = 50.0, consumptionKwh100 = 18.5, outsideCelsius = 10f)

    @Test fun fasterAndColderTakeMore() {
        val s = VehicleModels.SPEEDS.map { VehicleModels.kwh100(car, it) }
        assertTrue("rising with speed", s.zipWithNext().all { (a, b) -> b > a })
        assertTrue("colder takes more", VehicleModels.kwh100(car, 120.0, 0.0) > VehicleModels.kwh100(car, 120.0, 10.0))
        assertEquals(86.0 / 20.0 * 100, VehicleModels.rangeKm(car, 20.0), 1e-9)
        assertTrue("head wind takes more", VehicleModels.windPercent(car, 120.0) > 5)
    }

    @Test fun graphIncludesLearnedPeaksBetweenEvenLevels() {
        val learned = car.copy(dcCurve = listOf(25.0 to 225_000.0))
        val peak = VehicleModels.chargeLine(learned, 25.0).maxBy { it.second }
        assertEquals(25.0, peak.first, 0.0)
        assertEquals(225.0, peak.second, 1e-6)
        assertEquals(30.0, VehicleModels.chargeLine(car, 25.0).maxBy { it.second }.first, 0.0)
    }

    @Test fun flatRoadExampleIncludesThePlannersIdleLoad() {
        val sparse = car.copy(outsideCelsius = -20f, curve = listOf(30.0 to 8.0, 60.0 to 9.0))
        val shown = VehicleModels.kwh100(sparse, 50.0)
        assertEquals(2 * EnergyModel.idleW(-20.0, sparse) / 1000.0, shown, 1e-8)
        assertTrue(VehicleModels.rangeKm(sparse, shown) > 0)
    }

    @Test fun aWarmBatteryChargesFaster() {
        assertTrue(VehicleModels.chargeKw(car, 300, 20.0, 25.0) > VehicleModels.chargeKw(car, 300, 20.0, 5.0))
        assertTrue("at most what the charger gives", VehicleModels.chargeKw(car, 50, 20.0, 25.0) <= 50.0)
        assertTrue(VehicleModels.chargeMinutes(car, 5.0) > VehicleModels.chargeMinutes(car, 25.0))
    }

    /** Navi L-063 ("20 Grad reicht dem Fahrzeug ja scheinbar auch … 45 Minuten reicht"): Mate's pick is cooler and shorter than VW's. */
    @Test fun lessThanVwIsEnough() {
        val h = VehicleModels.heat(car, 8.0, 0.3)
        val pick = assertNotNull(h.pick).let { h.pick!! }
        val vw = h.vw!!
        assertTrue("not above VW's 25 °C", pick.targetC <= vw.targetC)
        assertTrue("never longer than VW's", pick.minutes <= vw.minutes)
        assertTrue("within a minute of the best at the charger", pick.saves >= h.weighed.maxOf { it.saves } - 1.0)
    }

    @Test fun warmEnoughNoPick() {
        assertEquals(null, VehicleModels.heat(car, NaviPreheat.FULL_POWER_C + 4, 0.3).pick)
    }
}
