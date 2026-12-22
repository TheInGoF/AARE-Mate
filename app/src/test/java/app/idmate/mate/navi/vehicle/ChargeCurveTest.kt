// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.vehicle

import app.idmate.mate.navi.charge.ChargeChain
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
        // Reference integration with 0.001 % intervals gives 25.9625 min.
        assertEquals(25.9625, ChargePlanner.chargeMinutes(10.0, 80.0, 150, small), 0.001)
    }

    @Test fun plannedReplayedAndDisplayedTimesAgree() {
        for (car in listOf(big, small, big.copy(dcCurve = listOf(50.0 to 128_000.0)))) {
            for (kw in listOf(50, 150, 300)) {
                val table = ChargeChain.chargeTable(kw, car, 1.0, 100)
                val replay = ChargePlanner.chargeMinutes(10.0, 80.0, kw, car)
                assertEquals(table[80] - table[10], replay, 1e-8)
                assertEquals(replay, VehicleModels.chargeMinutes(car, 25.0, kw = kw), 1e-8)
            }
        }
        // Only the half percent still missing can be charged, even when a caller asks for more.
        assertEquals(0.005 * 86.0 / 11.0 * 60, ChargePlanner.chargeMinutes(99.5, 101.0, 11, big), 1e-9)
        assertEquals(0.0, ChargePlanner.chargeMinutes(80.0, 50.0, 300, big), 0.0)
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

    /** Navi L-072 (04.12.2026: "Natürlich soll er die Ladeleistung anhand der Ladungen lernen"). */
    @Test fun learnedLevelsTakeThePlaceOfTheBuiltInOnes() {
        val car = big.copy(dcCurve = listOf(50.0 to 140_000.0, 55.0 to 133_000.0, 60.0 to 20_000.0, 52.0 to 100_000.0))
        assertEquals(140_000.0, EnergyModel.dcCurveW(0.5 * 86_000, car), 1e-6)            // learned
        assertEquals(136_500.0, EnergyModel.dcCurveW(0.525 * 86_000, car), 1e-6)          // between two learned levels
        assertEquals(130_000.0, EnergyModel.dcCurveW(0.6 * 86_000, car), 1e-6)            // far off the built-in figure: not taken
        assertEquals(92_000.0, EnergyModel.dcCurveW(0.8 * 86_000, car), 1e-6)             // not learned: built in
        assertEquals(149_000.0, EnergyModel.dcCurveW(0.5 * 86_000, big), 1e-6)            // nothing learned: as before
        assertTrue(ChargePlanner.chargeMinutes(10.0, 80.0, 400, car) > ChargePlanner.chargeMinutes(10.0, 80.0, 400, big))
    }

    @Test fun theMeasuredShareByTemperatureCountsAndColderIsNoBetter() {
        assertEquals(0.68, NaviPreheat.powerShare(12.0), 1e-9)                              // built in
        // measured: at 13 °C the battery took half of its curve (the driver's doubt of 04.12.: 100 of 200 kW)
        val t = NaviPreheat.shareTable(listOf(13.0 to 0.5, 17.0 to 0.83, 30.0 to 0.4))
        assertEquals(0.5, NaviPreheat.powerShare(13.0, t), 1e-9)
        assertTrue(NaviPreheat.powerShare(10.0, t) <= 0.5)                                 // colder: no more than measured there
        assertEquals(0.83, NaviPreheat.powerShare(17.0, t), 1e-9)
        assertEquals(1.0, NaviPreheat.powerShare(30.0, t), 1e-9)                           // warm: all of it, whatever a reading says
        assertEquals(0.3, NaviPreheat.powerShare(0.0, t), 1e-9)                            // the assumed cold side stays below it
        // and the warming is worth more with it: the hint held back by "saves 2.7 min" comes
        val cold = big.copy(tempShare = listOf(13.0 to 0.5, 17.0 to 0.83))
        val stop = NaviPreheat.Stop(cold, 20.0, 60.0, 10.0)
        println("measured share: " + NaviPreheat.why(12.0, 5.0, 250, 34.0, NaviPreheat.Rates(), stop))
        val before = NaviPreheat.best(NaviPreheat.weigh(big, 250, 20.0, 60.0, 12.0, 0.25, 10.0))
        val after = NaviPreheat.best(NaviPreheat.weigh(cold, 250, 20.0, 60.0, 12.0, 0.25, 10.0))
        assertTrue(after != null && after.saves > (before?.saves ?: 0.0) + 1.0)
    }
}
