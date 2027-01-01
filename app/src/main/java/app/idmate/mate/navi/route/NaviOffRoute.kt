// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import java.util.Locale

/**
 * How often the car leaves its route and whether the map server could be reached then (Navi I-119): without the net there
 * is no new route, and nothing in the log said how often that happens on a drive - what routing on the device would be
 * good for. A line for each time it took long or the server was out of reach, and one for the whole trip at its end.
 * Without places. All times in ms of one clock.
 */
internal class NaviOffRoute(private val say: (String) -> Unit) {
    private var since = 0L
    private var backAt = 0L
    private var unreached = false
    private var times = 0
    private var cutOff = 0
    private var slow = 0
    private var longestMs = 0L

    /** The guidance's state: [off] the route or not; [failAt]: when the last route request failed, 0 after one went through. */
    @Synchronized fun seen(off: Boolean, now: Long, failAt: Long) {
        if (since == 0L) { if (!off) return; since = now; backAt = 0L; unreached = false }
        if (failAt >= since) unreached = true
        // on the route for a moment only: while a new one is asked for, the guidance reads so in between
        if (off) backAt = 0L else if (backAt == 0L) backAt = now
        else if (now - backAt >= BACK_MS) ends(backAt, "back on it by itself")
    }

    /** A new route is there, after a request or put in on purpose. */
    @Synchronized fun newRoute(now: Long) { if (since > 0) ends(now, "a new one") }

    /** The trip is over: its line, when the route was left at all; counted anew from here on. */
    @Synchronized fun tripEnds(now: Long) {
        if (since > 0) ends(now, "the trip's end")
        if (times > 0) say("route left %d time(s) on this trip: the map server out of reach %d time(s), %d more with a wait of %d s or longer; the longest %d s"
            .format(Locale.ROOT, times, cutOff, slow, SLOW_MS / 1000, longestMs / 1000))
        times = 0; cutOff = 0; slow = 0; longestMs = 0
    }

    private fun ends(at: Long, how: String) {
        val ms = at - since
        since = 0L
        times++
        longestMs = maxOf(longestMs, ms)
        if (unreached) cutOff++ else if (ms >= SLOW_MS) slow++ else return
        say("route left: %d s until %s%s".format(Locale.ROOT, ms / 1000, how, if (unreached) " - the map server was out of reach" else ""))
    }

    companion object {
        /** From this long on a wait for the new route is worth a line. */
        const val SLOW_MS = 10_000L
        /** On the route again for this long: back on it, no new route came. */
        const val BACK_MS = 10_000L
    }
}
