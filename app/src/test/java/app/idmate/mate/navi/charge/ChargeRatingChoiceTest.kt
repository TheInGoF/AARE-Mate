// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import app.idmate.mate.navi.vehicle.EnergyModel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Navi I-079 (29.11.2026: "was passiert, wenn im Umkreis Tesla und IONITY liegen, beides meine bevorzugten? Dann müsste er
 * Tesla auswählen, weil ich den besser bewertet habe"): of two chosen networks side by side, the better rated - five
 * stars before four, whatever the stronger power on paper; time saved still wins over a star.
 */
class ChargeRatingChoiceTest {
    private val w = ChargeTestWorld
    private val car = EnergyModel.Car(capacityWh = 77_000, socPercent = 60.0)

    private fun pick(teslaStars: Int, ionityStars: Int, teslaOffM: Double = 300.0): String {
        // two sites a hundred metres apart (one site listed twice by two operators is taken as one, the stronger)
        val tesla = w.charger(200.0, 250, "Tesla Germany GmbH", offM = teslaOffM)
        val ionity = w.charger(200.1, 350, "IONITY GmbH", offM = 300.0)
        val rules = ChargePlanner.Rules(preferred = setOf(ChargeNetworks.of("Tesla Germany GmbH")!!, ChargeNetworks.of("IONITY GmbH")!!),
            rating = { c -> if (c === tesla) teslaStars else if (c === ionity) ionityStars else 0 })
        val r = ChargeChain.plan(w.track(450), car, car.socPercent, w.near(listOf(tesla, ionity)), rules)
        return r.links.single().cand.charger.operator
    }

    @Test fun fiveStarsBeforeFour() = assertEquals("Tesla Germany GmbH", pick(5, 4))

    @Test fun fourStarsBeforeThree() = assertEquals("IONITY GmbH", pick(3, 4))

    // 1.8 km off against 300 m: the way to the five-star costs more than its star is worth
    @Test fun timeSavedStillWins() = assertEquals("IONITY GmbH", pick(5, 4, teslaOffM = 1_800.0))
}
