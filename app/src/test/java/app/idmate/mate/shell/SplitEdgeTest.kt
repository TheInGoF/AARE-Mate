// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import org.junit.Assert.assertEquals
import org.junit.Test

/** System L-149: the split's bar drawn to an edge ends the split; between, the nearest step as before. */
class SplitEdgeTest {
    @Test fun theStepsStay() {
        assertEquals(0.25f, shareOrEdge(0.2f, SHARES), 0.001f)
        assertEquals(0.75f, shareOrEdge(0.8f, SHARES), 0.001f)
        assertEquals(0.5f, shareOrEdge(0.52f, SHARES), 0.001f)
    }

    @Test fun pastTheOuterStepsTheEdge() {
        assertEquals(FULL, shareOrEdge(0.9f, SHARES), 0f)
        assertEquals(FULL, shareOrEdge(1f, SHARES), 0f)
        assertEquals(NONE, shareOrEdge(0.1f, SHARES), 0f)
        assertEquals(NONE, shareOrEdge(0f, SHARES), 0f)
        // halfway between ¾ and the edge counts as the edge, just before it as ¾
        assertEquals(FULL, shareOrEdge(FULL_AT, SHARES), 0f)
        assertEquals(0.75f, shareOrEdge(FULL_AT - 0.01f, SHARES), 0.001f)
    }

    /** A navigation app that needs two thirds keeps them in the split, and may still go full or give way to the player. */
    @Test fun theLeastShareInTheSplitOnly() {
        assertEquals(2f / 3, shareOrEdge(0.3f, SHARES, min = 2f / 3), 0.001f)
        assertEquals(NONE, shareOrEdge(0.05f, SHARES, min = 2f / 3), 0f)
        assertEquals(FULL, shareOrEdge(0.95f, SHARES, min = 2f / 3), 0f)
    }

    /** The cinema's field: the picture full, or the field closed. */
    @Test fun theCinemasField() {
        assertEquals(2f / 3, shareOrEdge(0.8f, CINEMA_SHARES, fallback = CINEMA_SHARE), 0.001f)
        assertEquals(FULL, shareOrEdge(0.9f, CINEMA_SHARES, fallback = CINEMA_SHARE), 0f)
        assertEquals(NONE, shareOrEdge(0.1f, CINEMA_SHARES, fallback = CINEMA_SHARE), 0f)
    }
}
