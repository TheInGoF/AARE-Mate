// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the log says about leaving the route, above all without the map server (Navi I-119). */
class NaviOffRouteTest {
    private val said = mutableListOf<String>()
    private val log = NaviOffRoute { said += it }
    private val s = 1_000L

    /** A new route after a few seconds is no line of its own, only counted. */
    @Test fun aQuickNewRouteIsOnlyCounted() {
        log.seen(true, 100 * s, 0); log.seen(false, 101 * s, 0); log.newRoute(103 * s)
        assertTrue(said.isEmpty())
        log.tripEnds(900 * s)
        assertEquals(listOf("route left 1 time(s) on this trip: the map server out of reach 0 time(s), 0 more with a wait of 10 s or longer; the longest 3 s"), said)
    }

    /** Out of reach at first, then the net is back: the failure counts although the request went through in the end. */
    @Test fun withoutTheServerUntilTheNetIsBack() {
        log.seen(true, 100 * s, 0); log.seen(true, 108 * s, 108 * s); log.seen(true, 150 * s, 0); log.newRoute(152 * s)
        assertEquals(listOf("route left: 52 s until a new one - the map server was out of reach"), said)
    }

    /** A failure from before the car left the route says nothing about now. */
    @Test fun anOldFailureDoesNotCount() {
        log.seen(true, 100 * s, 40 * s); log.newRoute(115 * s)
        assertEquals(listOf("route left: 15 s until a new one"), said)
    }

    /** Back on the route without a new one: the time until it was back, known once it stayed there. */
    @Test fun backByItself() {
        log.seen(true, 100 * s, 0); log.seen(true, 105 * s, 104 * s)
        log.seen(false, 130 * s, 104 * s); log.seen(false, 135 * s, 104 * s)
        assertTrue(said.isEmpty())
        log.seen(false, 141 * s, 104 * s)
        assertEquals(listOf("route left: 30 s until back on it by itself - the map server was out of reach"), said)
        // a route that comes after that is none for leaving it
        log.newRoute(150 * s)
        assertEquals(1, said.size)
    }

    /** "On the route" for a moment while the new one is asked for is no return to it. */
    @Test fun aMomentOnTheRouteIsNoReturn() {
        log.seen(true, 100 * s, 0); log.seen(false, 104 * s, 0); log.seen(true, 107 * s, 0); log.seen(false, 112 * s, 0); log.newRoute(114 * s)
        assertEquals(listOf("route left: 14 s until a new one"), said)
    }

    /** The trip's line at its end, once; a trip on the route all the way has none. */
    @Test fun theTripsLine() {
        log.tripEnds(50 * s)
        assertTrue(said.isEmpty())
        log.seen(true, 100 * s, 0); log.newRoute(102 * s)
        log.seen(true, 200 * s, 0); log.newRoute(220 * s)
        log.seen(true, 300 * s, 308 * s)
        log.tripEnds(400 * s)
        assertEquals("route left: 100 s until the trip's end - the map server was out of reach", said[1])
        assertEquals("route left 3 time(s) on this trip: the map server out of reach 1 time(s), 1 more with a wait of 10 s or longer; the longest 100 s", said[2])
        log.tripEnds(500 * s)
        assertEquals(3, said.size)
    }
}
