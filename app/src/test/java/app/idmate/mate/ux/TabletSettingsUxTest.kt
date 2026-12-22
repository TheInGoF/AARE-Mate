// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.navi.vehicle.ChargeBuffer
import app.idmate.mate.navi.vehicle.EnergyModel
import app.idmate.mate.navi.vehicle.NaviPreheat
import app.idmate.mate.navi.vehicle.VehicleModelsPage
import app.idmate.mate.theme.MateAccent
import net.prototux.aare.Settings
import net.prototux.aare.ui.CarScreenSettings
import net.prototux.aare.ui.Group
import net.prototux.aare.ui.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * System L-147 V7: the tablet's settings where they are looked for - the log a page of its own under System, the kind of
 * car with the car, and the contrast colour and the tablet following day and night on Aussehen as well (I-183).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class TabletSettingsUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context
    private lateinit var settings: Settings

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        settings = Settings(context)
        settings.tabletFollowsNight = false
        settings.mateAccent = "red"
    }

    @Test
    @Config(sdk = [37], qualifiers = "de-w360dp-h800dp-mdpi")
    fun vehicleExamplesRespondToAccessibleActionsAndSurviveRecreation() {
        val restore = StateRestorationTester(rule)
        restore.setContent {
            MaterialTheme {
                Box(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    val car = EnergyModel.Car(86_000, 50.0, curve = listOf(50.0 to 14.0, 130.0 to 21.0))
                    VehicleModelsPage(car, "pros", 0, NaviPreheat.Rates().learn(15.0, 0.3), 8.0, ChargeBuffer(emptyList()))
                }
            }
        }
        rule.onNodeWithText("Verbrauchskurve von IDmate").assertExists()
        rule.onNodeWithText("aus 1 Messwert auf", substring = true).assertExists()
        rule.onNodeWithContentDescription("Geschwindigkeit").performSemanticsAction(SemanticsActions.SetProgress) { it(130f) }
        rule.onNodeWithText("je 100 km bei 130 km/h").assertExists()
        rule.onNodeWithContentDescription("Akku bei Ladebeginn").performSemanticsAction(SemanticsActions.SetProgress) { it(25f) }
        rule.onNodeWithText("199 kW").assertExists()
        rule.onNodeWithText("Spitze bei 30 % Ladestand").assertExists()
        rule.onNodeWithContentDescription("Akku vor dem Vorheizen").assertExists()
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("je 100 km bei 130 km/h").assertExists()
        rule.onNodeWithText("199 kW").assertExists()
    }

    /** B12: "Log" is a tile of its own under System, before Erweitert - no longer at the end of Erweitert's four cards. */
    @Test fun theLogIsAPageOfItsOwn() {
        assertEquals(Group.SYSTEM, Page.LOG.group)
        assertTrue(Page.LOG.ordinal < Page.ADVANCED.ordinal)
    }

    /** B21: Aussehen on the tablet holds the contrast colour and "Tablet folgt Tag/Nacht"; both set the same keys as the car. */
    @Test fun b21ContrastAndDayNightOnTheTablet() {
        rule.setContent { MaterialTheme { Box(Modifier.padding(16.dp)) { CarScreenSettings(settings) } } }
        rule.waitForIdle()
        rule.onNode(hasText("Kontrastfarbe")).assertIsDisplayed()
        rule.onNode(hasText("Tablet folgt Tag/Nacht")).performClick()
        rule.waitForIdle()
        assertTrue(settings.tabletFollowsNight)
        rule.onNode(hasText("Mate-Türkis")).performClick()
        rule.waitForIdle()
        assertEquals(MateAccent.DEFAULT, settings.mateAccent)
        // the passenger mode moved to the page Apps, beside the cinema it frees (B15): not here twice
        assertEquals(0, rule.onAllNodes(hasText("Beifahrermodus")).fetchSemanticsNodes().size)
    }
}
