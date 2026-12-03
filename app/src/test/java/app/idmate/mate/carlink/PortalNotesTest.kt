// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** System L-130: the login page's course into the log - without anything typed, and never without end. */
class PortalNotesTest {
    @Test fun `an address keeps host and path, of the query the names only`() {
        assertEquals("https://portal.example/de/login ?user,token", PortalNotes.place("https://portal.example/de/login?user=ingo%40x.de&token=abc123#top"))
        assertEquals("https://portal.example/", PortalNotes.place("https://portal.example/"))
        assertEquals("-", PortalNotes.place(null))
    }

    @Test fun `a session key in the path is left out`() {
        assertEquals("https://portal.example/s/…/accept", PortalNotes.place("https://portal.example/s/9f8a7b6c5d4e3f2a1b0c9d8e/accept"))
        assertEquals("https://portal.example/app.4f3a2b1c9d8e7f6a5b4c.js", PortalNotes.place("https://portal.example/app.4f3a2b1c9d8e7f6a5b4c.js"))
    }

    @Test fun `requests are named once, pictures and styles not at all, the first page not twice`() {
        val lines = ArrayList<String>()
        val notes = PortalNotes { lines += it }
        notes.request("GET", "https://portal.example/de", mainFrame = true)
        notes.request("GET", "https://portal.example/logo.PNG?v=3", mainFrame = false)
        notes.request("GET", "https://portal.example/site.css", mainFrame = false)
        notes.request("POST", "https://api.example/v1/session?id=77", mainFrame = false)
        notes.request("POST", "https://api.example/v1/session?id=78", mainFrame = false)
        assertEquals(listOf("request: POST https://api.example/v1/session ?id"), lines)
    }

    @Test fun `the page's word is cleaned and the lines end`() {
        val lines = ArrayList<String>()
        val notes = PortalNotes { lines += it }
        notes.fromPage("tapped button\n\"Jetzt   verbinden\"\u0000")
        assertEquals("on the page: tapped button \"Jetzt verbinden\"", lines[0])
        repeat(500) { notes.add("x".repeat(1_000)) }
        assertEquals(PortalNotes.MAX_LINES, lines.size)
        assertTrue(lines.all { it.length <= 320 })
        assertEquals("(further lines of this page left out)", lines.last())
    }

    @Test fun `the listener takes no value of a field`() {
        val js = PortalNotes.LISTENER
        assertTrue("MateNote.note(" in js)
        // the only reads of a value: a button's words - never of a text field (kept out by its kind)
        assertEquals(1, Regex("\\.value\\b").findAll(js).count())
        assertTrue("s.indexOf('input')==0||s.indexOf('textarea')==0)?''" in js)
        assertFalse("password" in js)
    }
}
