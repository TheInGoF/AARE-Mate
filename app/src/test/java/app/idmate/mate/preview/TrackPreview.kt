// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import app.idmate.mate.shell.ProtectedHint
import app.idmate.mate.theme.Mate
import app.idmate.mate.track.TrackContent
import app.idmate.mate.track.TrackSample
import app.idmate.mate.track.TrackView
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** System L-156: pictures of Track, and of the hint on a protected film (L-155). Written to app/build/preview/, only with -Ppreview. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class TrackPreview {
    @get:Rule val rule = createComposeRule()
    @Before fun colours() = Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())

    private fun track(name: String, view: TrackView, drag: Boolean = false, width: Float = 1f) {
        if (System.getProperty("preview") == null) return
        rule.shootCar(name) {
            CompositionLocalProvider(LocalDensity provides carDensity(1f)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(width).background(Mate.cardSolid).padding(top = 107.dp, bottom = 106.dp)) {
                    TrackContent(view, view.now, 2450, 0, Modifier, {}, {}, {}, {}, startWithDrag = drag)
                }
            }
        }
    }

    @Test fun laps() = track("track-runden", TrackSample.view())
    @Test fun drag() = track("track-drag", TrackSample.view().copy(powerKw = 231.0), drag = true)
    @Test fun before() = track("track-start", TrackView())
    @Test fun half() = track("track-halb", TrackSample.view(), width = 0.5f)

    @Test fun protectedFilm() { if (System.getProperty("preview") == null) return
        rule.shootCar("kino-geschuetzt") {
            CompositionLocalProvider(LocalDensity provides carDensity(1f)) { Box(Modifier.fillMaxSize().background(Color.Black)) { ProtectedHint(false) } }
        }
    }
}
