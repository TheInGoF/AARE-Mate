// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import net.prototux.aare.ui.car.CarCall
import net.prototux.aare.ui.car.CarScreen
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
 * System L-147: the bar at the driver's corner - music, the split, calls, the phone's assistant and the grid sign of
 * "Bereiche" (V5). Each task from Mate Navi in front, as the review counts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class BarUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context

    @Before fun reset() { context = uxReset() }

    /** The music sign in the bar, as the car's screen reader names it. */
    private val musicSign = "Musik neben die Navigation"

    /** A16: what plays opens with the music sign. */
    @Test fun a16MusicOpensWithOneTap() {
        val car = rule.showCar()
        val t = car.task()
        t.tap(musicSign)
        car.shows(shownApp("Spotify"))
        assertEquals(CarScreen.App(Sample.SPOTIFY), car.state.screen)
        t.done("A16")
    }

    /** A17: "Weiter" plays the next title, "Pause" pauses - one tap each, while the navigation is in front. */
    @Test fun a17NextAndPause() {
        val car = rule.showCar()
        val next = car.task()
        next.tap("Weiter")
        assertEquals(Sample.NEXT_TITLE, car.state.nowPlaying?.title)
        next.done("A17")
        val pause = car.task()
        pause.tap("Pause")
        assertFalse(car.state.nowPlaying!!.playing)
        car.shows("Wiedergabe")
        pause.done("A17p")
        assertEquals(listOf("next", "play/pause"), car.actions.log)
    }

    /** A21 (V5, L-152): the split one can see - "Navi + Audio" in the bookmark's menu; tapped again, it ends. */
    @Test fun a21SplitChip() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Ansichten")
        t.tap("Navi + Audio")
        rule.onAllNodesWithTag("split-bar").assertCountEquals(1)
        car.shows(shownMap("Mate Navi"))
        car.shows(shownApp("Spotify"))
        t.done("A21")
        // the chip is marked while the split is on, and ends it
        val off = car.task()
        off.bereiche()
        off.tap("Ansichten")
        off.tap("Navi + Audio")
        rule.onAllNodesWithTag("split-bar").assertCountEquals(0)
        car.shows(shownMap("Mate Navi"))
    }

    /** A21: the long press on the music sign stays as the shortcut. */
    @Test fun a21SplitByLongPress() {
        val car = rule.showCar()
        val t = car.task()
        t.longPress(musicSign)
        rule.onAllNodesWithTag("split-bar").assertCountEquals(1)
        t.done("A21g")
    }

    /**
     * A22 (System L-150): a tap on the split's bar shows its key "Seiten tauschen" - a tap there swaps the sides, kept for
     * the next drive. The key stays while it is used and goes 5 s after the last touch.
     */
    @Test fun a22SwapSides() {
        val car = rule.showCar()
        car.task().longPress(musicSign)
        val split = context.getSharedPreferences("mate_split", Context.MODE_PRIVATE)
        assertTrue("the navigation starts on the right", split.getBoolean("navi_right", true))
        rule.mainClock.autoAdvance = false
        val t = car.task()
        t.tap(rule.onNodeWithTag("split-bar"), "Balken")
        rule.mainClock.advanceTimeBy(500)
        t.tap("Seiten tauschen")
        rule.mainClock.advanceTimeBy(500)
        assertFalse("the navigation went to the left, kept", split.getBoolean("navi_right", true))
        // again: back, the key still there
        rule.onNode(hasContentDescription("Seiten tauschen")).performClick()
        rule.mainClock.advanceTimeBy(500)
        assertTrue("and back to the right", split.getBoolean("navi_right", false))
        rule.mainClock.advanceTimeBy(4_000)
        rule.onAllNodesWithTag("split-swap").assertCountEquals(1)
        rule.mainClock.advanceTimeBy(1_500)
        rule.onAllNodesWithTag("split-swap").assertCountEquals(0)
        rule.onAllNodesWithTag("split-bar").assertCountEquals(1)
        rule.mainClock.autoAdvance = true
        t.done("A22")
    }

    /**
     * I-185: the key stands above the grip, not on it - drawn again from the middle right after a touch, the bar takes the
     * new share and the sides stay.
     */
    @Test fun theKeyLeavesTheGripFree() {
        val car = rule.showCar()
        car.task().longPress(musicSign)
        val split = context.getSharedPreferences("mate_split", Context.MODE_PRIVATE)
        val right = split.getBoolean("navi_right", true)
        val before = split.getFloat("navi_share", 0.5f)
        rule.onNodeWithTag("split-bar").performClick()
        rule.waitForIdle()
        val bar = rule.onNodeWithTag("split-bar").fetchSemanticsNode().boundsInRoot
        val key = rule.onNodeWithTag("split-swap").fetchSemanticsNode().boundsInRoot
        val density = rule.density.density
        assertTrue("the key above the grip: key $key, bar $bar", key.bottom <= bar.center.y - 56f * density)
        // drawn again from the middle: a new share, no swap
        rule.onNodeWithTag("split-bar").performTouchInput { down(center); advanceEventTime(700); moveBy(Offset(-300f, 0f)); up() }
        rule.waitForIdle()
        assertEquals("the sides stay", right, split.getBoolean("navi_right", true))
        assertTrue("a new share: ${split.getFloat("navi_share", 0.5f)}", split.getFloat("navi_share", before) != before)
    }

    /**
     * I-193 (08.12.2026: "dann wandert der Greifer und der Button nicht mit … mittig von den beiden vorangezeigten Screens"):
     * drawn, the grip and its key go along, in the middle between the two areas shown; let go, they stay about there.
     */
    @Test fun theBarGoesAlongBetweenTheAreasShown() {
        val car = rule.showCar()
        car.task().longPress(musicSign)
        val bar = { rule.onNodeWithTag("split-bar").fetchSemanticsNode().boundsInRoot.center.x }
        val before = bar()
        rule.onNodeWithTag("split-bar").performTouchInput { down(center); advanceEventTime(700); moveBy(Offset(-300f, 0f)) }
        rule.waitForIdle()
        val held = bar()
        val zones = rule.onAllNodesWithTag("split-zone").fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.left }
        assertEquals("two areas shown", 2, zones.size)
        assertTrue("the bar went along: $before -> $held", held < before - 100f)
        assertEquals("in the middle between the areas ${zones[0]} ${zones[1]}", (zones[0].right + zones[1].left) / 2, held, 2f)
        rule.onNodeWithTag("split-bar").performTouchInput { up() }
        rule.waitForIdle()
        assertEquals("let go, it stays about there", held, bar(), 12f * rule.density.density)
    }

    /** L-150: a quick flick and a double tap on the bar no longer swap the sides (they did by mistake). */
    @Test fun flickAndDoubleTapNoLongerSwap() {
        val car = rule.showCar()
        car.task().longPress(musicSign)
        val split = context.getSharedPreferences("mate_split", Context.MODE_PRIVATE)
        val right = split.getBoolean("navi_right", true)
        val share = split.getFloat("navi_share", 0.5f)
        rule.onNodeWithTag("split-bar").performTouchInput { down(center); advanceEventTime(40); moveBy(Offset(160f, 0f)); advanceEventTime(40); up() }
        rule.waitForIdle()
        rule.onNodeWithTag("split-bar").performTouchInput { doubleClick() }
        rule.waitForIdle()
        assertEquals("the sides stay", right, split.getBoolean("navi_right", true))
        rule.onAllNodesWithTag("split-bar").assertCountEquals(1)
        assertEquals("a short flick within a step leaves the share", share, split.getFloat("navi_share", 0.5f), 0.3f)
    }

    /**
     * A21f (System L-149): the bar drawn past the outer step to the navigation's far edge ends the split - the map alone,
     * full. The share is kept for the next split.
     */
    @Test fun a21DrawnToTheEdge() {
        val car = rule.showCar()
        car.task().longPress(musicSign)
        val split = context.getSharedPreferences("mate_split", Context.MODE_PRIVATE)
        assertTrue("the navigation on the right", split.getBoolean("navi_right", true))
        val t = car.task()
        // the navigation on the right grows when the bar goes left
        t.touch(rule.onNodeWithTag("split-bar"), "Balken an den Rand") { down(center); advanceEventTime(700); moveBy(Offset(-900f, 0f)); up() }
        rule.waitForIdle()
        rule.onAllNodesWithTag("split-bar").assertCountEquals(0)
        car.shows(shownMap("Mate Navi"))
        assertFalse("the split is off", split.getBoolean("split_on", true))
        t.done("A21f")
    }

    /** A21p (System L-149): the other way, the player alone - the map goes. */
    @Test fun a21DrawnToTheOtherEdge() {
        val car = rule.showCar()
        car.task().longPress(musicSign)
        val t = car.task()
        t.touch(rule.onNodeWithTag("split-bar"), "Balken an den anderen Rand") { down(center); advanceEventTime(700); moveBy(Offset(900f, 0f)); up() }
        rule.waitForIdle()
        rule.onAllNodesWithTag("split-bar").assertCountEquals(0)
        car.shows(shownApp("Spotify"))
        assertEquals(0, rule.onAllNodes(hasText(shownMap("Mate Navi"))).fetchSemanticsNodes().size)
        t.done("A21p")
    }

    /** A26: a call ringing is answered with one tap; the green sign in the bar then shows it is on. */
    @Test fun a26AnswerCall() {
        val car = rule.showCar { call = CarCall(ringing = true, name = "Maria", sinceMs = System.currentTimeMillis()) }
        val t = car.task()
        t.tap("Annehmen")
        assertEquals(false, car.state.call?.ringing)
        car.shows("Anruf läuft")
        car.lacks("Annehmen")
        t.done("A26")
    }

    /** A27: the green sign shows the call, "Auflegen" ends it. */
    @Test fun a27EndCall() {
        val car = rule.showCar { call = CarCall(ringing = false, name = "Maria", sinceMs = System.currentTimeMillis() - 60_000) }
        val t = car.task()
        t.tap("Anruf läuft")
        car.shows("Maria")
        t.tap("Auflegen")
        assertEquals(null, car.state.call)
        car.lacks("Anruf läuft")
        t.done("A27")
    }

    /** A44: a long press on the microphone asks the phone's assistant. */
    @Test fun a44PhoneAssistant() {
        val car = rule.showCar()
        val t = car.task()
        t.longPress("Sprache")
        assertEquals(listOf("assistant"), car.actions.log)
        t.done("A44")
    }

    /** V5: the area button shows the grid sign of "Bereiche" - after the app's name, or in front where no area is. */
    @Test fun areaButtonShowsTheGridSign() {
        val car = rule.showCar()
        rule.onNode(hasText("Mate Navi") and hasContentDescription(AREAS)).assertExists()
        // the phone in front belongs to no area of the bar: the button says "Bereiche" itself
        car.state.screen = CarScreen.App(net.prototux.aare.host.CarRuntime.PHONE_ID)
        rule.waitForIdle()
        car.shows(shownApp("Telefon"))
        rule.onNode(hasText(AREAS)).assertExists()
        val t = car.task()
        t.bereiche()
        car.shows("Dashboard")
    }
}
