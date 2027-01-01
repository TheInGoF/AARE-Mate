// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.idmate.mate.track.TrackContent
import app.idmate.mate.track.TrackRecorder
import app.idmate.mate.track.TrackSample
import app.idmate.mate.track.TrackView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** System L-156, E-068: Track is an app in the overview; one press starts it, the rest comes by itself. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class TrackUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context

    @Before fun reset() { context = uxReset() }
    @After fun stop() { TrackRecorder.stop() }

    @Test fun a47StartTrack() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Apps")
        t.tap("Track")
        car.shows("Auf Start tippen und fahren. Runden zählen von selbst.")
        t.tap("Start")
        t.done("A47")
        rule.waitUntil(5_000) { TrackRecorder.view.value.running }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Stopp").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Stopp").performClick()
        rule.waitUntil(5_000) { !TrackRecorder.view.value.running }
    }

    private fun content(view: TrackView, load: (Int) -> Unit = {}, clear: () -> Unit = {}) =
        rule.setContent { TrackContent(view, view.now, 2450, 50, Modifier, {}, {}, load, clear) }

    @Test fun lapsAndDragValues() {
        content(TrackSample.view())
        rule.onNodeWithText("Runde 5").assertIsDisplayed()
        rule.onNodeWithText("Beste Runde").assertIsDisplayed()
        rule.onNodeWithText("Drag").assertHeightIsAtLeast(72.dp).performClick()
        rule.onNodeWithText("0–100 km/h").assertIsDisplayed(); rule.onNodeWithText("100–200 km/h").assertIsDisplayed()
        rule.onNodeWithText("100 bis Spitze").assertIsDisplayed(); rule.onNodeWithText("Viertelmeile").assertIsDisplayed()
        rule.onNodeWithText("36,2 m").assertIsDisplayed()
        // nothing to set while it runs
        rule.onNodeWithText("Bestwerte und Strecken löschen").assertDoesNotExist()
    }

    /** What is on board by steps of 25 kg; deleting asks back. */
    @Test fun loadAndDelete() {
        val loads = ArrayList<Int>(); val cleared = mutableStateOf(0)
        content(TrackSample.view().copy(running = false), { loads += it }) { cleared.value++ }
        rule.onNodeWithText("+").performScrollTo().performClick(); rule.onNodeWithText("−").performClick()
        assertEquals(listOf(75, 25), loads)
        rule.onNodeWithText("Bestwerte und Strecken löschen").performScrollTo().performClick()
        assertEquals(0, cleared.value)
        rule.onNodeWithText("Wirklich löschen?").performClick()
        assertTrue(cleared.value == 1)
    }
}
