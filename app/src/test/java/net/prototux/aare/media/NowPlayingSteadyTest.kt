// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.media

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.theme.Mate
import kotlinx.coroutines.flow.MutableStateFlow
import net.prototux.aare.ui.theme.CarTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * System I-199 (23.12.2026: "dann lädt immer das Cover des Bildes kurz und dann springt das Cover in klein"): at a change
 * of the title the cover, the length and the stars come one after the other - the cover keeps its place and size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class NowPlayingSteadyTest {
    @get:Rule val rule = createComposeRule()

    private class Fake : PlaybackSource {
        override val key = "fake"
        // Mate's own music: stars at every title
        override val packageName = net.prototux.aare.BuildConfig.APPLICATION_ID
        override val isConnection = true
        override val state = MutableStateFlow(SourceState())
        override fun playPause() {}
        override fun pause() {}
        override fun next() {}
        override fun previous() {}
        override fun seekTo(positionMs: Long) {}
        override fun skipTo(entry: QueueEntry) {}
    }

    private fun info(title: String, art: Bitmap?, durationMs: Long, album: String = "Combat Rock") =
        PlaybackInfo("com.example.music", title, "The Clash", album, art, false, 0, durationMs, 0)

    /** The steps of a change of title, as they come from the player: the title, then the length and the stars, then the cover. */
    private val steps: List<SourceState> by lazy {
        val cover = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val base = SourceState(showPause = true, canPrevious = true, canNext = true)
        listOf(
            base.copy(info = info("Rock the Casbah", null, 0, album = "")),
            base.copy(info = info("Rock the Casbah", null, 0)),
            base.copy(info = info("Rock the Casbah", null, 190_000), canSeek = true),
            base.copy(info = info("Rock the Casbah", null, 190_000), canSeek = true, halfStars = 8),
            base.copy(info = info("Rock the Casbah", cover, 190_000), canSeek = true, halfStars = 8),
            base.copy(info = info("Should I Stay or Should I Go (Remastered 2012, live)", cover, 190_000), canSeek = true, halfStars = 8),
        )
    }

    private fun bounds(width: Dp, height: Dp, stars: Boolean): List<String> {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        Mate.init(context)
        val hub = DefaultMediaHub(context, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main))
        val source = Fake()
        var state by mutableStateOf(steps.first())
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                CarTheme(night = true) { Box(Modifier.size(width, height)) { NowPlayingView(hub, source, state, rate = if (stars) ({}) else null) {} } }
            }
        }
        return steps.map { s ->
            state = s
            rule.waitForIdle()
            rule.onNodeWithTag(COVER_TAG).getBoundsInRoot().let { "%.0f x %.0f at %.0f, %.0f".format(java.util.Locale.ROOT, (it.right - it.left).value, (it.bottom - it.top).value, it.left.value, it.top.value) }
        }
    }

    private fun steady(width: Dp, height: Dp, stars: Boolean = true) {
        val b = bounds(width, height, stars)
        println("cover in ${width.value.toInt()} x ${height.value.toInt()}${if (stars) " with stars" else ""}: $b")
        assertEquals("the cover keeps its size and place", 1, b.toSet().size)
    }

    /** The player's room in a quarter of the car's screen (1920 x 837 px, above the controls and below its title bar). */
    @Test fun quarterOfTheScreen() = steady(420.dp, 515.dp)
    @Test fun quarterWithoutStars() = steady(420.dp, 515.dp, stars = false)
    @Test fun thirdOfTheScreen() = steady(559.dp, 515.dp)
    @Test fun wholeScreen() = steady(1678.dp, 515.dp)
    @Test fun tallScreen() = steady(480.dp, 900.dp)
}
