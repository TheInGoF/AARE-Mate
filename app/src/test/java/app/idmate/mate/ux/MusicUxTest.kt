// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import net.prototux.aare.media.keptTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * System L-147 V3: music with fewer taps. The lists heard last above the audio tile are gone again (System I-198,
 * 10.12.2026: "der soll da nicht die Playlist von Mate Music anzeigen ... nur die Apps"); what stays is the tab kept.
 */
class MusicUxTest {
    /** V3: "Durchsuchen" opens the tab used last - found among the tabs by its id, none when it is gone. */
    @Test fun browseKeepsTheTab() {
        val tabs = listOf("foryou", "playlists", "artists", "albums")
        assertEquals(3, keptTab(tabs, "albums"))
        assertNull(keptTab(tabs, "genres"))
        assertNull(keptTab(tabs, null))
    }
}
