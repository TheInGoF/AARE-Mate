// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import org.junit.Assert.assertEquals
import org.junit.Test

class NaviDetourTest {
    @Test fun motorwayIsNamedFirstAndWithoutGap() {
        assertEquals("A9", NaviDetour.road(listOf("E 51", "A 9")))
        assertEquals("B187", NaviDetour.road(listOf(" B 187 ")))
        assertEquals("", NaviDetour.road(emptyList()))
    }

    @Test fun plainClosedIsNoCause() {
        assertEquals("", NaviDetour.cause(listOf("Gesperrt", "Closed", "Vollsperrung")))
        assertEquals("Unfall", NaviDetour.cause(listOf("Gesperrt", "Unfall")))
    }

    @Test fun theRoadOfMostStretchesWithItsCauseAndTheLongerTime() {
        val f = NaviDetour.of(listOf(
            NaviDetour.Words(listOf("A 9"), listOf("Gesperrt")),
            NaviDetour.Words(listOf("A9"), listOf("Unfall")),
            NaviDetour.Words(listOf("K 2"), listOf("Baumfällarbeiten"))), 3600.0, 3600.0 + 38 * 60)
        assertEquals(NaviDetour.Found("A9", "Unfall", 38), f)
    }

    @Test fun withoutWordsOnlyTheTimeAndNeverLess() {
        assertEquals(NaviDetour.Found("", "", 0), NaviDetour.of(emptyList(), 3600.0, 3500.0))
    }

    /** Navi L-069: the way round is said again after a charging stop only while the closed road still lies ahead. */
    @Test fun closedRoadStillAhead() {
        fun at(km: Double) = org.maplibre.spatialk.geojson.Position(longitude = 12.0, latitude = 51.0 + km / 111.2)
        val dest = at(300.0)
        org.junit.Assert.assertTrue(NaviDetour.stillAhead(at(100.0), dest, listOf(at(150.0))))
        org.junit.Assert.assertFalse("passed", NaviDetour.stillAhead(at(200.0), dest, listOf(at(150.0))))
        org.junit.Assert.assertFalse(NaviDetour.stillAhead(at(100.0), dest, emptyList()))
    }
}
