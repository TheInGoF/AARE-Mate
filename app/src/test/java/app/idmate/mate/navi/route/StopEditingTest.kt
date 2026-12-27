// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.map.NaviPickPanel
import app.idmate.mate.navi.map.NaviPanel
import app.idmate.mate.navi.map.NaviMapPick
import app.idmate.mate.theme.Mate
import net.prototux.aare.ui.theme.CarTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.spatialk.geojson.Position
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StopEditingTest {
    @get:Rule val rule = createComposeRule()
    @Before fun init() { Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext()) }
    private fun at(x: Double) = Position(longitude = x, latitude = 52.0)
    private val charger = Charger(at(11.5), 250, 6, "Tesla")
    private val charge = NaviTripPlan.Row(NaviTripPlan.Kind.CHARGE, "Ladepark", 0L, 158_000.0, 14.0, 62.0, 21.0, charger.network, charger = charger)
    private val a = NaviTripPlan.Row(NaviTripPlan.Kind.OWN, "Halt A", 0L, 31_000.0, at = at(11.0))
    private val b = NaviTripPlan.Row(NaviTripPlan.Kind.OWN, "Halt B", 0L, 220_000.0, at = at(12.0))
    private val end = NaviTripPlan.Row(NaviTripPlan.Kind.DESTINATION, "Ziel", 0L, 301_000.0, at = at(12.5))
    private val rows = listOf(a, charge, b, end)
    private var order: List<String>? = null

    private fun preview(width: Int, plan: List<NaviTripPlan.Row> = rows) {
        rule.setContent {
            CarTheme(night = true) {
                Column(Modifier.width(width.dp)) {
                    NaviRouteList(plan, emptyList(), true, { emptyList() }, false, {}, { _, _ -> }, {}, {}, {}, {},
                        onReorder = { order = it.map { it.second } }, onRemoveOwn = {})
                }
            }
        }
    }

    @Test fun mapStopCanBeTappedOverAnOpenPlanInASplit() {
        var picked = false
        rule.setContent { CarTheme(night = true) {
            Box(Modifier.size(480.dp, 600.dp)) {
                NaviPickPanel { NaviMapPick("Ort", true, {}, { picked = true }, {}) }
                NaviPanel(Modifier.fillMaxSize()) {}
            }
        } }
        // Real touch instead of the accessibility action, which can reach a covered button.
        rule.onNodeWithText("Als Zwischenziel").performTouchInput { click() }
        assertEquals(true, picked)
    }

    @Test fun shortDisplayKeepsMapDirectionsReachable() {
        var go = false
        rule.setContent { CarTheme(night = true) {
            Box(Modifier.size(360.dp, 280.dp)) {
                NaviPickPanel { NaviMapPick("Ort", true, { go = true }, {}, {}, charger) }
            }
        } }
        rule.onNodeWithText("Dahin navigieren").performScrollTo().assertIsDisplayed().performTouchInput { click() }
        assertEquals(true, go)
    }

    @Test fun shortDisplayKeepsAllFourActionsAtTheWidthBoundary() {
        rule.setContent { CarTheme(night = true) {
            Column(Modifier.size(300.dp, 440.dp)) {
                NaviTripPlanPanel(rows, onBack = null, onClose = {}, header = PlanHeader({}, {}, {}, {}, {}))
            }
        } }
        rule.onNodeWithText("Routenoptionen").assertIsDisplayed()
        rule.onNodeWithText("Beenden").assertIsDisplayed()
    }

    @Test fun shortDisplayLeavesRoomToScrollThroughTheTrip() {
        var edited = false
        rule.setContent { CarTheme(night = true) {
            Column(Modifier.size(364.dp, 320.dp)) {
                NaviTripPlanPanel(rows, onBack = null, onClose = {}, nowPercent = 55.0,
                    header = PlanHeader({}, {}, {}, {}, {}), onEdit = { edited = true }, onDropCharge = {}, onDropOwn = {})
            }
        } }
        val list = rule.onNode(hasScrollToNodeAction())
        list.assertHeightIsAtLeast(88.dp)
        list.performScrollToNode(hasText("Halt B"))
        rule.onNodeWithText("Halt B").assertIsDisplayed()
        list.performScrollToNode(hasText("Route und Ladestopps bearbeiten"))
        rule.onNodeWithText("Route und Ladestopps bearbeiten").performTouchInput { click() }
        assertEquals(true, edited)
    }

    @Test fun everyChargeLevelIsReachable() {
        var picked: Double? = null
        rule.setContent { CarTheme(night = true) {
            ChargeLevelChips(62.0, null, Modifier.width(190.dp)) { picked = it }
        } }
        for (level in listOf(70, 80, 90, 100)) {
            rule.onNodeWithText("$level %").assertIsDisplayed().performClick()
            assertEquals(level.toDouble(), picked)
        }
    }

    private val via = at(11.501) to "Eigener Ladestopp"
    private fun planned() = NaviTripPlan.legSpeeds(NaviTripPlan.rows(
        listOf(NaviStops.Mark(a.at!!, 31_000.0, 900.0), NaviStops.Mark(via.first, 158_000.0, 4500.0)),
        listOf(ChargePlanner.Stop(charger, 158_000.0, 14.0, 62.0, 21.0)),
        listOf(a.at to a.name, via), 0.0, 0.0, 301_000.0, 9000.0, 0L, "Ziel", 24.0, end.at,
        vias = listOf(NaviSession.Via(a.at, false), NaviSession.Via(via.first, true))), listOf(120, 110))

    @Test fun removingAnotherStopDoesNotDropMyCharger() {
        var left: List<Pair<Position, String>>? = null
        val plan = planned()
        rule.setContent { Column(Modifier.width(520.dp)) {
            NaviRouteList(plan, emptyList(), true, { emptyList() }, false, {}, { _, _ -> }, {}, {}, {}, {}, {}, onRemoveOwn = { left = it })
        } }
        rule.onNodeWithContentDescription("Zwischenziel entfernen").performClick()
        assertEquals(listOf(via), left)
    }

    @Test fun editingTheRunningTripKeepsMyCharger() {
        var left: List<Pair<Position, String>>? = null
        val plan = planned()
        rule.setContent { Column(Modifier.width(520.dp)) {
            NaviTripPlanPanel(plan, onBack = null, onClose = {}, onEdit = { left = it })
        } }
        rule.onNodeWithText("Route und Ladestopps bearbeiten").performClick()
        assertEquals(listOf(a.at to a.name, via), left)
    }

    @Test fun narrowPreviewKeepsNamesAndControls() {
        preview(190)
        for (r in rows) rule.onNodeWithText(r.name, useUnmergedTree = true).assertIsDisplayed()
        assertEquals(2, rule.onAllNodesWithContentDescription("Zwischenziel entfernen").fetchSemanticsNodes().size)
    }

    @Test fun narrowPlanKeepsNamesAndControls() {
        rule.setContent { CarTheme(night = true) {
            Column(Modifier.width(190.dp)) {
                NaviTripPlanPanel(rows, onBack = null, onClose = {}, onDropCharge = {}, onDropOwn = {})
            }
        } }
        for (r in rows) rule.onNodeWithText(r.name, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun chargersHaveAGripInThePreview() {
        preview(520)
        assertEquals(4, rule.onAllNodesWithContentDescription("Zum Umsortieren lange drücken und ziehen", useUnmergedTree = true)
            .fetchSemanticsNodes().size)
    }

    @Test fun doNotSkipAnAutomaticChargerUntilTheNextOwnStopIsReached() {
        // The tall, expanded charger is passed over. Crossing its midpoint alone changes nothing.
        fun move(offset: Float, withCharge: Boolean = false) =
            stopMove(rows, 0, offset, 4f, withCharge, destination = false) { if (it === charge) 280 else 120 }
        assertNull(move(170f))
        assertEquals(2 to 408f, move(350f))
        assertEquals(1 to 284f, move(170f, withCharge = true))
    }

    @Test fun keepDraggingAfterTheRowsMoveOnScreen() {
        preview(520, listOf(a, b, end))
        rule.onNodeWithText("Ziel").performTouchInput {
            down(center); advanceEventTime(900)
            repeat(8) { moveBy(Offset(0f, -10f)); advanceEventTime(16) }
        }
        // Unlike a gesture sent in a single batch, the car redraws the reordered rows before the driver lets go.
        rule.waitForIdle()
        rule.onRoot().performTouchInput {
            repeat(9) { moveBy(Offset(0f, -10f)); advanceEventTime(16) }
            up()
        }
        rule.waitForIdle()
        assertEquals(listOf("Ziel", "Halt A", "Halt B"), order)
    }
}
