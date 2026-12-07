// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.host.templates

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * System I-186 (random review 07.12.2026): a long text in a narrow field shows its end, where the caret is - before, it
 * was wrapped and the field showed the start, so what was typed or deleted last was not seen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1920dp-h1080dp-mdpi")
class CarTextFieldTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theEndOfALongTextIsSeen() {
        val url = "https://www.example.org/ein/sehr/langer/pfad/zur/seite?mit=vielen&parametern=ENDE"
        rule.setContent { MaterialTheme { CarTextField(url, "Adresse", editing = true, onFocus = {}, onClear = {}, modifier = Modifier.width(420.dp)) } }
        rule.waitForIdle()
        val field = rule.onNodeWithText(url).fetchSemanticsNode().boundsInRoot   // the field (clickable, its texts merged)
        val text = rule.onNodeWithText(url, useUnmergedTree = true).fetchSemanticsNode()
        val left = text.positionInRoot.x
        val right = left + text.size.width
        assertTrue("its start cut off: $left < ${field.left}", left < field.left)
        assertTrue("its end inside the field: $right <= ${field.right}", right <= field.right)
    }

    @Test fun aShortTextFromItsStart() {
        rule.setContent { MaterialTheme { CarTextField("Kino", "Suche", editing = true, onFocus = {}, onClear = {}, modifier = Modifier.width(420.dp)) } }
        rule.waitForIdle()
        val field = rule.onNodeWithText("Kino").fetchSemanticsNode().boundsInRoot
        val left = rule.onNodeWithText("Kino", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
        assertTrue("at the start: $left", left > field.left && left < field.left + 120f)
    }
}
