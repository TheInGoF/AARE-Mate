// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.charge.ChargeChain
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.map.estimating
import app.idmate.mate.navi.route.NaviSession.Kind
import app.idmate.mate.theme.Mate
import net.prototux.aare.ui.theme.CarTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** I-188: the route's preview - one way for distances and times, the speed sign takes a tap, the plurals. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class NaviRoutePreviewTest {
    @get:Rule val rule = createComposeRule()

    @Before fun mate() { Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext()) }

    private fun res(min: Double) = ChargeChain.Result(emptyList(), 24.0, 0.0, 0.0, min, 0, 0L)
    private fun preview(km: Double, minutes: Double) = Preview("Musterstadt", km, minutes, 52.3, 24.0, false,
        speed = ChargeSpeed.Advice(listOf(130, 140), listOf(158_000.0, 301_000.0), res(215.0),
            listOf(ChargeSpeed.Option(130, res(216.0)), ChargeSpeed.Option(150, res(219.0)))),
        styles = mapOf(TravelSpeed.Style.EFFICIENT to (232.0 to 1), TravelSpeed.Style.OPTIMAL to (215.0 to 1), TravelSpeed.Style.FAST to (221.0 to 2)))

    private fun show(p: Preview, onSpeed: () -> Unit = {}) = rule.setContent {
        Column(Modifier.width(560.dp).height(1060.dp)) {
            NaviPreview(p, null, "Musterstadt", emptyList(), 0, 0, onPick = {}, onStart = {}, onBack = {}, onClose = {}, canPlan = true,
                style = TravelSpeed.Style.OPTIMAL, onStyle = {}, onSpeed = onSpeed)
        }
    }

    @Test fun figuresAsEverywhere() {
        show(preview(301.0, 215.0))
        rule.onNodeWithText("301 km").assertIsDisplayed()          // before: "301,0 km"
        rule.onNodeWithText("Strecke wählen").assertDoesNotExist()
        rule.onNode(hasText("3 h 35") and hasText("Optimal")).assertIsSelected()
        // A compact charger icon and count, with spoken singular and plural.
        rule.onNode(hasText("3 h 52") and hasContentDescription("1 Ladestopp")).assertIsDisplayed()
        rule.onNode(hasText("3 h 41") and hasContentDescription("2 Ladestopps")).assertIsDisplayed()
    }

    @Test fun switchingTravelStylesUpdatesTheMainTimeImmediately() {
        val p = preview(301.0, 215.0)
        val selected = mutableStateOf(TravelSpeed.Style.OPTIMAL)
        rule.setContent {
            Column(Modifier.width(560.dp).height(1060.dp)) {
                NaviPreview(p.estimating(selected.value, p.styles), null, "Musterstadt", emptyList(), 0, 0,
                    onPick = {}, onStart = {}, onBack = {}, onClose = {}, canPlan = true,
                    style = selected.value, onStyle = { selected.value = it })
            }
        }
        for ((key, time) in listOf("Effizient" to "3 h 52", "Schnell" to "3 h 41", "Optimal" to "3 h 35")) {
            rule.onNodeWithText(key).performClick()
            rule.onNode(hasText(time) and hasText(key)).assertIsSelected()
            rule.onNode(hasText(time) and !hasText(key)).assertIsDisplayed()
        }
    }

    @Test fun roadAndStyleRemainIndependentEvenWhenTrafficArrives() {
        val style = mutableStateOf(TravelSpeed.Style.OPTIMAL)
        val chosen = mutableStateOf(0)
        val delays = mutableStateOf(emptyMap<Kind, Int>())
        val roads = listOf(
            Kind.FAST to Preview("Test", 30.0, 35.0, 4.7, 35.0, false,
                styles = TravelSpeed.Style.entries.associateWith { 34.0 to 0 }),
            Kind.ALT to Preview("Test", 33.0, 36.0, 5.2, 34.0, false))
        rule.setContent {
            Column(Modifier.width(520.dp).height(660.dp)) {
                NaviPreview(roads[chosen.value].second, null, "Test", roads, chosen.value, 0,
                    onPick = { chosen.value = it }, onStart = {}, onBack = {}, onClose = {}, canPlan = true,
                    style = style.value, onStyle = { style.value = it }, delays = delays.value)
            }
        }
        rule.onNodeWithText("Strecke wählen").assertIsDisplayed()
        rule.onNodeWithText("Fahrstil auf dieser Strecke").assertIsDisplayed()
        // 30 km in 35 min against 33 km in 36: one road is all three, the other an alternative
        rule.onNodeWithText("Schnellste · Kürzeste").assertIsSelected()
        rule.onNode(hasText("Optimal") and hasText("Früheste Ankunft")).assertIsSelected()
        rule.runOnIdle { delays.value = mapOf(Kind.FAST to 5, Kind.ALT to 0) }
        // with the jam the other road is the faster one: the names follow the times on the cards, the choice stays
        rule.onNode(hasText("Kürzeste") and hasText("40 min") and hasText("inkl. 5 min Stau")).assertIsSelected()
        rule.onNode(hasText("Optimal · Schnellste") and hasText("36 min")).assertIsNotSelected()
        // Identical estimates without stops do not repeat three slightly different times below the route.
        rule.onNodeWithText("39 min").assertDoesNotExist()
        rule.onNode(hasText("Schnell") and hasText("Kurze Ladestopps")).performClick()
        rule.onNodeWithText("Kürzeste").assertIsSelected()
        rule.onNodeWithText("Optimal · Schnellste").performClick()
        rule.onNodeWithText("Schnell").assertIsSelected()
        rule.onNodeWithText("Optimal · Schnellste").assertIsSelected()
        rule.onNode(hasText("Effizient") and hasText("Bis 120 km/h")).performClick()
        rule.onNodeWithText("Effizient").assertIsSelected()
        rule.onNodeWithText("Optimal · Schnellste").assertIsSelected()
        rule.onNodeWithText("Kürzeste").assertIsNotSelected()
        rule.onNodeWithText("34 %").assertIsDisplayed()
    }

    /** Navi L-081: the three roads to Ganzlin beside each other, each with its name. */
    @Test fun theBestTheFastestAndTheShortest() {
        val roads = listOf(Kind.BEST to Preview("Test", 82.4, 80.5, 14.0, 60.0, false), Kind.FAST to Preview("Test", 94.1, 77.9, 18.0, 55.0, false),
            Kind.SHORT to Preview("Test", 75.4, 85.6, 12.5, 62.0, false))
        rule.setContent {
            Column(Modifier.width(520.dp).height(660.dp)) {
                NaviPreview(roads[0].second, null, "Test", roads, 0, 0, onPick = {}, onStart = {}, onBack = {}, onClose = {}, canPlan = true)
            }
        }
        rule.onNode(hasText("Optimal") and hasText("1 h 21")).assertIsSelected()
        rule.onNode(hasText("Schnellste") and hasText("1 h 18")).assertIsDisplayed()
        rule.onNode(hasText("Kürzeste") and hasText("1 h 26")).assertIsDisplayed()
        rule.onNodeWithText("Alternative").assertDoesNotExist()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun longClosureCanScrollWithoutHidingStartOrCancel() {
        var started = false
        rule.setContent {
            CarTheme(night = true) {
                Column(Modifier.width(310.dp).height(380.dp)) {
                    NaviPreview(preview(42.0, 57.0), null, "Test", emptyList(), 0, 0,
                        onPick = {}, onStart = { started = true }, onBack = {}, onClose = {},
                        note = "Vollsperrung wegen Straßenbauarbeiten zwischen zwei Anschlussstellen. ".repeat(6),
                        noteAction = net.prototux.aare.R.string.detour_stay to {})
                }
            }
        }
        rule.onNode(hasText("Abbrechen") or hasContentDescription("Abbrechen")).assertIsDisplayed()
        rule.onNode(hasContentDescription("Navigation starten") and hasText("Start")).assertIsDisplayed()
        rule.onNodeWithText("Auf der Strecke bleiben").performScrollTo().assertIsDisplayed()
        rule.onNode(hasContentDescription("Navigation starten") and hasText("Start")).performClick()
        assertEquals(true, started)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun quarterWidthStillShowsTheSelectedRoadAndStart() {
        val roads = listOf(Kind.BEST to preview(82.4, 80.5), Kind.FAST to preview(94.1, 77.9), Kind.SHORT to preview(75.4, 85.6))
        val chosen = mutableStateOf(0)
        rule.setContent {
            CarTheme(night = true) {
                Column(Modifier.width(190.dp).height(520.dp)) {
                    NaviPreview(roads[chosen.value].second, null, "Test", roads, chosen.value, 15,
                        onPick = { chosen.value = it }, onStart = {}, onBack = {}, onClose = {})
                }
            }
        }
        rule.onNode(hasContentDescription("Navigation starten · 15") and hasText("Start · 15")).assertIsDisplayed()
        rule.onNodeWithText("Optimal", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Kürzeste").performScrollTo().performClick()
        rule.onNodeWithText("Kürzeste", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Kürzeste").assertIsSelected()
        rule.onNodeWithText("Akku am Ziel").performScrollTo().assertIsDisplayed()
    }

    @Test fun aShortRouteInMetres() {
        show(preview(0.4, 2.0))
        rule.onNodeWithText("400 m").assertIsDisplayed()           // before: "0,4 km", and "0 km" on a route card
        rule.onNode(hasText("2 min") and !hasText("Optimal")).assertIsDisplayed()
    }

    @Test fun theSpeedSignTakesATap() {
        var taps = 0
        show(preview(301.0, 215.0)) { taps++ }
        rule.onNodeWithText("130").performClick()                  // before: the sign's long press swallowed the tap
        assertEquals(1, taps)
    }
}
