// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.route.NaviTripPlan.Kind
import app.idmate.mate.navi.route.NaviTripPlan.Row
import app.idmate.mate.navi.search.Places
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

class PreviewStopsTest {
    private val end = Places.Place("end", "", "Ziel", "", 52.0, 13.0)
    private val picked = Places.Place("via", "friends", "Halt", "", 52.0, 11.0)

    @Test fun addingASecondStopFromTheMapKeepsTheDestination() {
        val first = PreviewChoice(picked, Purpose.STOP, end, resuming = false)
        assertTrue(first.stop)
        assertEquals("friends", first.panel.sourceCategory)
        val pin = NaviStep.Pick(point(12.0), fromPreview = first.panel.place)
        assertEquals(end, pin.fromPreview)
    }

    @Test fun returningFromOptionsDoesNotAddTheReplacementAgain() {
        val back = PreviewChoice(end, Purpose.STOP, end, resuming = true)
        assertFalse(back.stop)
        assertEquals(end, back.destination)
    }

    private fun point(lon: Double) = Position(longitude = lon, latitude = 52.0)
    private val charger = Charger(point(10.0), 250, 6, "Tesla")
    private val auto = Row(Kind.CHARGE, "Tesla", 0L, 500.0, charger = charger)
    private val mine = point(11.001) to "Eigener Halt"
    private val ownCharge = Row(Kind.CHARGE, "Ladepark", 0L, 1000.0, charger = Charger(point(11.0), 200, 8, "IONITY"), ownStop = mine)
    private val stop = Row(Kind.OWN, "Halt", 0L, 2000.0, at = point(12.0))
    private val dest = Row(Kind.DESTINATION, "Ziel", 0L, 3000.0, at = point(13.0))

    @Test fun keepingMyChargingStopAlsoKeepsEarlierPlannedChargersExactlyOnce() {
        val order = listOf(mine, dest.at!! to dest.name, stop.at!! to stop.name)
        val edit = reorderedStops(listOf(auto, ownCharge, stop, dest), order)!!
        assertEquals(listOf(charger), edit.fixed)
        assertEquals(listOf(charger.at, mine.first, dest.at), edit.via)
    }

    @Test fun draggingAChargerMakesEveryChargerExplicitWithoutDuplicates() {
        val moved = Row(Kind.CHARGE, "B", 0L, 2400.0, charger = Charger(point(12.5), 150, 6, "Tesla"))
        val order = listOf(auto, stop, dest, moved).mapNotNull { it.place(true, destination = true) }
        val edit = reorderedStops(listOf(auto, stop, moved, dest), order)!!
        assertTrue(edit.fixed.isEmpty())
        assertEquals(listOf(charger.at, stop.at, dest.at), edit.via)
    }
}
