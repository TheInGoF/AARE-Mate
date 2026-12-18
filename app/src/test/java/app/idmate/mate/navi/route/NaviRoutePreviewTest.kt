// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.charge.ChargeChain
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.map.estimating
import app.idmate.mate.theme.Mate
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
        rule.onNodeWithText("3 h 35").assertIsDisplayed()
        // the styles in the same way as the figures (before "3:52 h"), the stops counted right
        rule.onNodeWithText("3 h 52 · 1 Ladestopp").assertIsDisplayed()
        rule.onNodeWithText("3 h 41 · 2 Ladestopps").assertIsDisplayed()
    }

    @Test fun switchingTravelStylesUpdatesTheMainTimeImmediately() {
        val p = preview(301.0, 215.0)
        val selected = androidx.compose.runtime.mutableStateOf(TravelSpeed.Style.OPTIMAL)
        rule.setContent {
            Column(Modifier.width(560.dp).height(1060.dp)) {
                NaviPreview(p.estimating(selected.value, p.styles), null, "Musterstadt", emptyList(), 0, 0,
                    onPick = {}, onStart = {}, onBack = {}, onClose = {}, canPlan = true,
                    style = selected.value, onStyle = { selected.value = it })
            }
        }
        for ((key, time) in listOf("Effizient" to "3 h 52", "Schnell" to "3 h 41", "Optimal" to "3 h 35")) {
            rule.onNodeWithText(key).performClick()
            rule.onNodeWithText(time).assertIsDisplayed()
        }
    }

    @Test fun aShortRouteInMetres() {
        show(preview(0.4, 2.0))
        rule.onNodeWithText("400 m").assertIsDisplayed()           // before: "0,4 km", and "0 km" on a route card
        rule.onNodeWithText("2 min").assertIsDisplayed()
    }

    @Test fun theSpeedSignTakesATap() {
        var taps = 0
        show(preview(301.0, 215.0)) { taps++ }
        rule.onNodeWithText("130").performClick()                  // before: the sign's long press swallowed the tap
        assertEquals(1, taps)
    }
}
