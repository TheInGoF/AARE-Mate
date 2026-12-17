// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.sound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** System L-106: podcasts apart from audio books, and what each kind does under a prompt. */
@RunWith(RobolectricTestRunner::class)
class PromptKindTest {
    @Test
    fun podcastAppsApartFromAudioBooks() {
        assertEquals(CarSound.Kind.PODCAST, CarSound.kindOfName("au.com.shiftyjelly.pocketcasts"))
        assertEquals(CarSound.Kind.PODCAST, CarSound.kindOfName("de.danoeh.antennapod"))
        assertEquals(CarSound.Kind.PODCAST, CarSound.kindOfName("Podimo"))
        assertEquals(CarSound.Kind.BOOK, CarSound.kindOfName("com.audible.application"))
        assertEquals(CarSound.Kind.BOOK, CarSound.kindOfName("com.audiobookshelf.app"))
        assertEquals(CarSound.Kind.BOOK, CarSound.kindOfName("Hörbücher"))
        assertNull(CarSound.kindOfName("com.spotify.music"))
    }

    @Test
    fun musicLoweredTalkPausedUnlessChosen() {
        val s = net.prototux.aare.Settings(RuntimeEnvironment.getApplication())
        assertFalse(s.promptPauses(CarSound.Kind.MUSIC))
        assertTrue(s.promptPauses(CarSound.Kind.PODCAST))
        assertTrue(s.promptPauses(CarSound.Kind.BOOK))
        assertEquals(20, s.promptDuckPercent)
        s.setPromptPauses(CarSound.Kind.PODCAST, false)
        assertFalse(s.promptPauses(CarSound.Kind.PODCAST))
        s.promptDuckPercent = 80
        assertEquals(60, s.promptDuckPercent)
    }

    @Test
    fun podcastHasItsOwnDefaultAndKeepsExplicitChoices() {
        val c = RuntimeEnvironment.getApplication()
        val podcast = CarSound.Kind.PODCAST
        assertEquals("book", CarSound.presetKey(c, CarSound.Kind.BOOK))
        assertEquals("podcast", CarSound.presetKey(c, podcast))
        CarSound.setPreset(c, CarSound.Kind.BOOK, "bass")
        assertEquals("podcast", CarSound.presetKey(c, podcast))
        CarSound.setPreset(c, podcast, "book")
        assertEquals("book", CarSound.presetKey(c, podcast))
        val key = CarSound.saveOwn(c, "Test", FloatArray(10) { -2.5f })
        CarSound.setPreset(c, podcast, key)
        CarSound.follow(c, "example.music")
        CarSound.follow(c, "example.podcast")
        assertEquals(key, CarSound.presetKey(c, podcast))
        assertEquals(-2.5f, CarEq.gains[7], 0f)
        assertEquals("bass", CarSound.presetKey(c, CarSound.Kind.BOOK))
    }
}
