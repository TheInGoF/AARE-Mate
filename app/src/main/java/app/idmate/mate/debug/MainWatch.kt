// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.debug

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * System I-153: whether the screen's thread (Android's main thread: every tap, every frame of the car's screen) is held up,
 * how long, and where - for the log. A watcher pings it every [EVERY_MS]; an answer later than [STALL_MS] is a stall: its
 * length and the lines of Mate it stood in go into the log, at most every [LOG_EVERY_MS]. No places, no data.
 */
internal object MainWatch {
    @Volatile private var running = false
    private val main = Handler(Looper.getMainLooper())
    private var lastLogMs = 0L
    private var stalls = 0
    private var longestMs = 0L

    fun start() {
        if (running) return
        running = true
        Thread({ loop() }, "mate-main-watch").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    fun stop() { running = false }

    private fun loop() {
        while (running) {
            val sent = SystemClock.uptimeMillis()
            val answered = java.util.concurrent.atomic.AtomicLong(0L)
            main.post { answered.set(SystemClock.uptimeMillis()) }
            Thread.sleep(STALL_MS)
            if (answered.get() == 0L) {
                val at = where(Looper.getMainLooper().thread.stackTrace)
                var waited = 0L
                var told = false
                while (answered.get() == 0L && waited < 20_000 && running) {
                    Thread.sleep(50); waited += 50
                    // System I-196: still held after LONG_MS - said at once and put in the file, so the line is there when
                    // Android ends Mate as not responding (after 10 s, I-194) before the stall is over. Where it stands now.
                    if (!told && waited >= LONG_MS - STALL_MS) {
                        told = true
                        net.prototux.aare.DiagLog.add("ui: the screen's thread is held for %d s and still is - at %s"
                            .format(java.util.Locale.ROOT, LONG_MS / 1000, where(Looper.getMainLooper().thread.stackTrace)), net.prototux.aare.DiagLog.Level.ERROR, area = "CAR")
                        net.prototux.aare.DiagLog.flush()
                    }
                }
                val held = (if (answered.get() != 0L) answered.get() else SystemClock.uptimeMillis()) - sent
                stalls++; longestMs = maxOf(longestMs, held)
                val now = SystemClock.uptimeMillis()
                if (now - lastLogMs > LOG_EVERY_MS) {
                    lastLogMs = now
                    net.prototux.aare.DiagLog.add("ui: the screen's thread held %d ms (%d stall(s) since the last line, longest %d ms) - at %s"
                        .format(java.util.Locale.ROOT, held, stalls, longestMs, at), net.prototux.aare.DiagLog.Level.WARN, area = "CAR")
                    stalls = 0; longestMs = 0
                }
            } else Thread.sleep(EVERY_MS)
        }
    }

    /** Where a thread stands: the top of its [stack], then Mate's own lines below it (both of its packages). */
    internal fun where(stack: Array<StackTraceElement>): String {
        fun name(e: StackTraceElement) = "${e.className.substringAfterLast('.')}.${e.methodName}:${e.lineNumber}"
        val top = stack.take(TOP_FRAMES)
        val ours = stack.drop(TOP_FRAMES).filter { it.className.startsWith("net.prototux") || it.className.startsWith("app.idmate") }.take(OWN_FRAMES)
        return top.joinToString(" < ") { name(it) } + if (ours.isEmpty()) "" else " << " + ours.joinToString(" < ") { name(it) }
    }

    private const val EVERY_MS = 300L
    /** A stall this long is told while it still lasts (System I-196). */
    private const val LONG_MS = 5_000L
    private const val STALL_MS = 700L
    private const val LOG_EVERY_MS = 30_000L
    private const val TOP_FRAMES = 4
    private const val OWN_FRAMES = 8
}
