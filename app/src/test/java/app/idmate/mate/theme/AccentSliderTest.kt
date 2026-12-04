// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.theme

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import net.prototux.aare.ui.theme.CarTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class AccentSliderTest {
    @get:Rule val rule = createComposeRule()

    /** System I-165: dragging the colour slider moves its choice along and keeps the colour where the finger left. */
    @Test fun theColourSliderFollowsTheFingerAndKeepsTheColour() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Mate.init(ctx)
        Mate.pick(null)
        val settings = net.prototux.aare.Settings(ctx).apply { mateAccent = app.idmate.mate.theme.MateAccent.DEFAULT }
        rule.setContent {
            CarTheme(night = true) {
                CompositionLocalProvider(LocalDensity provides Density(183f / 160f, 1f)) {
                    net.prototux.aare.ui.car.CarSettingsScreen(settings, Modifier.size(1920.dp, 837.dp))
                }
            }
        }
        val slider = rule.onNode(androidx.compose.ui.test.hasTestTag("accent-slider"))
        slider.performTouchInput {
            down(androidx.compose.ui.geometry.Offset(width * 0.5f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.7f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.85f, height / 2f))
            up()
        }
        rule.waitForIdle()
        val key = settings.mateAccent
        org.junit.Assert.assertTrue("kept: $key", key.startsWith("hue:"))
        val deg = key.substring(4).toInt()
        org.junit.Assert.assertTrue("where the finger left, not where it began: $deg", deg in 280..330)
        org.junit.Assert.assertEquals(app.idmate.mate.theme.MateAccent.of(key), Mate.accent.toArgb() and 0xFFFFFF)
        // a tap alone picks too
        slider.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.25f, height / 2f)) }
        rule.waitForIdle()
        org.junit.Assert.assertTrue("tap: ${settings.mateAccent}", settings.mateAccent.substring(4).toInt() in 40..90)
        Mate.pick(null)
    }
}
