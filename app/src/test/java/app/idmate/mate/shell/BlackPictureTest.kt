// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** System L-155: a protected film is told from a dark scene. */
class BlackPictureTest {
    private fun BlackPicture.looks(n: Int, black: Boolean, sounds: Boolean = true): Boolean { repeat(n) { look(black, sounds) }; return protected }

    @Test fun blackForAWhileWithSound() {
        val p = BlackPicture()
        assertFalse("a dark scene", p.looks(4, black = true)); assertFalse(p.looks(1, black = false))
        assertFalse(p.looks(4, black = true)); assertTrue(p.looks(1, black = true))
        assertTrue("the app's controls for a moment", p.looks(3, black = false)); assertTrue(p.looks(1, black = true))
        assertFalse("seen again: another film, the app's menu", p.looks(4, black = false))
    }

    /** Paused or still loading: black without a sound says nothing. */
    @Test fun blackWithoutSound() = assertFalse(BlackPicture().looks(60, black = true, sounds = false))

    @Test fun onePixelOfLightIsAPicture() {
        val all = IntArray(48 * 27) { 0xFF000000.toInt() }
        assertTrue(BlackPicture.black(all)); all[500] = 0xFF303030.toInt(); assertFalse(BlackPicture.black(all))
        assertTrue("black as a video has it", BlackPicture.black(IntArray(10) { 0xFF040404.toInt() }))
    }
}
