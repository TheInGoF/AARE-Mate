// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import android.content.Context
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RegionIntegrityTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val data = ByteArray(4096) { it.toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    private val region = RegionPacks.Region("demo", "Demo", null, emptyList(),
        listOf(RegionPacks.PackFile("karte", "demo/map.pmtiles", data.size.toLong(), hash)))

    @Test fun incompleteFileWithOldMarkerIsReplacedFromCompletePart() {
        val dir = RegionPacks.dir(app, region.id).apply { mkdirs() }
        val map = File(dir, "map.pmtiles")
        File(dir, "map.pmtiles.part").writeBytes(data)
        assertEquals(RegionPacks.State.PARTLY, RegionPacks.state(app, region))
        File(dir, "map.pmtiles.sha256").writeText(hash)
        map.writeBytes(data.copyOf(200))
        assertNotEquals(RegionPacks.State.CURRENT, RegionPacks.state(app, region))
        runBlocking { RegionPacks.download(app, region) { _, _ -> } }
        assertArrayEquals(data, map.readBytes())
        assertEquals(RegionPacks.State.CURRENT, RegionPacks.state(app, region))
    }
}
