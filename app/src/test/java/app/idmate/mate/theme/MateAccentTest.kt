// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MateAccentTest {
    private val ground = 0x0D1117      // mate_bg
    private val ink = 0x0E1B2C         // mate_on_accent

    @Test
    fun everyChoiceStandsOutOnTheScreenAndCarriesDarkWriting() {
        for (i in 0..1000) {
            val c = MateAccent.at(i / 1000.0)
            assertTrue("place $i on the ground", MateAccent.contrast(c, ground) >= MateAccent.MIN_CONTRAST)
            assertTrue("place $i carries writing", MateAccent.contrast(c, MateAccent.on(c)) >= 3.9)
        }
    }

    @Test
    fun aFullRedAndAFullGreenStayAndOnlyWhatIsTooDarkIsLifted() {
        assertEquals(0xFF0000, MateAccent.fit(0xFF0000))
        assertEquals(0x00FF00, MateAccent.fit(0x00FF00))
        assertEquals(0x1DE9B6, MateAccent.fit(0x1DE9B6))
        val blue = MateAccent.fit(0x0000FF)
        assertTrue("blue is lifted, and stays a blue", blue != 0x0000FF && (blue and 0xFF) == 0xFF && (blue shr 16 and 0xFF) < 0x80)
        for (dark in listOf(0x000000, 0x00008B, 0x4B0082, 0x8B0000, 0x003300)) {
            assertTrue(MateAccent.contrast(MateAccent.fit(dark), ground) >= MateAccent.MIN_CONTRAST)
        }
    }

    @Test
    fun aLogoTurnsWhereItIsTealAndNowhereElse() {
        assertEquals(0xFF0000, MateAccent.tint(0x1DE9B6, 0xFF0000))
        assertEquals(0x0E1B2C, MateAccent.tint(0x0E1B2C, 0xFF0000))      // the ink
        assertEquals(0xE8EEF7, MateAccent.tint(0xE8EEF7, 0xFF0000))      // the light writing
        assertEquals(0x3F5F8F, MateAccent.tint(0x3F5F8F, 0xFF0000))      // another app's blue
        val edge = MateAccent.tint(0x158A75, 0xFF0000)                    // teal towards the dark at an edge
        assertTrue("a darker red", (edge shr 16 and 0xFF) in 0x70..0xB0 && edge and 0xFFFF == 0)
    }

    @Test
    fun aLiftedColourKeepsItsHue() {
        val blue = MateAccent.fit(0x2F7BFF)
        assertTrue("blue stays the strongest part", (blue and 0xFF) > (blue shr 16 and 0xFF) && (blue and 0xFF) >= (blue shr 8 and 0xFF))
    }

    @Test
    fun mateOwnColourAndAnUnknownKeyReplaceNothing() {
        assertNull(MateAccent.of(MateAccent.DEFAULT))
        assertNull(MateAccent.of(null))
        assertNull(MateAccent.of("gone"))
        assertNull(MateAccent.of("hue:x"))
        assertEquals(0xFF0000, MateAccent.of("hue:0"))
        assertEquals(0xFFFFFF, MateAccent.of(MateAccent.WHITE))
    }

    @Test
    fun onALightScreenTheColourIsDarkEnoughForWhite() {
        for (i in 0..100) assertTrue("place $i", MateAccent.contrast(MateAccent.deep(MateAccent.at(i / 100.0)), 0xFFFFFF) >= 4.5)
    }

    @Test
    fun theSliderIsWhiteAtTheLeftThenTheRainbowAndAKeyFindsItsPlaceAgain() {
        assertEquals(MateAccent.WHITE, MateAccent.keyAt(0.0))
        assertEquals("hue:0", MateAccent.keyAt(MateAccent.WHITE_PART))
        assertEquals("hue:359", MateAccent.keyAt(1.0))
        assertEquals(0x00FF00, MateAccent.hue(120))
        assertEquals(0x0000FF, MateAccent.hue(240))
        for (deg in listOf(0, 30, 120, 165, 240, 300, 359)) assertEquals("hue:$deg", MateAccent.keyAt(MateAccent.position("hue:$deg") + 1e-9))
    }

    /** Navi I-102: whatever is picked, what stands on its dark step reads there; a colour that already does stays. */
    @Test
    fun writingOnTheDarkStepOfEveryChoiceReads() {
        val white = 0xE6EDF3
        for (i in 0..1000) {
            val c = MateAccent.at(i / 1000.0)
            val box = MateAccent.container(c, ground)
            assertTrue("place $i", MateAccent.contrast(MateAccent.onContainer(c, box, white), box) >= MateAccent.CONTAINER_CONTRAST)
            val day = MateAccent.container(c, 0xFFFFFF)
            assertTrue("place $i by day", MateAccent.contrast(MateAccent.onContainer(MateAccent.deep(c), day, 0x0D1117), day) >= MateAccent.CONTAINER_CONTRAST)
        }
        val teal = 0x1DE9B6
        assertEquals(teal, MateAccent.onContainer(teal, MateAccent.container(teal, ground), white))
        val red = 0xFF0000
        assertTrue(MateAccent.onContainer(red, MateAccent.container(red, ground), white) != red)
    }
}
