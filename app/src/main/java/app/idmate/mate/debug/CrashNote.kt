// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.debug

import java.io.File

/**
 * System I-162 (03.12.2026: "ich drücke auf Verbinden und die App stürzt ab"): the log said "crash" and nothing of why -
 * for a crash of Kotlin/Java Android keeps no trace to read at the next start. What ended Mate is written down in the
 * moment it happens (a small file per process) and goes into the log when Mate starts again.
 */
object CrashNote {
    private const val PREFIX = "last-crash-"
    /** How many places of the trace are kept, and of each cause below it. */
    const val FRAMES = 14
    private const val CAUSE_FRAMES = 6
    private const val MAX_CHARS = 2_400

    /** What ended [process] on [thread], in one line: the error, where, and what caused it. */
    fun text(process: String, thread: String, error: Throwable): String {
        val out = StringBuilder("process $process, thread $thread: ")
        var t: Throwable? = error
        var depth = 0
        val seen = HashSet<Throwable>()
        while (t != null && seen.add(t) && depth < 4) {
            if (depth > 0) out.append(" - caused by ")
            out.append(t.javaClass.name)
            t.message?.let { out.append(": ").append(it.replace('\n', ' ').take(300)) }
            val frames = t.stackTrace.take(if (depth == 0) FRAMES else CAUSE_FRAMES)
            if (frames.isNotEmpty()) out.append(" at ").append(frames.joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" })
            t = t.cause
            depth++
        }
        return out.toString().take(MAX_CHARS)
    }

    /** From now on an error nobody caught is written into [dir] before the process ends as it did before. */
    fun install(dir: File, process: String) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                dir.mkdirs()
                File(dir, PREFIX + process.replace(Regex("[^A-Za-z0-9]"), "_") + ".txt")
                    .writeText("${System.currentTimeMillis()}\n" + text(process, thread.name, error))
            }
            before?.uncaughtException(thread, error) ?: kotlin.system.exitProcess(2)
        }
    }

    /** The crashes written down since the last call, oldest first, each as (when in ms, what); the files are gone after. */
    fun take(dir: File): List<Pair<Long, String>> =
        runCatching {
            dir.listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(".txt") }.orEmpty().mapNotNull { f ->
                val lines = runCatching { f.readLines() }.getOrNull()
                f.delete()
                val at = lines?.firstOrNull()?.toLongOrNull() ?: return@mapNotNull null
                at to lines.drop(1).joinToString(" ")
            }.sortedBy { it.first }
        }.getOrDefault(emptyList())
}
