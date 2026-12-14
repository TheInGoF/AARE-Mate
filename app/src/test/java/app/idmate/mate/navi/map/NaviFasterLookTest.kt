// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import app.idmate.mate.navi.route.NaviRouteDiff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/** Navi L-078: where the map shows the two roads - clear of the turn card, the tiles and the card of the two roads. */
class NaviFasterLookTest {
    private val h = 732f

    private fun free(w: Float, f: NaviFasterLook.Frame) = (w - f.start - f.end) to (h - f.top - f.bottom)

    @Test fun fullScreenAndTwoThirdsBesideTheCards() {
        for (w in listOf(1678f, 1110f)) {
            val f = NaviFasterLook.frame(w, h, turnRight = 16f + cardWidth(androidx.compose.ui.unit.Dp(w)).value, tilesRight = 470f, tilesTop = 450f,
                cardBottom = 290f, endRoom = 64f, bottomRoom = 112f)
            // right of the turn card and the tiles, below the card of the two roads
            assertTrue(f.start >= 496f && f.top >= 290f && f.bottom >= 112f && f.end >= 64f)
            val (fw, fh) = free(w, f)
            assertTrue("free $fw x $fh on $w", fw >= 280f && fh >= 200f)
        }
    }

    @Test fun aNarrowSplitBetweenTheCardsAndTheTiles() {
        // a third: no room beside the tiles - the stretch over the whole width, between the cards at the top and the tiles
        val w = 555f
        val f = NaviFasterLook.frame(w, h, turnRight = 16f + cardWidth(androidx.compose.ui.unit.Dp(w)).value, tilesRight = 470f, tilesTop = 560f,
            cardBottom = 290f, endRoom = 16f, bottomRoom = 112f)
        assertTrue(f.start < 100f && f.top >= FOCUS_TOP.value && f.bottom >= h - 560f)
        val (fw, fh) = free(w, f)
        assertTrue("free $fw x $fh", fw >= 400f && fh >= 120f)
    }

    @Test fun nothingFitsStillGivesAPlace() {
        val f = NaviFasterLook.frame(400f, 300f, 336f, 380f, 150f, 280f, 16f, 112f)
        val (fw, fh) = (400f - f.start - f.end) to (300f - f.top - f.bottom)
        assertTrue("free $fw x $fh", fw > 0f && fh > 0f)
    }

    @Test fun theBoxHoldsBothRoadsWithAir() {
        fun at(kmEast: Double, kmNorth: Double = 0.0) = Position(longitude = 10.0 + kmEast / 67.0, latitude = 53.0 + kmNorth / 111.32)
        val d = NaviRouteDiff.Diff(0.0, 10_000.0, 0.0, 12_000.0, (0..10).map { at(it.toDouble()) }, (0..10).map { at(it.toDouble(), 3.0) })
        val b = NaviFasterLook.box(d)
        assertTrue(b.west < 10.0 && b.east > 10.0 + 10 / 67.0 && b.south < 53.0 && b.north > 53.0 + 3 / 111.32)
        // two short roads close together: never nearer than 1.5 km across
        val small = NaviRouteDiff.Diff(0.0, 300.0, 0.0, 300.0, listOf(at(0.0), at(0.3)), listOf(at(0.0, 0.1), at(0.3, 0.1)))
        val s = NaviFasterLook.box(small)
        assertEquals(1_500.0, (s.north - s.south) * 111_320.0, 30.0)
    }
}
