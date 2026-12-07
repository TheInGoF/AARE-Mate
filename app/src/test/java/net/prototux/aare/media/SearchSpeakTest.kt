// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.media

import android.content.ComponentName
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import net.prototux.aare.ui.theme.LocalDriverOnRight
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** System I-186 (random review 07.12.2026): the music's search - speaking offered while driving, the keys on the driver's side. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class SearchSpeakTest {
    @get:Rule val rule = createComposeRule()
    private val scope = MainScope()

    @After fun end() { scope.cancel(); MediaControls.hosted = false }

    private fun ui(): MediaUi {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = MediaApp("com.spotify.music", ComponentName("com.spotify.music", "x.MediaService"), "Spotify", null)
        return MediaUi(MediaConnection(context, scope, app, ArtLoader(context)), scope)
    }

    /** Driving without the shell's buttons: no keyboard, but the key to speak (allowed) - no dead end. */
    @Test fun speakingOfferedWhileDriving() {
        MediaControls.hosted = false
        rule.setContent { MaterialTheme { SearchView(ui(), driving = true) } }
        rule.onNodeWithText("Suche ist beim Parken verfügbar").assertIsDisplayed()
        rule.onNodeWithText("Per Sprache suchen").assertIsDisplayed()
        assertEquals("no keyboard", 0, rule.onAllNodes(androidx.compose.ui.test.hasText("q")).fetchSemanticsNodes().size)
    }

    /** Left-hand drive: the keyboard on the left; a right-hand drive: on the right. */
    @Test fun theKeysOnTheLeft() {
        rule.setContent { MaterialTheme { Box(Modifier.fillMaxSize()) { SearchView(ui(), driving = false) } } }
        val q = rule.onNodeWithText("q").fetchSemanticsNode().boundsInRoot
        assertTrue("left: ${q.left}", q.left < 200f)
    }

    @Test fun theKeysOnTheRight() {
        rule.setContent {
            MaterialTheme { CompositionLocalProvider(LocalDriverOnRight provides true) { Box(Modifier.fillMaxSize()) { SearchView(ui(), driving = false) } } }
        }
        val q = rule.onNodeWithText("q").fetchSemanticsNode().boundsInRoot
        assertTrue("right: ${q.left}", q.left > 1920f * 0.38f)
    }
}
