// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/** Navi I-097: a road closed on the route is told apart from the motorway works' own closed carriageway. */
class ClosedOnTheWayTest {
    private fun north(m: Double) = Position(longitude = 12.0, latitude = 51.0 + m / 111_200.0)
    private fun a(kind: Int, text: String, from: Double, to: Double, road: String = "A9", along: Boolean = true) =
        NaviTraffic.Ahead(NaviTraffic.Incident(kind, north(from), null, text, 0, road), from, to, along)

    @Test fun aClosedMotorwayIsClosed() {
        val c = NaviClosures.markClosed(listOf(a(8, "Gesperrt", 10_000.0, 14_000.0))).single()
        assertTrue(c.closed)
        assertEquals(8, NaviTraffic.shownKind(c))
    }

    @Test fun theWorksOwnClosureIsDrivenThrough() {
        val byWords = NaviClosures.markClosed(listOf(a(8, "Baustelle, Verkehrsführung geändert", 10_000.0, 14_000.0))).single()
        assertFalse(byWords.closed)
        assertEquals(9, NaviTraffic.shownKind(byWords))
        val byWorksNear = NaviClosures.markClosed(listOf(a(8, "Gesperrt", 10_000.0, 14_000.0), a(9, "Bauarbeiten", 9_000.0, 15_000.0)))
        assertFalse(byWorksNear.first { it.incident.kind == 8 }.closed)
    }

    @Test fun anAccidentClosesAlsoBesideWorks() {
        val found = NaviClosures.markClosed(listOf(a(8, "Unfall, gesperrt", 10_000.0, 14_000.0), a(9, "Bauarbeiten", 9_000.0, 15_000.0)))
        assertTrue(found.first { it.incident.kind == 8 }.closed)
    }

    @Test fun offTheMotorwaysEveryClosureIsOne() {
        assertTrue(NaviClosures.markClosed(listOf(a(8, "Baustelle, gesperrt", 2_000.0, 2_400.0, road = "B187"))).single().closed)
        assertTrue(NaviClosures.markClosed(listOf(a(8, "Gesperrt", 2_000.0, 2_400.0, road = ""))).single().closed)
    }

    @Test fun besideTheRouteNothingChanges() {
        assertFalse(NaviClosures.markClosed(listOf(a(8, "Gesperrt", 2_000.0, 2_000.0, along = false))).single().closed)
    }

    @Test fun theFlowTilesClosedRoadIsPlaced() {
        val line = (0..100).map { north(it * 200.0) }                        // 20 km north
        val closed = (25..40).map { north(it * 200.0) }                      // 5 to 8 km
        val placed = NaviClosures.placeClosed(line, listOf(closed)).single()
        assertEquals(5_000.0, placed.alongM, 250.0)
        assertEquals(8_000.0, placed.endM, 250.0)
        assertTrue(NaviClosures.markClosed(listOf(placed)).single().closed)
    }

    @Test fun aReportedClosureIsNotCountedTwice() {
        val reported = listOf(a(8, "Gesperrt", 5_000.0, 8_000.0))
        val flow = listOf(a(8, "", 5_200.0, 7_900.0, road = ""), a(8, "", 15_000.0, 16_000.0, road = ""))
        assertEquals(2, NaviClosures.withClosedFlow(reported, flow).size)
    }

    /** Navi I-101: a closed road of the flow tiles beside motorway works is the works' own, as when planning. */
    @Test fun theFlowTilesClosureAtWorksIsDrivenThrough() {
        val found = NaviClosures.markClosed(listOf(a(8, "", 10_000.0, 14_000.0, road = ""), a(9, "Bauarbeiten", 9_000.0, 15_000.0)))
        assertFalse(found.first { it.incident.kind == 8 }.closed)
    }

    /** Navi I-101: a road closed across tiles comes in pieces - one closure. */
    @Test fun piecesOfOneClosedRoadAreOne() {
        val line = (0..100).map { north(it * 200.0) }
        val placed = NaviClosures.placeClosed(line, listOf((25..32).map { north(it * 200.0) }, (33..40).map { north(it * 200.0) }))
        assertEquals(1, placed.size)
        assertEquals(8_000.0, placed.single().endM, 250.0)
    }
}
