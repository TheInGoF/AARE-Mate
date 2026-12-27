// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.navi.guide.NaviFaster
import app.idmate.mate.navi.route.NaviRouteChoices.Role
import app.idmate.mate.navi.route.NaviRouteChoices.Way
import app.idmate.mate.navi.route.NaviSession.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * Navi L-081 (26.12.2026: "Mir fehlte der kürzeste Weg über Parchim, Lübz. Idee wäre: 3 Routenoptionen - optimal,
 * schnellste und kürzeste. Aber nur, wenn die auch voneinander abweichen"). The roads from Schwerin to Ganzlin as
 * Valhalla gives them, thinned: the motorway, the main road by Goldberg, the ones by Lübz.
 */
class NaviRouteChoicesTest {
    private fun line(s: String) = s.split(" ").map { p -> p.split(",").let { Position(longitude = it[1].toDouble(), latitude = it[0].toDouble()) } }
    private val motorway = Way(94.1, 77.9, line(
        "11.413,53.629 11.416,53.626 11.407,53.619 11.425,53.608 11.455,53.600 11.500,53.595 11.506,53.591 11.500,53.579 " +
        "11.475,53.553 11.466,53.525 11.476,53.497 11.490,53.477 11.494,53.463 11.502,53.449 11.506,53.436 11.519,53.428 " +
        "11.520,53.426 11.520,53.425 11.520,53.424 11.521,53.423 11.521,53.423 11.519,53.422 11.557,53.413 11.638,53.374 " +
        "11.662,53.369 11.739,53.366 11.777,53.353 11.815,53.347 11.867,53.333 11.885,53.325 11.908,53.310 11.931,53.301 " +
        "11.955,53.298 12.043,53.293 12.068,53.287 12.075,53.284 12.082,53.281 12.083,53.280 12.086,53.279 12.086,53.279 " +
        "12.085,53.278 12.082,53.279 12.084,53.280 12.084,53.280 12.085,53.281 12.087,53.281 12.088,53.281 12.103,53.281 " +
        "12.123,53.286 12.169,53.287 12.175,53.293 12.200,53.299 12.213,53.298 12.239,53.309 12.243,53.313 12.240,53.323 " +
        "12.246,53.336 12.248,53.382 12.262,53.385 12.263,53.383 12.260,53.381"))
    private val goldberg = Way(82.4, 80.5, line(
        "11.413,53.629 11.416,53.626 11.407,53.619 11.411,53.615 11.426,53.607 11.455,53.600 11.472,53.600 11.507,53.592 " +
        "11.525,53.594 11.632,53.583 11.655,53.586 11.670,53.576 11.733,53.574 11.791,53.559 11.890,53.571 11.927,53.576 " +
        "11.936,53.581 11.959,53.584 12.102,53.585 12.136,53.571 12.198,53.556 12.210,53.548 12.234,53.547 12.269,53.531 " +
        "12.279,53.530 12.277,53.520 12.267,53.507 12.264,53.479 12.264,53.466 12.272,53.452 12.268,53.440 12.268,53.428 " +
        "12.259,53.420 12.249,53.397 12.248,53.386 12.263,53.383 12.260,53.381"))
    private val luebz = Way(78.7, 82.5, line(
        "11.413,53.629 11.416,53.626 11.407,53.619 11.411,53.615 11.426,53.607 11.455,53.600 11.472,53.600 11.507,53.592 " +
        "11.525,53.594 11.632,53.583 11.658,53.585 11.667,53.578 11.669,53.574 11.668,53.566 11.674,53.561 11.708,53.552 " +
        "11.747,53.531 11.758,53.536 11.793,53.529 11.837,53.532 11.867,53.515 11.906,53.509 11.920,53.504 11.959,53.501 " +
        "11.967,53.496 11.980,53.481 11.989,53.475 12.022,53.463 12.032,53.466 12.048,53.464 12.063,53.466 12.158,53.462 " +
        "12.186,53.467 12.234,53.458 12.246,53.462 12.254,53.469 12.263,53.469 12.272,53.452 12.268,53.440 12.269,53.432 " +
        "12.268,53.426 12.259,53.420 12.250,53.402 12.248,53.386 12.263,53.383 12.260,53.381"))
    private val best = Way(82.4, 80.5, line(
        "11.413,53.629 11.416,53.626 11.407,53.619 11.411,53.615 11.426,53.607 11.455,53.600 11.472,53.600 11.507,53.592 " +
        "11.525,53.594 11.632,53.583 11.655,53.586 11.670,53.576 11.733,53.574 11.791,53.559 11.890,53.571 11.927,53.576 " +
        "11.936,53.581 11.959,53.584 12.102,53.585 12.136,53.571 12.198,53.556 12.210,53.548 12.234,53.547 12.269,53.531 " +
        "12.279,53.530 12.277,53.520 12.267,53.507 12.264,53.479 12.264,53.466 12.272,53.452 12.268,53.440 12.268,53.428 " +
        "12.259,53.420 12.249,53.397 12.248,53.386 12.263,53.383 12.260,53.381"))
    private val short = Way(75.4, 85.6, line(
        "11.413,53.629 11.415,53.627 11.407,53.619 11.411,53.615 11.426,53.607 11.455,53.600 11.472,53.600 11.507,53.592 " +
        "11.525,53.594 11.632,53.583 11.658,53.585 11.667,53.578 11.669,53.574 11.668,53.566 11.674,53.561 11.708,53.552 " +
        "11.747,53.531 11.758,53.536 11.793,53.529 11.837,53.532 11.867,53.515 11.906,53.509 11.920,53.504 11.958,53.501 " +
        "11.967,53.496 11.980,53.481 11.989,53.475 12.022,53.463 12.033,53.466 12.046,53.464 12.036,53.460 12.037,53.459 " +
        "12.033,53.455 12.040,53.445 12.038,53.430 12.050,53.418 12.059,53.414 12.115,53.407 12.130,53.403 12.131,53.398 " +
        "12.153,53.403 12.185,53.396 12.212,53.405 12.233,53.400 12.249,53.391 12.248,53.386 12.263,53.383 12.260,53.381"))

    private fun names(fast: List<Way>, best: Way?, short: Way?) = NaviRouteChoices.pick(fast, best, short).map { it.first }

    @Test fun theBestTheFastestAndTheShortest() {
        val out = NaviRouteChoices.pick(listOf(motorway, goldberg, luebz), best, short)
        assertEquals(listOf(Kind.BEST, Kind.FAST, Kind.SHORT), out.map { it.first })
        assertEquals(listOf(82.4, 94.1, 75.4), out.map { it.second.km })
        assertEquals(listOf(setOf(Role.BEST), setOf(Role.FASTEST), setOf(Role.SHORTEST)),
            NaviRouteChoices.roles(out.map { it.second.km }, out.map { it.second.minutes }))
    }

    @Test fun onlyWhereTheyDiffer() {
        // one road for all three: one card
        assertEquals(listOf(Kind.FAST), names(listOf(motorway), motorway, motorway))
        // the same road asked twice comes back a little different: still one
        val again = Way(goldberg.km + 0.1, goldberg.minutes + 0.2, goldberg.line.drop(1))
        assertEquals(listOf(Kind.FAST), names(listOf(goldberg), again, again))
        // another road, as long and a little slower: the fastest is the best
        assertEquals(listOf(Kind.FAST, Kind.ALT), names(listOf(goldberg, Way(82.3, 81.0, luebz.line)), null, null))
        // room left: the server's alternative, as before
        val slower = Way(97.0, 91.0, motorway.line)
        assertEquals(listOf(Kind.FAST, Kind.ALT), names(listOf(goldberg, slower), goldberg, goldberg))
        // the server without an answer to the two others
        assertEquals(listOf(Kind.BEST, Kind.FAST, Kind.SHORT), names(listOf(motorway, goldberg, luebz), null, null))
    }

    @Test fun noShortestForHoursMore() {
        // over farm tracks: a little shorter, much slower
        val tracks = Way(70.0, 150.0, short.line)
        assertFalse(NaviRouteChoices.pick(listOf(motorway, goldberg), goldberg, tracks).any { it.second === tracks })
    }

    @Test fun apartOnAShortTripToo() {
        // two streets 300 m apart through a town, 2 km long - and the same street with another first corner
        val a = Way(2.0, 5.0, line("53.600,11.400 53.600,11.430")); val b = Way(2.6, 5.5, line("53.600,11.400 53.603,11.400 53.603,11.430 53.600,11.430"))
        assertFalse(NaviRouteChoices.alike(a, b))
        assertTrue(NaviRouteChoices.alike(a, Way(2.0, 5.1, line("53.6001,11.400 53.6001,11.430"))))
    }

    /** The names follow the figures on the cards: a jam makes another road the fastest. */
    @Test fun namedByTheFigures() {
        assertEquals(listOf(setOf(Role.BEST, Role.FASTEST), setOf(), setOf(Role.SHORTEST)), NaviRouteChoices.roles(listOf(82.4, 94.1, 75.4), listOf(80.5, 98.0, 91.0)))
        // the same in time and length (his trip): one is the best, the other an alternative
        assertEquals(listOf(setOf(Role.BEST, Role.FASTEST), setOf()), NaviRouteChoices.roles(listOf(90.0, 90.3), listOf(80.0, 80.2)))
        assertEquals(listOf(setOf(Role.FASTEST, Role.SHORTEST), setOf()), NaviRouteChoices.roles(listOf(80.0, 90.0), listOf(70.0, 80.0)))
        assertEquals(listOf(emptySet<Role>()), NaviRouteChoices.roles(listOf(80.0), listOf(70.0)))
        // two as short as each other: the quicker one has the name
        assertEquals(listOf(setOf(Role.BEST, Role.FASTEST), setOf(Role.SHORTEST), setOf()), NaviRouteChoices.roles(listOf(54.1, 52.7, 52.7), listOf(57.0, 65.9, 66.1)))
        // the same minutes on both cards: the shorter one is all three, and it is the first
        val a = Way(22.9, 20.6, goldberg.line); val b = Way(21.9, 21.4, motorway.line)
        assertEquals(listOf(b, a), NaviRouteChoices.pick(listOf(a, b), null, null).map { it.second })
        assertEquals(listOf(setOf(Role.FASTEST, Role.SHORTEST), setOf()), NaviRouteChoices.roles(listOf(21.9, 22.9), listOf(21.4, 20.6)))
    }

    @Test fun shortestLabelNeverGoesToAVisiblyLongerRoad() {
        // Within 1%, but the cards show 100 and 101 km. The third road used to make the second "shortest".
        val roles = NaviRouteChoices.roles(listOf(100.1, 100.9, 118.0), listOf(95.0, 90.0, 85.0))
        assertTrue(Role.SHORTEST in roles[0])
        assertFalse(Role.SHORTEST in roles[1])
    }

    /** A closure's way round is no reason to drop a road that is only longer than the shortest. */
    @Test fun nothingLeftOutWithoutAClosedRoad() {
        val three = listOf(goldberg, motorway, short)
        assertEquals(listOf(0, 1, 2), NaviRouteChoices.roundClosures(three, listOf(true, true, true)))
        // the shortest runs over a closed road: the two others stay, the motorway too
        assertEquals(listOf(0, 1), NaviRouteChoices.roundClosures(three, listOf(true, true, false)))
        // free only with a very long way round: all stay (the start itself is closed)
        assertEquals(listOf(0, 1), NaviRouteChoices.roundClosures(listOf(goldberg, Way(422.0, 260.0, emptyList())), listOf(false, true)))
    }

    /** On the shortest, 8 min slower by itself: a jam of 3 min does not bring the fastest road back, one of 7 does. */
    @Test fun theShortestStaysChosen() {
        assertTrue(NaviFaster.worth(savedS = 660.0, jamS = 180.0, otherJamS = 0.0, chosen = false))
        assertFalse(NaviFaster.worth(savedS = 660.0, jamS = 180.0, otherJamS = 0.0, chosen = true))
        assertTrue(NaviFaster.worth(savedS = 900.0, jamS = 420.0, otherJamS = 0.0, chosen = true))
        assertFalse(NaviFaster.worth(savedS = 120.0, jamS = 420.0, otherJamS = 0.0, chosen = true))
    }
}
