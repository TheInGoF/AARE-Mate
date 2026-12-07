// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * System L-147: one line per task of the car screen - its taps before and now, the limit, whether it keeps it, the click
 * path that checks it - in app/build/ux/taps.tsv, to be read at a glance. The click paths make sure the counts are true.
 */
class UxSummaryTest {
    @Test fun everyTaskWritten() {
        val lines = listOf(listOf("ID", "Aufgabe", "Weg", "Taps vorher", "Taps", "Grenze", "ok", "Test", "Hinweis").joinToString("\t")) +
            UxTasks.all.map { t ->
                listOf(t.id, t.name, t.way, t.before?.toString() ?: "nicht möglich", t.after.toString(), t.limit.toString(),
                    if (t.after <= t.limit && t.after <= MAX_TAPS) "ok" else "zu lang", t.test.ifEmpty { "–" }, t.note).joinToString("\t")
            }
        val out = File("build/ux").apply { mkdirs() }.resolve("taps.tsv")
        out.writeText(lines.joinToString("\n", postfix = "\n"))
        assertEquals(UxTasks.all.size + 1, out.readLines().size)
    }

    /** No task above its limit, none above five; the ones a proposal promised three for at three. */
    @Test fun everyTaskWithinItsLimit() {
        UxTasks.all.forEach { t ->
            assertTrue("${t.id} ${t.name}: ${t.after} Taps, Grenze ${t.limit}", t.after <= t.limit && t.limit <= MAX_TAPS)
        }
        // System L-148 took V1 back: the settings and the sound go through the app overview (four or five taps)
        listOf("A18", "A19", "B03", "B22").forEach { id ->
            assertTrue("$id: promised three", UxTasks.of(id).after <= 3)
        }
        assertEquals("each id once", UxTasks.all.size, UxTasks.all.map { it.id }.toSet().size)
    }

    /** Every test the catalog names is there: the counts of the summary are the ones checked. */
    @Test fun everyNamedTestExists() {
        UxTasks.all.filter { it.test.isNotEmpty() }.forEach { t ->
            val (cls, method) = t.test.split('.')
            val found = runCatching { Class.forName("app.idmate.mate.ux.$cls").getMethod(method) }.isSuccess
            assertTrue("${t.id}: no test ${t.test}", found)
        }
        UxTasks.all.filter { it.test.isEmpty() }.forEach { t -> assertTrue("${t.id}: why not tested", t.note.isNotBlank()) }
    }
}
