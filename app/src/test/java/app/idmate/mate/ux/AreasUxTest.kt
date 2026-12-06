// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import net.prototux.aare.ui.car.CarScreen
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
 * System L-147: "Bereiche" - its tiles in one row that fits the car's width (V1: "Einstellungen" and "Klang" after
 * "Apps"), the apps of an area by a swipe up, the messenger with its count of unread messages (V5), the app overview.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class AreasUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context

    @Before fun reset() { context = uxReset() }

    /** V1: every tile in one row inside the screen, parked with the cinema too; the settings and the sound after "Apps". */
    @Test fun allTilesFitTheCarScreen() {
        rule.showCar { parkedForFilms = true }
        val t = Taps(rule)
        t.bereiche()
        val width = rule.onRoot().getBoundsInRoot().right
        val tiles = listOf("Dashboard", "Navi", "Audio", "Messenger", "Telefon", "Kino", "Ansichten", "Apps", "Einstellungen", "Klang")
        val lefts = tiles.map { label ->
            val tile = rule.onNode(hasText(label))
            tile.assertIsDisplayed()
            val b = tile.getBoundsInRoot()
            assertTrue("$label lies inside the screen: $b, width $width", b.left >= 0.dp && b.right <= width)
            b.left
        }
        assertTrue("in this order: $tiles - $lefts", lefts.zipWithNext().all { (a, b) -> a < b })
        // the split's chip and the fault's chip stand there as well
        rule.onNode(hasText("Navi + Audio")).assertIsDisplayed()
        rule.onNode(hasText("Fehler markieren")).assertIsDisplayed()
    }

    /** V1: "Einstellungen" and "Mate EQ" stay in the app overview as well - nothing moved away. */
    @Test fun settingsAndSoundStayInTheAppOverview() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Apps")
        assertEquals(CarScreen.Launcher, car.state.screen)
        rule.onNode(hasText("Einstellungen")).assertIsDisplayed()
        rule.onNode(hasText("Mate EQ")).assertIsDisplayed()
    }

    /** A30: the dashboard from the navigation. */
    @Test fun a30Dashboard() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Dashboard")
        car.shows(shownApp("Mate-Dashboard"))
        t.done("A30")
    }

    /** A20: another music app from the swipe up on "Audio"; it is the area's app from then on. */
    @Test fun a20OtherMusicApp() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.swipeUp("Audio")
        t.tap("Podimo")
        car.shows(shownApp("Podimo"))
        assertEquals("com.podimo", context.getSharedPreferences("idmate_choice", Context.MODE_PRIVATE).getString("music", null))
        t.done("A20")
    }

    /** A43: another navigation app from the swipe up on "Navi". */
    @Test fun a43OtherNaviApp() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.swipeUp("Navi")
        t.tap("Google Maps")
        car.shows(shownMap("Google Maps"))
        assertEquals(Sample.MAPS_PACKAGE, context.getSharedPreferences("idmate_choice", Context.MODE_PRIVATE).getString("navi", null))
        t.done("A43")
    }

    /** V5: the messages not read yet are counted on the messenger's tile - the bar hides its sign while Mate Navi is in front. */
    @Test fun unreadCountOnTheMessengerTileWhileNaviIsInFront() {
        val car = rule.showCar { unseen = 3 }
        car.lacks("Messenger")
        car.task().bereiche()
        rule.onNode(hasText("Messenger") and hasContentDescription("3 ungelesen")).assertIsDisplayed()
    }

    /** A28: Anna's message read aloud - the person, then "Vorlesen"; looking at them is having seen them. */
    @Test fun a28ReadMessageAloud() {
        val car = rule.showCar { unseen = 2 }
        val t = car.task()
        t.bereiche()
        t.tap("Messenger")
        t.tap("Anna")
        t.tap("Vorlesen")
        assertEquals(listOf("read Anna"), Sample.heard)
        assertEquals(0, car.state.unseen)
        t.done("A28")
    }

    /**
     * A29: the answer to Anna - "Antworten" is there after three taps; it opens the card that listens to the microphone,
     * which a JVM test cannot play (it and "Senden" are counted, not tapped).
     */
    @Test fun a29AnswerMessage() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Messenger")
        t.tap("Anna")
        rule.onNode(hasText("Antworten")).assertIsDisplayed()
        t.done("A29", notRun = 2)
    }

    /** A42: "Fehler markieren" in the switcher (its card listens to the microphone: counted, not tapped). */
    @Test fun a42MarkFault() {
        rule.showCar()
        val t = Taps(rule)
        t.bereiche()
        rule.onNode(hasText("Fehler markieren")).assertIsDisplayed()
        t.done("A42", notRun = 2)
    }

    /** A33: a phone app of the tablet from the overview, parked. */
    @Test fun a33PhoneApp() {
        val car = rule.showCar { parkedForFilms = true }
        val t = car.task()
        t.bereiche()
        t.tap("Apps")
        t.tap("Blitzer.de")
        car.shows(shownApp("Blitzer.de"))
        t.done("A33")
    }

    /** A46: the notifications from the overview, Anna's message among them. */
    @Test fun a46Notifications() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Apps")
        t.tap("Benachrichtigungen")
        assertEquals(CarScreen.App(net.prototux.aare.host.CarRuntime.NOTIFICATIONS_ID), car.state.screen)
        rule.onAllNodesWithText("Anna").onFirst().assertIsDisplayed()
        t.done("A46")
    }
}
