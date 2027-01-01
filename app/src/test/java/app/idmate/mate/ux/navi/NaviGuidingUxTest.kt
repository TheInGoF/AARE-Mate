// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux.navi

import android.content.Context
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.guide.NaviSpeaker
import app.idmate.mate.navi.map.NaviStep
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.ux.said
import net.prototux.aare.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * System L-147: the trip under way - from the tile of what is left ("Reiseplan ›", V5) into the trip plan, whose header
 * holds what the menu below it held (V2: a stop, another destination, the route options, the end); the stops, the
 * charging levels, the voice. And V2's promise: route options changed while guiding plan the route anew, once, only when
 * something really changed.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class NaviGuidingUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context

    @Before fun reset() { context = naviReset() }

    private val ionityRow get() = NaviTripPlan.chargerName(NaviSample.ionity)

    /** A07: a rest stop ahead put into the trip - the destination stays. */
    @Test fun a07RestStopOnTheWay() {
        val navi = rule.showNavi { guide() }
        val t = navi.task()
        t.tap("Reiseplan")
        t.tap("Zwischenziel hinzufügen")
        // on the way the chargers and rest stops first; the heading says a stop is chosen
        navi.shows("Zwischenziel")
        t.tap("Raststätten")
        navi.waitFor(NaviSample.REST)
        t.tap(NaviSample.REST)
        t.tap("Navigation starten")
        assertEquals(listOf(NaviSample.REST), navi.f.ownStops.map { it.name })
        assertEquals(NaviSample.DESTINATION, navi.f.targetName)
        t.naviDone("A07")
    }

    /** A07: a pinned place as a stop. */
    @Test fun a07PinnedStop() {
        val navi = rule.showNavi { guide() }
        val t = navi.task()
        t.tap("Reiseplan")
        t.tap("Zwischenziel hinzufügen")
        t.tap(NaviSample.PINNED)
        t.tap("Navigation starten")
        assertEquals(listOf(NaviSample.PINNED), navi.f.ownStops.map { it.name })
        assertTrue(navi.f.guiding)
        t.naviDone("A07p")
    }

    /** A08: a charging stop taken out of the plan with its X. */
    @Test fun a08DropChargingStop() {
        val navi = rule.showNavi { guide() }
        val t = navi.task()
        t.tap("Reiseplan")
        t.tap(rule.onAllNodes(said("Ladestopp entfernen"))[0], "Ladestopp entfernen")
        assertEquals(listOf(NaviSample.enbw), navi.f.chargeStops.toList())
        assertEquals(NaviStep.None, navi.f.panel)
        t.naviDone("A08")
    }

    /** A09: the level to leave a charging stop with. */
    @Test fun a09ChargeLevel() {
        val navi = rule.showNavi { guide() }
        val t = navi.task()
        t.tap("Reiseplan")
        t.tap(ionityRow)
        navi.shows("Laden bis")
        t.tap("80 %")
        assertEquals(80.0, navi.f.levels[NaviSample.ionity])
        t.naviDone("A09")
    }

    /** A10: another charger for a stop - only this stop changes. */
    @Test fun a10OtherCharger() {
        val navi = rule.showNavi { guide() }
        val t = navi.task()
        t.tap("Reiseplan")
        t.tap(ionityRow)
        t.tap("Alternativen anzeigen")
        t.tap(rule.onNode(hasText("18 km früher", substring = true)), "Station")
        t.tap("Nehmen")
        assertEquals(listOf(NaviSample.tesla, NaviSample.enbw), navi.f.chargeStops.toList())
        t.naviDone("A10")
    }

    /**
     * A12 (System L-147 V2 / Navi I-111): motorways avoided while guiding, three taps - the route planned anew a moment
     * later with the same destination and stops, said on the map; leaving the options plans nothing more.
     */
    @Test fun a12OptionsWhileGuiding() {
        val navi = rule.showNavi { guide() }
        val t = navi.task()
        t.tap("Reiseplan")
        // V9: no "Menü" level any more - the header holds it all
        navi.lacks("Menü"); navi.lacks("Mehr")
        t.tap("Routenoptionen")
        t.tap("Autobahnen meiden")
        navi.settle()
        assertTrue(Settings(context).avoidMotorways)
        assertEquals(1, navi.f.replans)
        assertEquals("replan:motorways", navi.f.log.last())
        navi.shows("Route neu berechnet")
        navi.shows("Meidet: Autobahn")
        t.naviDone("A12")
        // back to the plan: what was put into effect is not planned again
        rule.onNode(said("Zurück")).performClick(); rule.waitForIdle()
        assertEquals(NaviStep.Plan, navi.f.panel)
        assertEquals(1, navi.f.replans)
    }

    /** A12 in a quarter split: the plan narrow, its four keys two by two - three taps as on the whole screen. */
    @Test fun a12QuarterSplit() {
        val navi = rule.showNavi(planWidth = 404.dp) { guide() }
        val t = navi.task()
        t.tap("Reiseplan")
        navi.shows("Zwischenziel hinzufügen"); navi.shows("Ziel ändern"); navi.shows("Beenden")
        navi.lacks("Mehr")
        t.tap("Routenoptionen")
        t.tap("Autobahnen meiden")
        navi.settle()
        assertEquals(1, navi.f.replans)
        t.naviDone("A12v")
    }

    /** V2: a plan narrower than any of the car's splits keeps the menu as "Mehr" - it holds the route options too. */
    @Test fun tooNarrowForTheKeysKeepsMore() {
        val navi = rule.showNavi(planWidth = 300.dp) { guide() }
        val t = navi.task()
        t.tap("Reiseplan")
        navi.lacks("Routenoptionen")
        t.tap("Mehr")
        navi.shows("Navigation beenden")
        t.tap("Routenoptionen")
        t.tap("Autobahnen meiden")
        navi.settle()
        assertEquals(1, navi.f.replans)
        assertEquals(4, t.count)
    }

    /** V2: several switches in a row are one new route, with all of them. */
    @Test fun severalSwitchesPlanOnce() {
        val navi = rule.showNavi { guide(); panel = NaviStep.Options(NaviStep.Plan) }
        rule.mainClock.autoAdvance = false
        rule.onNode(said("Autobahnen meiden")).performClick(); rule.mainClock.advanceTimeBy(500)
        rule.onNode(said("Maut meiden")).performClick(); rule.mainClock.advanceTimeBy(500)
        assertEquals("not before the driver is done", 0, navi.f.replans)
        rule.mainClock.advanceTimeBy(2_000)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(listOf("replan:motorways, tolls"), navi.f.log)
    }

    /** V2: switched on and off again - nothing changed, nothing planned anew (Navi L-077: never without cause). */
    @Test fun onAndOffAgainPlansNothing() {
        val navi = rule.showNavi { guide(); panel = NaviStep.Options(NaviStep.Plan) }
        rule.mainClock.autoAdvance = false
        rule.onNode(said("Autobahnen meiden")).performClick(); rule.mainClock.advanceTimeBy(500)
        rule.onNode(said("Autobahnen meiden")).performClick(); rule.mainClock.advanceTimeBy(2_000)
        rule.mainClock.autoAdvance = true
        rule.onNode(said("Zurück")).performClick(); rule.waitForIdle()
        assertFalse(Settings(context).avoidMotorways)
        assertEquals(0, navi.f.replans)
        navi.lacks("Route neu berechnet")
    }

    /** V2: left at once after the switch - put into effect on leaving, once. */
    @Test fun leftAtOnceStillPlans() {
        val navi = rule.showNavi { guide(); panel = NaviStep.Options(NaviStep.Plan) }
        rule.mainClock.autoAdvance = false
        rule.onNode(said("Autobahnen meiden")).performClick(); rule.mainClock.advanceTimeBy(100)
        rule.onNode(said("Schließen")).performClick(); rule.mainClock.advanceTimeBy(100)
        assertEquals(1, navi.f.replans)
        rule.mainClock.advanceTimeBy(3_000)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(1, navi.f.replans)
        assertEquals(NaviStep.None, navi.f.panel)
        assertTrue("the trip goes on", navi.f.guiding)
    }

    /** A13: another destination while guiding - home. */
    @Test fun a13ChangeDestination() {
        val navi = rule.showNavi { guide() }
        val t = navi.task()
        t.tap("Reiseplan")
        t.tap("Ziel ändern")
        navi.shows("Neues Ziel")
        t.tap("Zuhause")
        t.tap("Navigation starten")
        assertEquals(NaviSample.HOME, navi.f.targetName)
        assertEquals("plan:change:${NaviSample.HOME}", navi.f.log.first())
        t.naviDone("A13")
    }

    /** A14 (V2): the end right in the trip plan's header. */
    @Test fun a14EndFromThePlan() {
        val navi = rule.showNavi { guide() }
        val t = navi.task()
        t.tap("Reiseplan")
        t.tap("Beenden")
        assertFalse(navi.f.guiding)
        assertEquals(listOf("end"), navi.f.log)
        navi.shows("Ziel")
        t.naviDone("A14")
    }

    /** A14: the end from the map's controls. */
    @Test fun a14EndFromTheMap() {
        val navi = rule.showNavi { guide() }
        val t = navi.task()
        t.tap(NAVI_MAP)
        t.tap("Navigation beenden")
        assertFalse(navi.f.guiding)
        t.naviDone("A14k")
    }

    /** A16 (Navi L-027): the sign on the map is wrong - tap it, tap the true one; large enough to hit on the car's screen. */
    @Test fun a16CorrectTheSign() {
        val navi = rule.showNavi { guide() }
        val t = navi.task()
        t.tap("100")
        navi.shows("Welches Schild steht hier?")
        for (v in listOf("10 km/h", "70 km/h", "kein Limit")) rule.onNodeWithContentDescription(v).assertWidthIsAtLeast(76.dp).assertHeightIsAtLeast(76.dp)
        t.tap("70")
        assertEquals(70, navi.f.sign)
        assertFalse(navi.f.signCard)
        t.naviDone("A16")
    }

    /** A15: the voice muted - one button round loud, brief, warnings only, mute. */
    @Test fun a15MuteTheVoice() {
        val navi = rule.showNavi { guide() }
        val t = navi.task()
        t.tap(NAVI_MAP)
        t.tap("Laut")
        t.tap("Kurz")
        t.tap("Nur Warnungen")
        assertEquals(NaviSpeaker.Mode.MUTE, navi.f.voice)
        navi.shows("Stumm")
        t.naviDone("A15")
    }
}
