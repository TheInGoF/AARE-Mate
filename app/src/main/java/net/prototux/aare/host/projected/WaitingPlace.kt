// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host.projected

/** How long a place waits for its app: opened by the same wish it is there in seconds; later it would disturb a route. */
internal const val PLACE_WAITS_MS = 60_000L

/** Whether a place put down at [atMs] may still go to the app at [nowMs] (both of the clock since the start). */
internal fun placeStillWanted(atMs: Long, nowMs: Long): Boolean = nowMs - atMs in 0..PLACE_WAITS_MS

/** The one place that waits for the projected app to come up (System I-202); a newer one takes its place. */
internal class WaitingPlace<T : Any> {
    private var waiting: Pair<T, Long>? = null

    @Synchronized fun put(place: T, nowMs: Long) { waiting = place to nowMs }
    @Synchronized fun clear() { waiting = null }

    /** Takes the waiting place out: to [give] if it is still wanted, else [dropped]. Nothing waiting: neither. */
    fun take(nowMs: Long, dropped: () -> Unit, give: (T) -> Unit) {
        val (place, atMs) = synchronized(this) { waiting.also { waiting = null } } ?: return
        if (placeStillWanted(atMs, nowMs)) give(place) else dropped()
    }
}
