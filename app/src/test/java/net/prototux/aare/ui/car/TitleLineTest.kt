// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.ui.car

import org.junit.Assert.assertEquals
import org.junit.Test

/** System I-156 ("Interpret, Titel und danach der Albumname, leicht ausgegraut"): what the strip under the bar names. */
class TitleLineTest {
    private fun np(title: String, subtitle: String, artist: String = "", album: String = "") =
        NowPlaying("m", title, subtitle, null, true, 0, 0, 0, artist, album)

    @Test fun artistTitleThenAlbum() {
        val t = TitleLine.of(np("Achterbahn", "", "Die Toten Hosen", "Auf dem Kreuzzug ins Glück – 125 Jahre Die Toten Hosen"))!!
        assertEquals("Die Toten Hosen · Achterbahn", t.main)
        assertEquals("Auf dem Kreuzzug ins Glück – 125 Jahre Die Toten Hosen", t.album)
    }

    @Test fun noAlbumNoneDimmed() {
        val t = TitleLine.of(np("Achterbahn", "", "Die Toten Hosen"))!!
        assertEquals("Die Toten Hosen · Achterbahn", t.main)
        assertEquals(null, t.album)
    }

    @Test fun aSingleNamedAsItsTitleOnce() {
        assertEquals(null, TitleLine.of(np("Achterbahn", "", "Die Toten Hosen", "Achterbahn"))!!.album)
    }

    @Test fun aPlayerWithoutArtistApartAsBefore() {
        assertEquals("Folge 12 · Hörbuch", TitleLine.of(np("Hörbuch", "Folge 12"))!!.main)
        assertEquals(null, TitleLine.of(np("", "")))
    }
}
