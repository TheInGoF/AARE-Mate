// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.debug

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** System I-162: what ended Mate is written down as it happens and read once at the next start. */
class CrashNoteTest {
    @Test fun `the line names the error, where it was and what caused it`() {
        val error = IllegalStateException("page gone\nsecond line", NullPointerException("no view"))
        val line = CrashNote.text("main", "main", error)
        assertTrue(line, line.startsWith("process main, thread main: java.lang.IllegalStateException: page gone second line at CrashNoteTest."))
        assertTrue(line, " - caused by java.lang.NullPointerException: no view at " in line)
        assertTrue("one line", '\n' !in line)
    }

    @Test fun `an error that causes itself ends`() {
        val a = RuntimeException("a"); val b = RuntimeException("b", a); a.initCause(b)
        assertTrue(CrashNote.text("portal", "t", a).length < 2_500)
    }

    @Test fun `a crash is written down, handed on and read once`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "crashnote-" + System.nanoTime())
        val before = Thread.getDefaultUncaughtExceptionHandler()
        var handedOn: Throwable? = null
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, e -> handedOn = e }
            CrashNote.install(dir, ":portal")
            val t = Thread { throw IllegalArgumentException("boom") }.apply { name = "worker" }
            t.start(); t.join()
            assertEquals("boom", handedOn?.message)
            val taken = CrashNote.take(dir)
            assertEquals(1, taken.size)
            assertTrue(taken[0].second, taken[0].second.startsWith("process :portal, thread worker: java.lang.IllegalArgumentException: boom"))
            assertTrue(taken[0].first > 0)
            assertTrue("read once", CrashNote.take(dir).isEmpty())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
            dir.deleteRecursively()
        }
    }
}
