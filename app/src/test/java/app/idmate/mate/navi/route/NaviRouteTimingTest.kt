// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NaviRouteTimingTest {
    private val at = """"locations":[{"lat":54.0,"lon":10.0},{"lat":53.0,"lon":10.0}]"""

    /** The kind of a route request is read from what Ferrostar sends to Valhalla. */
    @Test fun whatARequestAsksFor() {
        assertEquals("fastest with 2 alternative(s), 2 points, 111 km straight", NaviRouteTiming.what("""{"alternates":2,$at}"""))
        assertEquals("economical, 2 points, 111 km straight", NaviRouteTiming.what("""{"costing_options":{"auto":{"top_speed":120}},$at}"""))
        assertEquals("distance weighed 0.90, 2 points, 111 km straight", NaviRouteTiming.what("""{"costing_options":{"auto":{"use_distance":0.9}},$at}"""))
        assertEquals("fastest alone, 2 points, 111 km straight, 1 closure point(s) and 0 area(s) kept out",
            NaviRouteTiming.what("""{"exclude_locations":[{"lat":53.5,"lon":10.0}],$at}"""))
        assertEquals("unread", NaviRouteTiming.what(null))
        assertEquals("unread", NaviRouteTiming.what("no json"))
    }

    @Test fun theLinesOfTheLog() {
        assertEquals("route request (fastest alone): 9.5 s - the server's answer after 8.0 s, its download 1.5 s (2.0 MB unpacked, sent gzip), status 200",
            NaviRouteTiming.asked("fastest alone", 200, 8_000, 1_500, 2L * 1_048_576, "gzip"))
        assertEquals("route: planned - fastest 552 km (3 route(s)) there after 27.1 s, best 560 km and shortest none after 4.0 s (the requests' own lines tell the server's part)",
            NaviRouteTiming.planned(552.3, 3, 27_100, 560.0, null, 4_000))
    }

    /** Only a long trip gets the fastest route asked alone first. */
    @Test fun theFastestAloneFirstOnALongTripOnly() {
        assertFalse(quickFirst(30_000.0))
        assertFalse(quickFirst(99_000.0))
        assertTrue(quickFirst(100_000.0))
        assertTrue(quickFirst(550_000.0))
    }
}
