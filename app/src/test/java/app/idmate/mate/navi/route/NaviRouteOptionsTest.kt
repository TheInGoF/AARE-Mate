// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.idmate.mate.navi.search.Places
import app.idmate.mate.theme.Mate
import net.prototux.aare.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Navi L-082: the route options of a trip from IDmate show what it was planned with; a change holds for that trip only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class NaviRouteOptionsTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val s = Settings(ctx)
    private val note = "Route aus IDmate: Änderungen an Strecke und Laden gelten nur für diese Fahrt."
    private var changes = 0

    @Before fun set() {
        Mate.init(ctx)
        RouteOptions(avoidMotorways = true).keep(s)
        s.chargeMinAtDestination = 30; s.chargeMaxLevel = 80; s.chargeNetworks = setOf("enbw"); s.chargeNetworksOnly = false
    }

    @Test fun aChangeOfATripFromIdmateLeavesTheSettings() {
        var trip by mutableStateOf<TripRules?>(TripRules(Places.Place("x", "", "Ziel", "", 54.0, 13.0), atDestination = 25.0, chargeUpTo = 80.0,
            preferred = setOf("ionity"), avoid = RouteOptions(avoidTolls = true)))
        rule.setContent { Column { NaviRouteOptions({}, {}, trip, { ch -> trip = trip?.let(ch) }, { changes++ }) } }
        rule.onNodeWithText(note).assertIsDisplayed()
        rule.onNodeWithText("Fähren meiden").performClick()
        rule.onNodeWithText("Maut meiden").performClick()
        rule.onNodeWithText("Nur IONITY").performScrollTo().performClick()
        rule.onNodeWithText("25 %").performScrollTo().assertIsDisplayed()   // IDmate's level, between the usual ones
        rule.onNodeWithText("15 %").performScrollTo().performClick()
        rule.onNodeWithText("90 %").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(RouteOptions(avoidFerries = true), trip!!.avoid)
        assertTrue(trip!!.only); assertEquals(setOf("ionity"), trip!!.preferred)
        assertEquals(15.0, trip!!.atDestination!!, 0.0); assertEquals(90.0, trip!!.chargeUpTo!!, 0.0)
        assertEquals("a change of the road plans anew", 2, changes)
        assertEquals(RouteOptions(avoidMotorways = true), RouteOptions.of(s, null))
        assertEquals(listOf(30, 80, setOf("enbw"), false), listOf(s.chargeMinAtDestination, s.chargeMaxLevel, s.chargeNetworks, s.chargeNetworksOnly))
    }

    @Test fun aTripOfMatesOwnChangesTheSettings() {
        rule.setContent { Column { NaviRouteOptions({}, {}) } }
        assertTrue(rule.onAllNodesWithText(note).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText("Maut meiden").performClick()
        rule.onNodeWithText("15 %").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(RouteOptions(avoidMotorways = true, avoidTolls = true), RouteOptions.of(s, null))
        assertEquals(15, s.chargeMinAtDestination)
    }
}
