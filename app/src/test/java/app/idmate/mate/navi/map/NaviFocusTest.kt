// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Navi I-114: the car's arrow is not under the tiles at the bottom left, whatever the split. The sizes are the car
 * screen's in the map's measure: 1678 dp wide in full, 732 high; the tiles 450 wide (620 with a stop's line) and up to 450
 * from the top.
 */
class NaviFocusTest {
    private val h = 732f
    private val top = 450f
    private val half = ARROW.value / 2

    private fun clear(w: Float, right: Float) {
        val pad = NaviFocus.pad(w, h, right, top)
        val (x, y) = NaviFocus.at(w, h, pad)
        val beside = x - half >= right + 15.9f
        val above = y + half * 0.75f <= top - 15.9f
        assertTrue("map $w, tiles to $right: the car at $x/$y is under the tiles", beside || above)
        assertTrue("the car at $x stays on the map of $w", x + half <= w && x - half >= 0f)
        assertTrue("the car at $y stays below the turn card's room", y >= FOCUS_TOP.value - 0.1f)
    }

    @Test fun fullScreenStaysAsItWas() {
        assertEquals(NaviFocus.NONE, NaviFocus.pad(1678f, h, 450f, top))
        // and no tiles at all (no trip, a panel open)
        assertEquals(NaviFocus.NONE, NaviFocus.pad(1110f, h, 0f, h))
    }

    @Test fun twoThirdsWithTheShortTileStaysInTheMiddle() {
        assertEquals(NaviFocus.NONE, NaviFocus.pad(1110f, h, 450f, top))
    }

    @Test fun besideTheTilesWhereTheMapHasRoom() {
        // two thirds with a stop's line on the tile, and the half split
        for ((w, right) in listOf(1110f to 620f, 834f to 450f, 834f to 560f)) {
            val pad = NaviFocus.pad(w, h, right, top)
            assertTrue("moved right, not up", pad.start > 0f && pad.bottom == 0f)
            clear(w, right)
        }
    }

    @Test fun aboveTheTilesInANarrowSplit() {
        // a third and a quarter: no room beside the tiles
        for (w in listOf(555f, 415f)) {
            val pad = NaviFocus.pad(w, h, 450f, top)
            assertTrue("moved up, not right", pad.bottom > 0f && pad.start == 0f)
            clear(w, 450f)
        }
    }

    @Test fun everyWidthIsClear() {
        var w = 380f
        while (w <= 1700f) { clear(w, 450f); clear(w, 620f); w += 10f }
    }

    @Test fun tallTilesLeaveTheCameraAStrip() {
        // tiles up to the turn card's room: the padding never takes the whole height
        val pad = NaviFocus.pad(415f, h, 450f, 300f)
        assertTrue("top and bottom leave a strip", FOCUS_TOP.value + pad.bottom <= h - 47.9f)
        assertTrue(NaviFocus.at(415f, h, pad).second >= FOCUS_TOP.value)
    }

    @Test fun thePaddingGlides() {
        assertEquals(32f, NaviFocus.glide(0f, 126f, 100), 0.01f)
        assertEquals(126f, NaviFocus.glide(120f, 126f, 100), 0.01f)
        assertEquals(88f, NaviFocus.glide(120f, 0f, 100), 0.01f)
        // a long gap between two steps does not jump all the way
        assertEquals(64f, NaviFocus.glide(0f, 500f, 5_000), 0.01f)
    }

    @Test fun smallMapAlwaysContainsTheArrow() {
        for (height in listOf(280f, 320f, 360f, 400f, 480f, 600f, 732f)) {
            for (width in 240..1680 step 24) {
                val pad = NaviFocus.pad(width.toFloat(), height, 0f, height)
                val (x, y) = NaviFocus.at(width.toFloat(), height, pad)
                assertTrue("Kartenhöhe $height dp, Pfeilmitte bei $y dp", y in half..(height - half))
                assertTrue(x in half..(width - half))
            }
        }
    }

    @Test fun paddingFromThePreviousWindowIsBoundedImmediately() {
        val old = NaviFocus.pad(1000f, h, 780f, 450f)
        val start = NaviFocus.glide(old.start, 0f, 16L).coerceAtMost(NaviFocus.limitStart(240f))
        val bottom = NaviFocus.glide(300f, 0f, 16L).coerceAtMost(NaviFocus.limitBottom(280f))
        val (x, y) = NaviFocus.at(240f, 280f, NaviFocus.Pad(start, bottom))
        assertTrue(x in half..(240f - half))
        assertTrue(y in half..(280f - half))
    }
}
