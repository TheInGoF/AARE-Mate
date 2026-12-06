// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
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

    /** A21 (V5): the split one can see - "Navi + Audio" above the tiles; tapped again, it ends. */
    @Test fun a21SplitChip() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Navi + Audio")
        rule.onAllNodesWithTag("split-bar").assertCountEquals(1)
        car.shows(shownMap("Mate Navi"))
        car.shows(shownApp("Spotify"))
        t.done("A21")
        // the chip is marked while the split is on, and ends it
        val off = car.task()
        off.bereiche()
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

    /** A22: a double tap on the split's bar swaps the sides, kept for the next drive. */
    @Test fun a22SwapSides() {
        val car = rule.showCar()
        car.task().longPress(musicSign)
        val split = context.getSharedPreferences("mate_split", Context.MODE_PRIVATE)
        assertTrue("the navigation starts on the right", split.getBoolean("navi_right", true))
        val t = car.task()
        t.doubleTap(rule.onNodeWithTag("split-bar"), "Balken")
        assertFalse("the navigation went to the left, kept", split.getBoolean("navi_right", true))
        rule.onAllNodesWithTag("split-bar").assertCountEquals(1)
        t.done("A22")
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
