// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.Charger
import org.junit.Assert.assertEquals
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * Navi I-078 (29.11.2026: "zeigt die nächsten Ladestopps nicht mehr als Ladestopps an, sondern 3 Zwischenziele … 0 % am
 * Ziel"): the route's waypoint for a charger lies on the road Valhalla found for it, up to 300 m off - still the charging
 * stop, with its charge, not a stop of the driver's own.
 */
class NaviStopMatchTest {
    private fun at(kmNorth: Double, mEast: Double = 0.0) =
        Position(longitude = 10.0 + mEast / (111_320.0 * Math.cos(Math.toRadians(53.0))), latitude = 53.0 + kmNorth / 111.32)

    @Test fun aWaypointBesideTheChargerIsItsStop() {
        val charger = Charger(at(100.0, 280.0), 300, 8, "IONITY")
        val stop = ChargePlanner.Stop(charger, 100_000.0, 12.0, 70.0, 20.0)
        // the waypoint on the access road, 280 m from where the charger is listed
        val marks = listOf(NaviStops.Mark(at(100.0), 100_000.0, 3600.0))
        val rows = NaviTripPlan.rows(marks, listOf(stop), emptyList(), 0.0, 0.0, 200_000.0, 7200.0, 0L, "Ziel", 20.0)
        assertEquals(listOf(NaviTripPlan.Kind.CHARGE, NaviTripPlan.Kind.DESTINATION), rows.map { it.kind })
        assertEquals(70.0, rows[0].leavePercent!!, 1e-9)
    }

    /** I-080: the driver's own stop 300 m from a planned charger stays their stop; the charger's own waypoint is the charge. */
    @Test fun anOwnStopBesideAChargerStaysOwn() {
        val charger = Charger(at(100.0, 300.0), 300, 8, "IONITY")
        val marks = listOf(NaviStops.Mark(at(100.0), 100_000.0, 3600.0), NaviStops.Mark(at(100.0, 290.0), 100_300.0, 3610.0))
        val rows = NaviTripPlan.rows(marks, listOf(ChargePlanner.Stop(charger, 100_300.0, 12.0, 70.0, 20.0)),
            listOf(at(100.0) to "Freunde"), 0.0, 0.0, 200_000.0, 7200.0, 0L, "Ziel", 20.0)
        assertEquals(listOf(NaviTripPlan.Kind.OWN, NaviTripPlan.Kind.CHARGE, NaviTripPlan.Kind.DESTINATION), rows.map { it.kind })
        assertEquals("Freunde", rows[0].name)
    }

    /**
     * Navi I-081 ("die Zwischenziele vernünftig einspeichern … fest eingespeichert, statt so windig wiederhergestellt"): with
     * the waypoints as Mate asked for them, each is what it was asked as - however far the road put it, however near the
     * other one lies.
     */
    @Test fun whatMateAskedForDecides() {
        val charger = Charger(at(100.0, 450.0), 300, 8, "IONITY")
        val freunde = at(100.2, 100.0)
        // the charger's waypoint 450 m off, the own stop's right beside the charger's
        val marks = listOf(NaviStops.Mark(at(100.0), 100_000.0, 3600.0), NaviStops.Mark(at(100.2), 100_200.0, 3605.0))
        val vias = listOf(NaviSession.Via(charger.at, charger = true), NaviSession.Via(freunde, charger = false))
        val rows = NaviTripPlan.rows(marks, listOf(ChargePlanner.Stop(charger, 100_000.0, 12.0, 70.0, 20.0)), listOf(freunde to "Freunde"),
            0.0, 0.0, 200_000.0, 7200.0, 0L, "Ziel", 20.0, vias = vias)
        assertEquals(listOf(NaviTripPlan.Kind.CHARGE, NaviTripPlan.Kind.OWN, NaviTripPlan.Kind.DESTINATION), rows.map { it.kind })
        assertEquals("Freunde", rows[1].name)
    }

    @Test fun anOwnStopFarFromAnyChargerStaysOwn() {
        val charger = Charger(at(100.0, 2_000.0), 300, 8, "IONITY")
        val marks = listOf(NaviStops.Mark(at(100.0), 100_000.0, 3600.0))
        val rows = NaviTripPlan.rows(marks, listOf(ChargePlanner.Stop(charger, 100_000.0, 12.0, 70.0, 20.0)),
            listOf(at(100.0) to "Freunde"), 0.0, 0.0, 200_000.0, 7200.0, 0L, "Ziel", 20.0)
        assertEquals(NaviTripPlan.Kind.OWN, rows.first().kind)
    }
}
