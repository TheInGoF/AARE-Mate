// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.idmate.mate.shell.Partners
import app.idmate.mate.theme.Mate
import net.prototux.aare.ui.car.CarNotice
import net.prototux.aare.ui.car.CarUiState
import net.prototux.aare.ui.theme.CarTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The message area on the small screens of other head units (800x480, 1024x600 at 160 dpi, Mate's factor 1.3). Only with -Ppreview. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class MessagesPreview {
    @get:Rule val rule = createComposeRule()

    /** I-192: one person chosen, its three keys side by side - no word cut off unseen. */
    @Test fun messagesSmallScreens() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val now = System.currentTimeMillis()
        fun state() = CarUiState().apply {
            // as the notification listener makes them: read aloud and mark read, and the answer
            history.add(CarNotice("a", "Anna", "geheim", null, actions = listOf("Vorlesen" to {}, "Als gelesen markieren" to {}),
                timeMs = now - 3 * 60_000, message = true, reply = { true }))
            history.add(CarNotice("b", "Familie · Ben", "geheim", null, timeMs = now - 40 * 60_000, message = true))
        }
        val small = state()
        val mid = state()
        rule.setContent {
            CarTheme(night = Mate.night) {
                Box(Modifier.size(1920.dp, 1080.dp).background(if (Mate.night) Color(0xFF101418) else Color(0xFFDDE6DA))) {
                    Row(Modifier.padding(40.dp), horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(800.dp, 480.dp).background(Mate.cardSolid)) {
                            CompositionLocalProvider(LocalDensity provides Density(1.3f, 1f)) { Partners(small) }
                        }
                        Box(Modifier.size(1024.dp, 600.dp).background(Mate.cardSolid)) {
                            CompositionLocalProvider(LocalDensity provides Density(1.3f, 1f)) { Partners(mid) }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onAllNodesWithText("Anna").apply { for (i in 0 until fetchSemanticsNodes().size) get(i).performClick() }
        rule.savePicture("i192-nachrichten-klein")
    }
}
