// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import kotlinx.coroutines.flow.MutableStateFlow
import net.prototux.aare.media.DefaultMediaHub
import net.prototux.aare.media.NowPlayingView
import net.prototux.aare.media.PlaybackInfo
import net.prototux.aare.media.PlaybackSource
import net.prototux.aare.media.QueueEntry
import net.prototux.aare.media.SourceState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The music player in a quarter of the car's screen through a change of title (System I-199): the title alone, its length
 * known, the cover loaded, a long title - the cover keeps its size. Written to app/build/preview/. Not a check - run on purpose:
 *   scripts/build.sh :app:testDebugUnitTest --tests '*PlayerPreview*' -Ppreview
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class PlayerPreview {
    @get:Rule val rule = createComposeRule()

    private class Still(override val state: MutableStateFlow<SourceState>) : PlaybackSource {
        override val key = "still"
        override val packageName = "com.example.music"
        override val isConnection = true
        override fun playPause() {}
        override fun pause() {}
        override fun next() {}
        override fun previous() {}
        override fun seekTo(positionMs: Long) {}
        override fun skipTo(entry: QueueEntry) {}
    }

    @Test fun quarterThroughAChange() { if (System.getProperty("preview") == null) return
        shoot("i199-player-viertel", null) { hub, s -> NowPlayingView(hub, Still(MutableStateFlow(s)), s) {} }
    }

    /** With the five stars, as at every title of Mate's own music. */
    @Test fun quarterWithStars() { if (System.getProperty("preview") == null) return
        shoot("i199-player-viertel-sterne", 7) { hub, s -> NowPlayingView(hub, Still(MutableStateFlow(s)), s, rate = {}) {} }
    }

    private fun shoot(name: String, stars: Int?, player: @Composable (DefaultMediaHub, SourceState) -> Unit) {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Mate.init(context)
        val hub = DefaultMediaHub(context, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main))
        val cover = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).also { b ->
            val c = android.graphics.Canvas(b)
            c.drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 512f, 512f, 0xFFE4572E.toInt(), 0xFF2E86AB.toInt(), android.graphics.Shader.TileMode.CLAMP) })
            c.drawCircle(256f, 256f, 120f, android.graphics.Paint().apply { color = 0xFFF6F7EB.toInt() })
        }
        fun state(title: String, art: Bitmap?, ms: Long) = SourceState(
            info = PlaybackInfo("com.example.music", title, "The Clash", "Combat Rock", art, false, if (ms > 0) 42_000 else 0, ms, 0),
            showPause = true, canPrevious = true, canNext = true, canSeek = ms > 0, halfStars = stars)
        val steps = listOf(state("Rock the Casbah", null, 0), state("Rock the Casbah", null, 222_000), state("Rock the Casbah", cover, 222_000),
            state("Should I Stay or Should I Go (Remastered)", cover, 190_000))
        rule.shootCar(name) {
            CompositionLocalProvider(LocalDensity provides carDensity(1f)) {
                Row(Modifier.padding(top = 150.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in steps) Surface(Modifier.size(411.dp, 515.dp), color = MaterialTheme.colorScheme.background) { player(hub, s) }
                }
            }
        }
    }
}
