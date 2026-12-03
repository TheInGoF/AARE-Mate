// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.vehicle

import app.idmate.mate.navi.charge.ChargePlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * System E-062 (03.12.2026: "die berechnete samt Temperatur-Empfindlichkeit"): the charging curve as measured on the
 * car's own fast charges - the same table as IDmate's route planner (its test_routeplan_energy holds the same figures).
 */
class ChargeCurveTest {
    private val big = EnergyModel.Car(capacityWh = 86_000, socPercent = 50.0)
    private val small = EnergyModel.Car(capacityWh = 77_000, socPercent = 60.0)

    @Test fun theCurveAsMeasured() {
        assertEquals(149_000.0, EnergyModel.dcCurveW(0.5 * 86_000, big), 1e-6)
        assertEquals(198_500.0, EnergyModel.dcCurveW(0.275 * 86_000, big), 1e-6)       // flat near 197 kW up to 35 %
        assertEquals(188_000.0, EnergyModel.dcCurveW(0.0, big), 1e-6)
        assertEquals(92_000.0, EnergyModel.dcCurveW(0.8 * 86_000, big), 1e-6)
        // the smaller battery: 0.875 of it (not measured)
        assertEquals(0.875 * 149_000.0, EnergyModel.dcCurveW(0.5 * 77_000, small), 1e-6)
        // it never rises with the level beyond the flat part
        val kw = (35..100).map { EnergyModel.dcCurveW(it / 100.0 * 86_000, big) }
        assertTrue(kw.zipWithNext().all { (a, b) -> b <= a })
    }

    @Test fun tenToEightyAsTheCarsOwnChargesTook() {
        // at a charger that does not hold it back: 24 min - the car's own charges took 23.8 and 24.4 min
        assertEquals(24.3, ChargePlanner.chargeMinutes(10.0, 80.0, 400, big), 0.3)
        // warm battery, counted by the warming model: the same
        assertEquals(24.3, NaviPreheat.chargeMinutes(big, 400, 10.0, 80.0, 30.0), 0.3)
        // 150 kW, the small battery: the charger holds it back up to about 42 %
        assertEquals(25.83, ChargePlanner.chargeMinutes(10.0, 80.0, 150, small), 0.01)
    }

    /** Navi L-067 (03.12.2026: "effizienter ist, 30 min vor der Ladung zu heizen, weil 18° zeitlich ausreichen"). */
    @Test fun theHintNamesWhatItSavesAndTakesTheCoolestTargetThatSavesAsMuch() {
        val stop = NaviPreheat.Stop(big, arrivePct = 15.0, leavePct = 80.0, leastPct = 5.0)
        val rates = NaviPreheat.Rates.decode("5:0.40,0.40,0.40")
        // 5 °C in the battery, a 300 kW charger half an hour on: 18 °C, not VW's 25 - it saves as much and costs less
        val a = NaviPreheat.advice(5.0, 6.0, 300, 35.0, rates, stop)!!
        assertEquals(18.0, a.targetC, 1e-9)
        assertEquals(32.5, a.minutes, 0.1); assertEquals(2.7, a.kwh, 0.05)
        assertEquals(12.8, a.saves!!, 0.6)
        val all = NaviPreheat.weigh(big, 300, 15.0, 80.0, 5.0, 0.4, 5.0)
        val to25 = all.first { it.targetC == 25.0 }
        assertTrue(to25.saves - a.saves!! < 1.0 && to25.kwh > a.kwh + 1.0)        // 25 °C saves no more and takes 1.5 kWh more
        // at 14 °C it is not worth a hint: the charge loses two minutes at most
        assertTrue(NaviPreheat.advice(14.0, 6.0, 300, 20.0, rates, stop) == null)
    }

    @Test fun aColdBatteryStillCostsMinutesAndWarmingPays() {
        val cold = NaviPreheat.chargeMinutes(big, 300, 10.0, 80.0, 5.0)
        val warm = NaviPreheat.chargeMinutes(big, 300, 10.0, 80.0, 20.0)
        assertTrue(cold > warm + 3.0)
        // the targets weighed for a cold battery: something worth the hint comes out
        val w = NaviPreheat.weigh(big, 300, 20.0, 80.0, 5.0, 0.4, 5.0)
        assertTrue(w.isNotEmpty() && NaviPreheat.best(w) != null)
    }
}
