// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** I-188: one entry is one line, the areas of reroute and speech, the Wi-Fi only as a mark, a level always. */
class DiagLogLinesTest {
    @Test fun anEntryOverSeveralLinesStaysOne() {
        DiagLog.add("places: places.json not readable - Value {\n  \"name\": \"x\"\r\n} of type")
        val last = DiagLog.lines.value.last()
        assertFalse(last.contains('\n') || last.contains('\r'))
        assertTrue(last, last.endsWith("not readable - Value { \"name\": \"x\" } of type"))
    }

    @Test fun rerouteIsNaviSpeechIsVoice() {
        assertEquals("NAVI", DiagLog.area("reroute: refused (400)"))
        assertEquals("VOICE", DiagLog.area("speech: system recognition"))
    }

    @Test fun theWifiOnlyAsAMark() {
        val mark = DiagLog.wifi("Mein Auto 1234")
        assertTrue(mark, mark.matches(Regex("Wi-Fi #[0-9a-f]{4}")))
        assertEquals(mark, DiagLog.wifi("Mein Auto 1234"))
        assertFalse(mark == DiagLog.wifi("Anderes WLAN"))
    }

    @Test fun oldLinesGetALevelFromTheirWords() {
        assertEquals(DiagLog.Level.ERROR, DiagLog.parse("18/11 17:58:05  session failed: EIO").level)
        assertEquals(DiagLog.Level.INFO, DiagLog.parse("18/11 18:07:11  car call availability: false").level)
    }

    @Test fun noPingNoteWithoutPings() {
        val d = DiagLog.digest(listOf("19/11 08:01:02  WARN  AUDIO  music after a prompt: still low"), "2.5.63")
        assertTrue(d, d.contains("· 1 lines\n") || d.contains("· 1 lines ·"))
        assertFalse(d.contains("pings left out"))
    }
}
