// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Navi L-066 (02.12.2026: "Luftdichte ... die Temperaturen und die Dichte der Luft bei Temperatur X"): the drag goes
 * with the air's density, and cold air is denser - counted for the temperature along the route and for the head wind.
 */
class AirDensityTest {
    private val curve = listOf(30.0 to 14.0, 60.0 to 15.0, 100.0 to 18.0, 130.0 to 23.0, 160.0 to 30.0)
    private val served = EnergyModel.Car(capacityWh = 86_000, socPercent = 60.0, outsideCelsius = 15f, curve = curve)
    private val plain = EnergyModel.Car(capacityWh = 86_000, socPercent = 60.0, outsideCelsius = 0f)

    @Test fun coldAirIsDenser() {
        assertEquals(1.0, EnergyModel.airShare(15.0), 1e-9)
        assertEquals(288.15 / 273.15, EnergyModel.airShare(0.0), 1e-9)          // +5.5 %
        assertEquals(288.15 / 303.15, EnergyModel.airShare(30.0), 1e-9)         // -4.9 %
        assertTrue(EnergyModel.airShare(-20.0) > EnergyModel.airShare(0.0))
    }

    @Test fun theCurveHoldsTheAirOfNowOnlyTheDifferenceCounts() {
        // IDmate's curve was served for 15 °C: at 15 °C nothing is added
        assertEquals(0.0, EnergyModel.airDeltaW(130.0, 15.0, served), 1e-9)
        // ten degrees colder along the way: 3.6 % more drag - at 130 km/h about half a kWh per 100 km
        val colder = EnergyModel.airDeltaW(130.0, 5.0, served)
        assertEquals(EnergyModel.dragW(130.0, served) * (288.15 / 278.15 - 1), colder, 1e-6)
        assertEquals(0.5, colder / 130.0 / 10.0, 0.1)
        assertTrue(EnergyModel.airDeltaW(130.0, 25.0, served) < 0)                // warmer: less
        // in town it hardly matters: the drag is small there
        assertTrue(EnergyModel.airDeltaW(40.0, 5.0, served) / 40.0 / 10.0 < 0.06)
    }

    @Test fun thePhysicsCountsTheAirOfToday() {
        // without IDmate's curve the drag figures are for standard air: at 0 °C today 5.5 % more
        assertEquals(EnergyModel.dragW(130.0, plain) * (288.15 / 273.15 - 1), EnergyModel.airDeltaW(130.0, 0.0, plain), 1e-6)
        assertEquals(0.0, EnergyModel.airDeltaW(130.0, 15.0, plain), 1e-9)
    }

    @Test fun aPieceInColderAirCostsMoreAndTheWindBlowsHarder() {
        val parts = ChargeEnergy.Parts()
        val same = ChargeEnergy.pieceWh(130.0, 10_000.0, 0.0, 0.0, 15.0, 0.0, served)
        val cold = ChargeEnergy.pieceWh(130.0, 10_000.0, 0.0, 0.0, 5.0, 0.0, served, parts)
        // the heating's change and the air's: both in the part "temperature"
        val heating = EnergyModel.climateDeltaW(5.0, served) * (10_000.0 / (130 / 3.6)) / 3600.0
        val air = EnergyModel.airDeltaW(130.0, 5.0, served) * (10_000.0 / (130 / 3.6)) / 3600.0
        assertEquals(heating + air, cold - same, 1e-6); assertEquals(heating + air, parts.climate, 1e-6)
        assertTrue(air > 40.0 && air < 70.0)                                     // Wh on 10 km
        // a head wind of 5 m/s takes more in the denser air
        val windWarm = EnergyModel.windW(130.0, 5.0, served, 25.0); val windCold = EnergyModel.windW(130.0, 5.0, served, -5.0)
        assertEquals(EnergyModel.airShare(-5.0) / EnergyModel.airShare(25.0), windCold / windWarm, 1e-9)
        // no forecast for the piece: the air of now - nothing added to the curve
        assertEquals(same - EnergyModel.climateDeltaW(15.0, served), ChargeEnergy.pieceWh(130.0, 10_000.0, 0.0, 0.0, null, 0.0, served), 1e-6)
    }

    @Test fun thePagesColderCurveHoldsTheAirToo() {
        val now = VehicleModels.kwh100(served, 130.0)
        val cold = VehicleModels.kwh100(served, 130.0, -10.0)
        val heatingOnly = (EnergyModel.climateDeltaW(-10.0, served)) / 130.0 / 10.0
        assertEquals(heatingOnly + EnergyModel.airDeltaW(130.0, -10.0, served) / 130.0 / 10.0, cold - now, 1e-9)
        assertTrue(cold - now > heatingOnly + 1.0)                                // more than a kWh/100 km from the air alone at -10 °C
    }
}
