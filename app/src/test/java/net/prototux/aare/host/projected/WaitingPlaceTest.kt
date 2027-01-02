// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host.projected

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** System I-202: a place waits a minute for Google Maps to come up, not for hours - and only the newest. */
class WaitingPlaceTest {
    private val place = WaitingPlace<String>()
    private val seen = mutableListOf<String>()
    private fun take(nowMs: Long) = place.take(nowMs, dropped = { seen += "dropped" }) { seen += it }

    @Test fun freshIsHandedOverOnce() {
        place.put("A", 1_000)
        take(1_000 + PLACE_WAITS_MS)
        take(1_000 + PLACE_WAITS_MS)
        assertEquals(listOf("A"), seen)
    }

    @Test fun tooOldIsDropped() {
        place.put("A", 1_000)
        take(1_001 + PLACE_WAITS_MS)
        take(1_002)
        assertEquals("dropped, and gone for good", listOf("dropped"), seen)
    }

    /** The newer one counts, with its own time. */
    @Test fun theNewerTakesItsPlace() {
        place.put("A", 0)
        place.put("B", 50_000)
        take(100_000)
        take(100_000)
        assertEquals(listOf("B"), seen)
    }

    /** Handed over directly, or the car gone: nothing comes after it. */
    @Test fun clearedNothingComes() {
        place.put("A", 0)
        place.clear()
        take(1)
        assertEquals(emptyList<String>(), seen)
    }

    @Test fun theLimit() {
        assertTrue(placeStillWanted(5, 5))
        assertTrue(placeStillWanted(0, 60_000))
        assertFalse(placeStillWanted(0, 60_001))
        assertFalse("a clock that ran back", placeStillWanted(5, 4))
    }
}
