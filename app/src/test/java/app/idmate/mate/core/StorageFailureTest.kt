// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import android.content.Context
import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StorageFailureTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val dest get() = File(app.cacheDir, "music")

    private fun music(): File {
        val src = Storage.dir(app, Storage.MUSIC)
        File(src, "t").mkdirs()
        File(dest, "t").mkdirs()
        for (i in 1..3) {
            File(src, "t/$i").writeText("source $i")
            File(dest, "t/$i").writeText("target $i")
        }
        return src
    }

    @Test fun failedCopyPreservesExistingTargetsIncludingFilesNotYetCopied() {
        val src = music()
        var steps = 0
        assertThrows(IOException::class.java) {
            Storage.moveMusic(app, dest) { _, _, _ -> steps++; throw IOException("stopped") }
        }
        assertEquals(1, steps)
        assertEquals(src, Storage.dir(app, Storage.MUSIC))
        for (i in 1..3) {
            assertEquals("source $i", File(src, "t/$i").readText())
            assertEquals("target $i", File(dest, "t/$i").readText())
        }
        assertEquals(3, File(dest, "t").list()!!.size)
    }

    @Test fun directoryConflictDoesNotRemoveOtherFiles() {
        val src = music()
        val order = src.walkTopDown().filter { it.isFile }.map { it.name }.toList()
        val conflict = File(dest, "t/${order.first()}")
        assertTrue(conflict.delete())
        assertTrue(conflict.mkdir())
        File(conflict, "keep").writeText("keep")
        assertThrows(IOException::class.java) {
            Storage.moveMusic(app, dest) { _, _, _ -> fail("should stop at first file") }
        }
        assertTrue(File(conflict, "keep").isFile)
        for (i in order.drop(1)) assertEquals("target $i", File(dest, "t/$i").readText())
    }

    @Test fun invalidMapChecksumKeepsBothCopiesAndOldSelection() {
        val src = File(Storage.dir(app, Storage.MAPS), "demo.pmtiles")
        src.parentFile!!.mkdirs()
        src.writeText("incomplete")
        File(src.path + ".sha256").writeText("incorrect")
        val card = Storage.Volume("Test", "Test", dest, true, 1L shl 30, 1L shl 30, false)
        val old = File(Storage.target(app, card, Storage.MAPS), src.name)
        old.parentFile!!.mkdirs()
        old.writeText("original")
        val error = assertThrows(Storage.MoveFailed::class.java) {
            Storage.move(app, card) { _, _, _ -> }
        }
        assertEquals(Storage.MoveFailed.Why.VERIFY, error.why)
        assertEquals("incomplete", src.readText())
        assertEquals("original", old.readText())
        assertEquals("", Storage.chosen(app))
    }

    @Test fun failedCommitUndoesReplacementsAndNewFiles() {
        val existing = File(app.cacheDir, "existing").apply { writeText("old") }
        val added = File(app.cacheDir, "added")
        StagedFiles().use { files ->
            files.stage(existing).writeText("new")
            files.stage(added).writeText("added")
            assertThrows(IOException::class.java) {
                files.publish {
                    assertEquals("new", existing.readText())
                    assertTrue(added.isFile)
                    throw IOException("failed commit")
                }
            }
        }
        assertEquals("old", existing.readText())
        assertFalse(added.exists())
    }
}
