// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux.navi

import app.idmate.mate.ux.MAX_TAPS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * System L-147: one line per task of Mate Navi - its taps before and now, the limit, whether it keeps it, the click path
 * that checks it - in app/build/ux/taps-navi.tsv, the same columns as the car screen's taps.tsv. The click paths make sure
 * the counts are true.
 */
class NaviUxSummaryTest {
    @Test fun everyTaskWritten() {
        val lines = listOf(listOf("ID", "Aufgabe", "Weg", "Taps vorher", "Taps", "Grenze", "ok", "Test", "Hinweis").joinToString("\t")) +
            NaviUxTasks.all.map { t ->
                listOf(t.id, t.name, t.way, t.before?.toString() ?: "nicht möglich", t.after.toString(), t.limit.toString(),
                    if (t.after <= t.limit && t.after <= MAX_TAPS) "ok" else "zu lang", t.test.ifEmpty { "–" }, t.note).joinToString("\t")
            }
        val out = File("build/ux").apply { mkdirs() }.resolve("taps-navi.tsv")
        out.writeText(lines.joinToString("\n", postfix = "\n"))
        assertEquals(NaviUxTasks.all.size + 1, out.readLines().size)
    }

    /** No task above its limit, none above five; A12 at the three V2 promised, in the quarter split too. */
    @Test fun everyTaskWithinItsLimit() {
        NaviUxTasks.all.forEach { t ->
            assertTrue("${t.id} ${t.name}: ${t.after} Taps, Grenze ${t.limit}", t.after <= t.limit && t.limit <= MAX_TAPS)
        }
        listOf("A12", "A12v").forEach { id -> assertTrue("$id: promised three", NaviUxTasks.of(id).after <= 3) }
        assertEquals("each id once", NaviUxTasks.all.size, NaviUxTasks.all.map { it.id }.toSet().size)
    }

    /** Every test the catalog names is there: the counts of the summary are the ones checked. */
    @Test fun everyNamedTestExists() {
        NaviUxTasks.all.filter { it.test.isNotEmpty() }.forEach { t ->
            val (cls, method) = t.test.split('.')
            val found = runCatching { Class.forName("app.idmate.mate.ux.navi.$cls").getMethod(method) }.isSuccess
            assertTrue("${t.id}: no test ${t.test}", found)
        }
        NaviUxTasks.all.filter { it.test.isEmpty() }.forEach { t -> assertTrue("${t.id}: why not tested", t.note.isNotBlank()) }
    }
}
