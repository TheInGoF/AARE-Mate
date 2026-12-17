// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.music

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OfflinePlaylistTest {
    private fun song(id: Int) = """{"ratingKey":"$id","Media":[{"Part":[{"key":"file$id"}]}]}"""
    private fun page(rows: List<String>, at: Int, total: Int) =
        """{"MediaContainer":{"offset":$at,"totalSize":$total,"size":${rows.size},"Metadata":[${rows.joinToString()}]}}"""

    @Test fun nonPlayableRowDoesNotHideTheFollowingPage() {
        val offsets = mutableListOf<Int>()
        val first = (1..499).map { song(it) } + """{"ratingKey":"500"}"""
        val result = Offline.readPlaylist(501) { at, _ ->
            offsets += at
            if (at == 0) page(first, at, 501) else page(listOf(song(501)), at, 501)
        }
        assertEquals(listOf(0, 500), offsets)
        assertEquals(500, result.size)
        assertEquals("501", result.last().key)
    }

    @Test fun earlyEndCannotReplaceTheOfflineList() {
        assertThrows(IOException::class.java) {
            Offline.readPlaylist(3) { at, _ ->
                page(if (at == 0) listOf(song(1)) else emptyList(), at, 3)
            }
        }
        assertTrue(Offline.readPlaylist(0) { _, _ -> page(emptyList(), 0, 0) }.isEmpty())
    }

    @Test fun smallerServerPagesUseTheirActualOffset() {
        val songs = Offline.readPlaylist(0) { at, _ -> page(listOf(song(at + 1)), at, 3) }
        assertEquals(listOf("1", "2", "3"), songs.map { it.key })
    }
}
