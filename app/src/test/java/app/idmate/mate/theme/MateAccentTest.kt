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
            assertTrue("place $i on the ground", MateAccent.contrast(c, ground) >= 8.0)
            assertTrue("place $i under dark writing", MateAccent.contrast(c, ink) >= 7.0)
        }
    }

    @Test
    fun aDarkColourIsLiftedAndABrightOneStays() {
        assertEquals(0x1DE9B6, MateAccent.fit(0x1DE9B6))
        assertEquals(0xFFE600, MateAccent.fit(0xFFE600))
        for (dark in listOf(0x000000, 0x00008B, 0x4B0082, 0x8B0000, 0x003300)) {
            assertTrue(MateAccent.luminance(MateAccent.fit(dark)) >= MateAccent.MIN_LUMINANCE)
        }
    }

    @Test
    fun aLiftedColourKeepsItsHue() {
        val blue = MateAccent.fit(0x2F7BFF)
        assertTrue("blue stays the strongest part", (blue and 0xFF) > (blue shr 16 and 0xFF) && (blue and 0xFF) >= (blue shr 8 and 0xFF))
        val red = MateAccent.fit(0xFF2D2D)
        assertTrue("red stays the strongest part", (red shr 16 and 0xFF) > (red and 0xFF))
    }

    @Test
    fun mateOwnColourAndAnUnknownKeyReplaceNothing() {
        assertNull(MateAccent.of(MateAccent.DEFAULT))
        assertNull(MateAccent.of(null))
        assertNull(MateAccent.of("gone"))
        assertNull(MateAccent.of("hue:x"))
        assertEquals(MateAccent.fit(0xFF0000), MateAccent.of("hue:0"))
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
}
