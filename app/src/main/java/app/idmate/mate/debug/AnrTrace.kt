// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.debug

/**
 * System I-194: where the screen's thread stood when Android ended Mate as "not responding". Android's report (the trace of
 * ApplicationExitInfo) starts with its own head (subject, memory, a list of events), then the stack of every thread. The log
 * took only the first lines, the head, and so never said where Mate hung (log 08.12.2026). This keeps the head up to its event
 * list and adds the thread "main": its state, the top frames and Mate's own frames below them, as [MainWatch] writes them, and
 * the thread that held the lock it waited for.
 */
internal object AnrTrace {
    private const val HEAD_LINES = 10
    private const val TOP_FRAMES = 4
    private const val OWN_FRAMES = 8

    fun summary(lines: Sequence<String>): String {
        val head = ArrayList<String>()
        var headDone = false
        var inMain = false
        var mainDone = false
        var state = ""
        val frames = ArrayList<String>()
        var holder: String? = null
        // thread number -> name, to name the holder of a lock
        val names = HashMap<String, String>()
        for (raw in lines) {
            val l = raw.trim()
            if (!headDone) {
                if (l.startsWith("---") || l.startsWith("\"") || head.size >= HEAD_LINES) headDone = true
                else { if (l.isNotEmpty()) head += l.take(160); continue }
            }
            if (l.startsWith("\"")) {
                val name = l.substringAfter('"').substringBefore('"')
                Regex("""\btid=(\d+)""").find(l)?.let { names[it.groupValues[1]] = name }
                if (inMain) { inMain = false; mainDone = true }
                if (name == "main" && !mainDone) { inMain = true; state = l.substringAfterLast(' ') }
                continue
            }
            if (!inMain) continue
            when {
                l.isEmpty() -> { inMain = false; mainDone = true }
                l.startsWith("at ") -> frames += l.removePrefix("at ")
                l.startsWith("- waiting to lock") && "held by thread" in l && holder == null ->
                    holder = l.substringAfter("held by thread").trim().substringBefore(' ')
            }
        }
        val out = StringBuilder(head.joinToString(" | "))
        if (frames.isNotEmpty() || state.isNotEmpty()) {
            val top = frames.take(TOP_FRAMES)
            val ours = frames.drop(TOP_FRAMES).filter { it.startsWith("net.prototux") || it.startsWith("app.idmate") }.take(OWN_FRAMES)
            if (out.isNotEmpty()) out.append(" - ")
            out.append("screen's thread ").append(state.ifEmpty { "?" })
            if (top.isNotEmpty()) out.append(" at ").append(top.joinToString(" < ") { short(it) })
            if (ours.isNotEmpty()) out.append(" << ").append(ours.joinToString(" < ") { short(it) })
            holder?.let { out.append(" - its lock held by thread ").append(it).append(names[it]?.let { n -> " \"$n\"" } ?: "") }
        }
        return out.toString()
    }

    /** "net.prototux.aare.car.CarSession.teardown(CarSessionLifecycle.kt:117)" -> "CarSession.teardown:117". */
    internal fun short(frame: String): String {
        val call = frame.substringBefore('(')
        val method = call.substringAfterLast('.')
        val cls = call.substringBeforeLast('.').substringAfterLast('.')
        val line = frame.substringAfter('(', "").substringBefore(')').substringAfterLast(':', "").toIntOrNull()
        return "$cls.$method" + (line?.let { ":$it" } ?: "")
    }
}
