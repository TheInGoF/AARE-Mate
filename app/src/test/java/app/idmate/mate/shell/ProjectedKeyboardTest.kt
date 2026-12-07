// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onAllNodesWithText
import app.idmate.mate.carlink.ProjectedInput
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * System I-186 (random review 07.12.2026): the keyboard for a projected app (Maps' search) rests while driving as the
 * music's and Mate Navi's - dimmed and still there, taps caught, the count below; before, a text took its place and the
 * taps went through to the app behind it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class ProjectedKeyboardTest {
    @get:Rule val rule = createComposeRule()

    @After fun clear() { ProjectedInput.close(); ProjectedInput.text = "" }

    @Test fun restingWhileDriving() {
        ProjectedInput.request("Suchen")
        rule.mainClock.autoAdvance = false
        rule.setContent { MaterialTheme { ProjectedKeyboard(driving = true, modifier = Modifier.fillMaxWidth(0.62f)) } }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("Q").performClick()
        fun shows(what: String) = rule.onAllNodesWithText(what, substring = true).fetchSemanticsNodes().isNotEmpty()
        fun until(what: String, gone: Boolean = false): Boolean {
            repeat(60) { rule.mainClock.advanceTimeBy(250); if (shows(what) != gone) return true }
            return false
        }
        assertTrue("the seconds of the burst below", until("4 s"))
        assertEquals("q", ProjectedInput.text)
        // the burst ends: the keyboard rests, still there, and takes the taps
        assertTrue("rests", until("Pause"))
        rule.onNodeWithText("W").assertIsDisplayed()
        rule.onNodeWithText("W").performClick()
        rule.mainClock.advanceTimeBy(100)
        assertEquals("a tap on the resting keyboard does nothing", "q", ProjectedInput.text)
        // rested: typing again
        assertTrue("rested", until("Pause", gone = true))
        rule.onNodeWithText("W").performClick()
        rule.mainClock.advanceTimeBy(100)
        assertEquals("qw", ProjectedInput.text)
        rule.mainClock.autoAdvance = true
    }
}
