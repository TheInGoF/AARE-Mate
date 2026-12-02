// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.search

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Navi L-065 (IDMate L-018): what Mate sends IDmate's route planner of its places, and that nothing goes without an access. */
@RunWith(RobolectricTestRunner::class)
class PlacesToIdmateTest {
    private val now = 1_800_000_000_000L
    private val day = 24 * 3600_000L

    @Test fun theListsAndPlacesWithHowOftenLately() {
        val book = Places.Book(listOf(Places.Category("w", "Arbeit", "work"), Places.Category("p", "Privat", "home")), listOf(
            Places.Place("1", "p", "Daheim", "Weg 2", 52.3, 13.3, listOf(now - 40 * day, now - 2 * day, now - day), home = true, wallbox = true),
            Places.Place("2", "w", "Büro", "", 53.5, 9.9, pinned = true)))
        val j = PlacesToIdmate.json(book, now)
        val cats = j.getJSONArray("categories")
        assertEquals(2, cats.length())
        assertEquals("Arbeit", cats.getJSONObject(0).getString("name"))
        assertFalse("the icon stays on the device", cats.getJSONObject(0).has("icon"))
        val home = j.getJSONArray("places").getJSONObject(0)
        assertEquals("Daheim", home.getString("name")); assertEquals("Weg 2", home.getString("address"))
        assertEquals(52.3, home.getDouble("lat"), 1e-9); assertEquals("p", home.getString("category"))
        assertTrue(home.getBoolean("home")); assertEquals(2, home.getInt("uses"))       // the visit of 40 days ago is too old
        assertFalse("when the visits were stays on the device", home.has("visits"))
        val office = j.getJSONArray("places").getJSONObject(1)
        assertTrue(office.getBoolean("pinned")); assertEquals(0, office.getInt("uses"))
    }

    @Test fun withoutAnAccessNothingGoesAndNothingIsNoted() {
        val c = ApplicationProvider.getApplicationContext<Context>()
        PlacesToIdmate.send(c)
        assertFalse(c.getSharedPreferences("places_idmate", Context.MODE_PRIVATE).contains("hash"))
    }
}
