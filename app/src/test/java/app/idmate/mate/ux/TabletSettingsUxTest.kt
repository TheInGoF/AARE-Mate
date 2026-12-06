// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.theme.MateAccent
import net.prototux.aare.Settings
import net.prototux.aare.ui.CarScreenSettings
import net.prototux.aare.ui.Group
import net.prototux.aare.ui.Page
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
 * System L-147 V7: the tablet's settings where they are looked for - the log a page of its own under System, the kind of
 * car with the car, and the contrast colour and the tablet following day and night on Aussehen as well (I-183).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class TabletSettingsUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context
    private lateinit var settings: Settings

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        settings = Settings(context)
        settings.tabletFollowsNight = false
        settings.mateAccent = "red"
    }

    /** B12: "Log" is a tile of its own under System, before Erweitert - no longer at the end of Erweitert's four cards. */
    @Test fun theLogIsAPageOfItsOwn() {
        assertEquals(Group.SYSTEM, Page.LOG.group)
        assertTrue(Page.LOG.ordinal < Page.ADVANCED.ordinal)
    }

    /** B21: Aussehen on the tablet holds the contrast colour and "Tablet folgt Tag/Nacht"; both set the same keys as the car. */
    @Test fun b21ContrastAndDayNightOnTheTablet() {
        rule.setContent { MaterialTheme { Box(Modifier.padding(16.dp)) { CarScreenSettings(settings) } } }
        rule.waitForIdle()
        rule.onNode(hasText("Kontrastfarbe")).assertIsDisplayed()
        rule.onNode(hasText("Tablet folgt Tag/Nacht")).performClick()
        rule.waitForIdle()
        assertTrue(settings.tabletFollowsNight)
        rule.onNode(hasText("Mate-Türkis")).performClick()
        rule.waitForIdle()
        assertEquals(MateAccent.DEFAULT, settings.mateAccent)
        // the passenger mode moved to the page Apps, beside the cinema it frees (B15): not here twice
        assertEquals(0, rule.onAllNodes(hasText("Beifahrermodus")).fetchSemanticsNodes().size)
    }
}
