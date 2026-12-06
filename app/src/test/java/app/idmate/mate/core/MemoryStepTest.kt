// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** System I-177: Mate's own memory is said at every step of 50 MB, up or down, and what is alive is counted. */
class MemoryStepTest {
    @Test fun `a step of fifty megabytes is said, less is not`() {
        assertTrue(Memory.step(-1, 180))
        assertFalse(Memory.step(180, 229))
        assertTrue(Memory.step(180, 230))
        assertTrue(Memory.step(560, 505))
    }

    @Test fun `what is alive is counted up and down`() {
        Memory.alive("test map", true); Memory.alive("test map", true); Memory.alive("test map", false)
        assertEquals(1, Memory.live["test map"]?.get())
        Memory.alive("test map", false)
        assertEquals(0, Memory.live["test map"]?.get())
    }
}
