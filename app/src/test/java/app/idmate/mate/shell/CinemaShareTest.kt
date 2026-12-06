// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** System L-142: the cinema's field takes a quarter, a third or half of the width - never more, never less. */
class CinemaShareTest {
    @Test fun `the share is the nearest step`() {
        assertEquals(0.25f, cinemaShare(0.05f), 1e-6f)
        assertEquals(0.25f, cinemaShare(0.28f), 1e-6f)
        assertEquals(1f / 3, cinemaShare(0.36f), 1e-6f)
        assertEquals(0.5f, cinemaShare(0.45f), 1e-6f)
        assertEquals(2f / 3, cinemaShare(0.9f), 1e-6f)
    }

    @Test fun `the room kept free is the field and the gap`() {
        assertEquals((1280.dp - SplitGap) * 0.5f + SplitGap, cinemaRoom(1280.dp, 0.5f))
    }

    /** System I-179: the app's display in the field has the video's shape, as large as the screen lets it be. */
    @Test fun thePictureInTheFieldIsSixteenToNine() {
        val (w, h) = cinemaPicture(androidx.compose.ui.unit.Dp(2100f), androidx.compose.ui.unit.Dp(900f))
        assertEquals(1600f, w.value, 0.01f); assertEquals(900f, h.value, 0.01f)
        val (w2, h2) = cinemaPicture(androidx.compose.ui.unit.Dp(1280f), androidx.compose.ui.unit.Dp(800f))
        assertEquals(1280f, w2.value, 0.01f); assertEquals(720f, h2.value, 0.01f)
    }
}
