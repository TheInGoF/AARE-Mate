// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.phone

import android.net.Uri
import app.idmate.mate.core.Storage
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import org.junit.Before
import org.robolectric.Shadows.shadowOf
import android.content.Context
import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MateTransferTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val archive get() = File(app.cacheDir, "backup.zip")
    private val uri = Uri.parse("content://test/mate.zip")
    private val folder get() = File(Storage.dir(app, Storage.MAPS), "demo").apply { mkdirs() }
    private val map get() = File(folder, "demo.pmtiles")
    private val places get() = File(app.filesDir, "places.json")
    private val prefs get() = app.getSharedPreferences("trip_test", 0)
    private val data = Random(42).nextBytes(512 * 1024)
    private val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    private val oldSettings = """{"trip_test":{"title":{"t":"s","v":"old"},"distance":{"t":"i","v":4}}}"""

    @Before fun streams() {
        val resolver = shadowOf(app.contentResolver)
        resolver.registerOutputStreamSupplier(uri) { archive.outputStream() }
        resolver.registerInputStreamSupplier(uri) { archive.inputStream() }
    }

    private fun original() {
        map.writeBytes(data)
        File(folder, "demo.pmtiles.sha256").writeText(sha)
        places.writeText("[]")
        assertTrue(prefs.edit().putString("title", "original").commit())
    }

    private fun unchanged() {
        assertTrue(data.contentEquals(map.readBytes()))
        assertEquals("original", prefs.getString("title", null))
        assertEquals("[]", places.readText())
        assertFalse(folder.list()!!.any { it.startsWith(".mate-") })
    }

    private fun legacy(vararg entries: Pair<String, String>) {
        ZipOutputStream(archive.outputStream()).use { zip ->
            for ((name, value) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
        }
    }

    @Test fun roundTripWithMap() {
        original()
        places.writeText("""[{"name":"Köln"}]""")
        assertTrue(prefs.edit().putInt("distance", 4).putStringSet("list", setOf("A", "B")).commit())
        val exported = MateTransfer.export(app, uri, withMaps = true)
        assertTrue(prefs.edit().clear().commit())
        assertTrue(map.delete())
        assertTrue(places.delete())
        assertEquals(exported, MateTransfer.import(app, uri))
        assertEquals("""[{"name":"Köln"}]""", places.readText())
        assertTrue(data.contentEquals(map.readBytes()))
        assertEquals("original", prefs.getString("title", null))
        assertEquals(4, prefs.getInt("distance", 0))
        assertEquals(setOf("A", "B"), prefs.getStringSet("list", null))
    }

    @Test fun roundTripWithoutMap() {
        original()
        MateTransfer.export(app, uri)
        places.delete()
        map.writeText("local")
        MateTransfer.import(app, uri)
        assertEquals("local", map.readText())
        assertEquals("[]", places.readText())
    }

    @Test fun truncatedArchiveDoesNotChangeFilesOrPreferences() {
        original()
        prefs.edit().putString("title", "backup").commit()
        places.writeText("[1]")
        MateTransfer.export(app, uri, withMaps = true)
        RandomAccessFile(archive, "rw").use { it.setLength(it.length() / 2) }
        original()
        assertThrows(IOException::class.java) { MateTransfer.import(app, uri) }
        unchanged()
    }

    @Test fun truncatedOlderZipIsRejectedEvenAtAnEntryBoundary() {
        original()
        legacy("prefs.json" to oldSettings, "secrets.json" to "{}", "files/places.json" to "[1]")
        // The payload is still readable through ZipInputStream. The ZIP end record is missing.
        RandomAccessFile(archive, "rw").use { it.setLength(it.length() - 22) }
        assertThrows(IOException::class.java) { MateTransfer.import(app, uri) }
        unchanged()
    }

    @Test fun failedExportNotUsableAsFullBackup() {
        original()
        assertThrows(IOException::class.java) {
            MateTransfer.export(app, uri, withMaps = true, progress = { if (it >= 65536) throw IOException("stop") })
        }
        assertThrows(IOException::class.java) { MateTransfer.import(app, uri) }
        unchanged()
    }

    @Test fun unrelatedAndEmptyArchivesAreRejected() {
        original()
        legacy("notes.txt" to "test")
        assertThrows(IOException::class.java) { MateTransfer.import(app, uri) }
        legacy("prefs.json" to "{}", "secrets.json" to "{}")
        assertThrows(IOException::class.java) { MateTransfer.import(app, uri) }
        unchanged()
    }

    @Test fun olderSettingsAndPlacesStillImport() {
        legacy("prefs.json" to oldSettings, "secrets.json" to "{}", "files/places.json" to "[]")
        assertEquals(3, MateTransfer.import(app, uri))
        assertEquals(4, prefs.getInt("distance", 0))
        assertEquals("old", prefs.getString("title", null))
        assertEquals("[]", places.readText())
    }

    @Test fun mismatchedMapChecksumInOlderBackupKeepsExistingData() {
        original()
        legacy("prefs.json" to oldSettings, "secrets.json" to "{}", "files/places.json" to "[1]",
            "files/regionen/demo/demo.pmtiles" to "truncated", "files/regionen/demo/demo.pmtiles.sha256" to sha)
        assertThrows(IOException::class.java) { MateTransfer.import(app, uri) }
        unchanged()
    }

    @Test fun incompleteInventoryCannotPublishAnOtherwiseReadableZip() {
        original()
        legacy(TransferArchive.START to "", "prefs.json" to oldSettings, "files/places.json" to "[1]",
            TransferArchive.END to "{}")
        assertThrows(IOException::class.java) { MateTransfer.import(app, uri) }
        unchanged()
    }
}
