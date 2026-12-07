// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.model.Distance
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.VisualInstructionContent

/** System I-186 (random review 07.12.2026): the roundabout's exit from the roundabout's own step, the distances near 1 and 10 km. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NaviManeuverTest {
    private fun step(exit: Int?, instruction: String = "") = RouteStep(emptyList(), 300.0, 30.0, "Ring", emptyList(), instruction, emptyList(),
        emptyList(), null, emptyList(), null, exit?.toUByte())

    private fun roundabout(text: String = "Kreisverkehr") = VisualInstructionContent(text, ManeuverType.ROUNDABOUT, null, null, null, emptyList())

    /** The banner at the end of the step before the roundabout: the number is the roundabout step's, not the one before. */
    @Test fun theExitOfTheRoundaboutItself() {
        val before = step(exit = 1)          // began at an earlier roundabout, left by its first exit
        val round = step(exit = 3)           // the roundabout ahead
        val m = NaviManeuver.step(roundabout(), before, after = listOf(round, step(null))).maneuver!!
        assertEquals(3, m.roundaboutExitNumber)
    }

    /** Ferrostar without a number: the roundabout step's words, then the spoken ones. */
    @Test fun theExitFromTheRoundaboutsWords() {
        val m = NaviManeuver.step(roundabout(), step(exit = null, instruction = "die 1. Ausfahrt nehmen"),
            after = listOf(step(null, "Im Kreisverkehr die 2. Ausfahrt nehmen"), step(null))).maneuver!!
        assertEquals(2, m.roundaboutExitNumber)
    }

    @Test fun noThousandMetres() {
        fun shown(m: Double): Pair<Double, Int> = NaviManeuver.distance(m).let { it.displayDistance to it.displayUnit }
        assertEquals(950.0 to Distance.UNIT_METERS, shown(974.0))
        assertEquals(1.0 to Distance.UNIT_KILOMETERS_P1, shown(975.0))
        assertEquals(1.0 to Distance.UNIT_KILOMETERS_P1, shown(999.0))
        assertEquals(9.9 to Distance.UNIT_KILOMETERS_P1, shown(9_949.0))
        assertEquals(10.0 to Distance.UNIT_KILOMETERS, shown(9_950.0))
        assertEquals(290.0 to Distance.UNIT_METERS, shown(294.0))
    }
}
