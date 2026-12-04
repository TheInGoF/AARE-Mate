// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.media

import org.junit.Assert.assertEquals
import org.junit.Test

/** System I-167: in the split view the search with its keyboard gives way. */
class MediaLeaveTest {
    @Test
    fun theSearchGivesWayToWhatPlaysOrToTheList() {
        assertEquals(MediaView.NOW_PLAYING, MediaLeave.search(MediaView.SEARCH, playing = true))
        assertEquals(MediaView.BROWSE, MediaLeave.search(MediaView.SEARCH, playing = false))
    }

    @Test
    fun everythingElseStays() {
        for (v in listOf(MediaView.BROWSE, MediaView.NOW_PLAYING, MediaView.QUEUE)) assertEquals(v, MediaLeave.search(v, playing = true))
    }
}
