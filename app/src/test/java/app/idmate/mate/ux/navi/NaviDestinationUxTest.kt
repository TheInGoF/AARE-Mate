// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux.navi

import android.content.Context
import androidx.compose.ui.test.hasText
import app.idmate.mate.navi.map.NaviDebug
import app.idmate.mate.navi.map.NaviStep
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
import androidx.compose.ui.test.junit4.createComposeRule

/**
 * System L-147: a destination chosen before the trip - from the tiles behind "Ziel", the search, the last destinations,
 * the trip lost; and the route options before the start. Each from Mate Navi's map without a trip.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class NaviDestinationUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context

    @Before fun reset() { context = naviReset() }

    private fun NaviUx.started(name: String) {
        assertTrue("guided", f.guiding)
        assertEquals(name, f.target?.name)
        assertEquals(NaviStep.None, f.panel)
    }

    /** A01: home, from its tile. */
    @Test fun a01Home() {
        val navi = rule.showNavi()
        val t = navi.task()
        t.tap("Ziel")
        navi.shows("Zuhause")
        t.tap("Zuhause")
        navi.shows(NaviSample.HOME)
        t.tap("Navigation starten")
        navi.started(NaviSample.HOME)
        assertEquals(listOf("plan:new:${NaviSample.HOME}", "go:${NaviSample.HOME}"), navi.f.log)
        t.naviDone("A01")
    }

    /** A01: a pinned place, its own tile beside home. */
    @Test fun a01Pinned() {
        val navi = rule.showNavi()
        val t = navi.task()
        t.tap("Ziel")
        t.tap(NaviSample.PINNED)
        t.tap("Navigation starten")
        navi.started(NaviSample.PINNED)
        t.naviDone("A01p")
    }

    /** A02: a place of the driver's own list "Arbeit". */
    @Test fun a02OwnList() {
        val navi = rule.showNavi()
        val t = navi.task()
        t.tap("Ziel")
        t.tap(NaviSample.WORK_LIST)
        navi.shows("Lager Nord")
        t.tap(NaviSample.OFFICE)
        t.tap("Navigation starten")
        navi.started(NaviSample.OFFICE)
        t.naviDone("A02")
    }

    /** A03: an address typed - the driver's own places come first, before the map server answers. */
    @Test fun a03Address() {
        val navi = rule.showNavi()
        val t = navi.task()
        t.tap("Ziel")
        t.tap("Suchen mit Tastatur oder Sprache")
        // the keyboard is open; what is typed counts as one step (menu.md, "Zählregeln") - given as if typed
        t.touch(rule.onNode(hasText("q")), "Adresse tippen") {}
        NaviDebug.searchQuery = "Bäckerei"
        navi.waitFor(NaviSample.PINNED)
        t.tap(NaviSample.PINNED)
        t.tap("Navigation starten")
        navi.started(NaviSample.PINNED)
        t.naviDone("A03")
    }

    /** A04: the nearest fast charger. */
    @Test fun a04FastCharger() {
        val navi = rule.showNavi()
        val t = navi.task()
        t.tap("Ziel")
        t.tap("Schnelllader")
        navi.waitFor("IONITY · 350 kW")
        navi.shows("Tesla · 250 kW")
        t.tap("IONITY · 350 kW")
        t.tap("Navigation starten")
        navi.started("IONITY · 350 kW")
        t.naviDone("A04")
    }

    /** A05: one of the last destinations again. */
    @Test fun a05Recent() {
        val navi = rule.showNavi()
        val t = navi.task()
        t.tap("Ziel")
        t.tap("Letzte Ziele")
        t.tap(NaviSample.RECENT)
        t.tap("Navigation starten")
        navi.started(NaviSample.RECENT)
        t.naviDone("A05")
    }

    /** A06: the trip lost with the connection, offered above "Ziel" - its route in the preview, started. */
    @Test fun a06Resume() {
        val navi = rule.showNavi { resume = NaviSample.destination }
        val t = navi.task()
        t.tap("Fortsetzen")
        navi.shows(NaviSample.DESTINATION)
        t.tap("Navigation starten")
        navi.started(NaviSample.DESTINATION)
        t.naviDone("A06")
    }

    /** A11: motorways avoided before the start - the setting kept for the next plan, nothing planned anew. */
    @Test fun a11OptionsBeforeTheStart() {
        val navi = rule.showNavi()
        val t = navi.task()
        t.tap("Ziel")
        t.tap("Routenoptionen")
        t.tap("Autobahnen meiden")
        navi.settle()
        assertTrue(Settings(context).avoidMotorways)
        assertEquals("nothing guided, nothing planned anew", 0, navi.f.replans)
        navi.lacks("Route neu berechnet")
        t.naviDone("A11")
    }

    /** From a preview the route options plan the preview anew on return (Navi I-052b), not a guided route. */
    @Test fun optionsFromThePreviewPlanItAgain() {
        val navi = rule.showNavi()
        val t = navi.task()
        t.tap("Ziel")
        t.tap("Zuhause")
        t.tap("Routenoptionen")
        t.tap("Maut meiden")
        navi.settle()
        assertEquals(0, navi.f.replans)
        t.tap("Zurück")
        assertTrue(Settings(context).avoidTolls)
        assertEquals(listOf("plan:new:${NaviSample.HOME}", "plan:new:${NaviSample.HOME}"), navi.f.log)
        assertFalse(navi.f.guiding)
    }
}
