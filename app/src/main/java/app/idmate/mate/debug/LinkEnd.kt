// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.debug

import net.prototux.aare.DiagLog

/**
 * System I-197 (the rest of I-174; log 08.12.2026: 27 of 34 error lines were the car being switched off): the link to the
 * car lost while the car stood in P is the car switching off, not a fault. The three lines of such an end ("session failed",
 * "session closed", "disconnected") are plain lines then, with what they were taken for, and no "drop" in the log's head.
 * Lost in any other gear, or with no gear known, it stays the error it is.
 */
internal object LinkEnd {
    const val SUFFIX = " - the car stood in P: taken as switched off"
    /** The lines after the first belong to the same end this long (the last comes from the screen's thread, after the teardown). */
    private const val HOLD_MS = 5_000L
    private val LOSS = listOf("read failed", "write failed")
    private val LINES = listOf("session failed: ", "session closed: ", "disconnected: ")
    @Volatile private var offAtMs = 0L

    /** Whether [line] is one of an end's lines that names the link lost. */
    fun isLoss(line: String): Boolean = LINES.any { p -> line.startsWith(p) && LOSS.any { line.startsWith(it, p.length) } }

    /** A line of the session before it is written: the first of a lost link says whether the car stood in P ([inPark], asked only then). */
    fun seen(line: String, nowMs: Long, inPark: () -> Boolean) {
        if (line.startsWith(LINES[0]) && isLoss(line)) offAtMs = if (inPark()) nowMs else 0L
    }

    /** [line] as it goes to the log: a lost link of a car switched off with its words for that and as a plain line. */
    fun told(line: String, nowMs: Long): Pair<String, DiagLog.Level?> {
        val at = offAtMs
        return if (at != 0L && nowMs - at in 0 until HOLD_MS && isLoss(line)) (line + SUFFIX) to DiagLog.Level.INFO else line to null
    }

    /** For tests. */
    internal fun forget() { offAtMs = 0L }
}
