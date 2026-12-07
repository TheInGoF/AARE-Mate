// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.trips

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.idmate.mate.link.ServerLogbook
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** I-189: the charge level line of a trip - each level with its sign, none at all when neither is known. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "de")
class TripValuesTest {
    @get:Rule val rule = createComposeRule()
    private val trip = ServerLogbook.parseMonth(JSONObject(javaClass.classLoader!!.getResource("idmate/logbook_energy.json")!!.readText()))
        .items.first { it.energy != null }

    @Test fun unknownLevelsLeaveTheLineOut() {
        rule.setContent { TripValues(trip.copy(socStart = null, socEnd = null)) }
        rule.onNodeWithText("Energie").assertIsDisplayed()
        rule.onNodeWithText("Ladestand").assertDoesNotExist()
    }

    @Test fun eachLevelWithItsSign() {
        rule.setContent { TripValues(trip.copy(socStart = 80.0, socEnd = null)) }
        rule.onNodeWithText("80 % → –").assertIsDisplayed()
    }
}
