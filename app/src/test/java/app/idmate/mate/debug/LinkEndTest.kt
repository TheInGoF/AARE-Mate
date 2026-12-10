// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.debug

import net.prototux.aare.DiagLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** System I-197: the link lost with the car in P is the car switched off - plain lines, no drop; in any other gear an error as before. */
class LinkEndTest {
    private val failed = "session failed: read failed (last in 231 ms ago, last out 1018 ms ago, slowest write 16 ms, 0 queued): read failed: EIO (I/O error)"

    @Before fun fresh() = LinkEnd.forget()

    @Test fun switchedOffInParkIsAPlainEnd() {
        LinkEnd.seen(failed, 1_000) { true }
        val (text, level) = LinkEnd.told(failed, 1_000)
        assertEquals(DiagLog.Level.INFO, level)
        assertTrue(text, text.endsWith(LinkEnd.SUFFIX))
        // the two lines after it belong to the same end
        assertEquals(DiagLog.Level.INFO, LinkEnd.told("session closed: read failed", 1_050).second)
        assertEquals(DiagLog.Level.INFO, LinkEnd.told("disconnected: read failed", 1_900).second)
        // other lines stay as they are
        assertNull(LinkEnd.told("disconnected: no version request from head unit", 1_900).second)
        assertEquals("USB: head unit back after 1503 ms", LinkEnd.told("USB: head unit back after 1503 ms", 2_500).first)
        // and a loss long after is a new one
        assertNull(LinkEnd.told("disconnected: read failed", 9_000).second)
    }

    @Test fun lostWhileDrivingStaysAnError() {
        LinkEnd.seen(failed, 1_000) { false }
        val (text, level) = LinkEnd.told(failed, 1_000)
        assertNull(level)
        assertEquals(failed, text)
        assertEquals(DiagLog.Level.ERROR, DiagLog.levelOf(text))
    }

    @Test fun aLossWhileDrivingRightAfterOneInParkIsAnError() {
        LinkEnd.seen(failed, 1_000) { true }
        LinkEnd.seen("session failed: write failed (a write blocked for 11 ms): write failed: EIO (I/O error)", 3_000) { false }
        assertNull(LinkEnd.told("disconnected: write failed", 3_100).second)
    }

    @Test fun theGearIsAskedOnlyForALostLink() {
        var asked = 0
        LinkEnd.seen("session failed: head unit silent for 61000 ms (last in 61000 ms ago)", 1_000) { asked++; true }
        LinkEnd.seen("closing usb failed", 1_000) { asked++; true }
        assertEquals(0, asked)
        assertFalse(LinkEnd.isLoss("session failed: head unit silent for 61000 ms"))
        assertTrue(LinkEnd.isLoss("session closed: write failed"))
    }

    @Test fun noDropInTheLogsHead() {
        val d = DiagLog.digest(listOf(
            "07/12 18:08:09  INFO  CONN   $failed${LinkEnd.SUFFIX}",
            "08/12 09:15:00  ERROR CONN   $failed",
        ), "2.5.69")
        assertTrue(d, d.contains("Drops 1 ·"))
    }
}
