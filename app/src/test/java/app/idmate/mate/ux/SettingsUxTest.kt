// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import app.idmate.mate.sound.CarSound
import app.idmate.mate.theme.Mate
import app.idmate.mate.update.AppUpdateDaily
import app.idmate.mate.update.AppUpdater
import net.prototux.aare.Settings
import org.junit.After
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
 * System L-147 V1 and V4: the car's settings and Mate EQ as tiles of their own in "Bereiche" - every setting in the car
 * three taps away - and a new version of Mate found by itself, its row at the top of the settings.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class SettingsUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context

    @Before fun reset() { context = uxReset() }
    @After fun colours() { Mate.pick(null) }

    /** A36: a preset for what plays now, from the tile "Klang". */
    @Test fun a36SoundPreset() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Klang")
        car.shows("Mate EQ")
        t.tap("Rock")
        assertEquals("rock", CarSound.presetKey(context, CarSound.kindNow(context)))
        t.done("A36")
    }

    /** A37: a preset for audio books, while music plays. */
    @Test fun a37PresetForAudioBooks() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Klang")
        // the kind "Hörbuch" beside "Podcast" at the bottom - not the preset of that name in the row at the top
        val kind = hasText("Hörbuch") and hasAnySibling(hasText("Podcast"))
        t.scrollTo(kind, "Art Hörbuch")
        t.tap(rule.onNode(kind), "Hörbuch")
        t.scrollTo(hasText("Jazz"), "Jazz")
        t.tap("Jazz")
        assertEquals("jazz", CarSound.presetKey(context, CarSound.Kind.BOOK))
        t.done("A37")
    }

    /** A38: the passenger mode, from the tile "Einstellungen". */
    @Test fun a38PassengerMode() {
        val car = rule.showCar()
        val before = Settings(context).ignoreDriving
        val t = car.task()
        t.bereiche()
        t.tap("Einstellungen")
        t.scrollTo(hasText("Beifahrermodus"), "Beifahrermodus")
        t.tap("Beifahrermodus")
        assertEquals(!before, Settings(context).ignoreDriving)
        t.done("A38")
    }

    /** A39: the colours (day, night, by the sun). */
    @Test fun a39Colours() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Einstellungen")
        t.tap("Dunkel")
        assertEquals(Settings.THEME_DARK, Settings(context).carTheme)
        t.done("A39")
    }

    /** A40: the contrast colour, a tap on its slider. */
    @Test fun a40AccentColour() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Einstellungen")
        t.scrollTo(hasTestTag("accent-slider"), "Kontrastfarbe")
        t.touch(rule.onNode(hasTestTag("accent-slider")), "Regler") { click(Offset(width * 0.25f, height / 2f)) }
        assertTrue("picked: ${Settings(context).mateAccent}", Settings(context).mateAccent.startsWith("hue:"))
        t.done("A40")
    }

    /**
     * A41 (V4): Mate looked for a new version by itself (parked, mobile internet); the tile shows a dot, the row stands at
     * the top of the settings - no scrolling - and one tap there downloads it.
     */
    @Test fun a41NewVersionInThreeTaps() {
        val releases = FakeReleases("99.0.0")
        AppUpdater.testHttp = releases.client
        AppUpdateDaily.network = { false to true }
        rule.showCar()
        rule.waitUntil(5_000) { AppUpdater.state.value is AppUpdater.State.Available }
        val t = Taps(rule)
        t.bereiche()
        rule.onNode(hasText("Einstellungen") and hasContentDescription("Neue Version")).assertIsDisplayed()
        t.tap("Einstellungen")
        rule.onNode(hasText("Herunterladen und installieren")).assertIsDisplayed()
        rule.onNode(hasText("Version 99.0.0", substring = true)).assertIsDisplayed()
        t.tap("Herunterladen und installieren")
        rule.waitUntil(5_000) { releases.downloaded }
        t.done("A41")
    }

    /** V4: nothing new - no dot, and the row stays at the end of the settings, where it was. */
    @Test fun noDotWithoutANewVersion() {
        AppUpdater.testHttp = FakeReleases("0.0.0").client
        AppUpdateDaily.network = { false to true }
        rule.showCar()
        rule.waitUntil(5_000) { AppUpdater.state.value is AppUpdater.State.Current }
        val t = Taps(rule)
        t.bereiche()
        assertEquals(0, rule.onAllNodes(hasContentDescription("Neue Version")).fetchSemanticsNodes().size)
        t.tap("Einstellungen")
        val colours = rule.onNode(hasText("Farben")).fetchSemanticsNode().boundsInRoot.top
        rule.onAllNodes(hasTestTag("app-update")).fetchSemanticsNodes().forEach { row ->
            assertTrue("the row stays below the look's settings", row.boundsInRoot.top > colours)
        }
    }
}
