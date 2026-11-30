// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.search

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargerIndex
import org.junit.Assert.assertEquals
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * Navi I-076 (29.11.2026: "LUV … zeigt er mir sämtliche LUV-Ziele in ganz Deutschland an … nach Entfernung sortieren …
 * Wenn ich die Adresse in Zwickau suche, dann ist das wieder was anderes"): nearest first; a town named by the query, and
 * hits in a town the query names, before the rest. Made-up places.
 */
class NaviSearchRankTest {
    private val here = Position(longitude = 10.7, latitude = 53.9)
    private fun at(km: Double) = Position(longitude = 10.7, latitude = 53.9 - km / 111.32)
    private fun hit(name: String, km: Double, town: String, settlement: Boolean = false) =
        NaviSearch.Hit(name, town, at(km), town = town, settlement = settlement)

    @Test fun theNearestFirst() {
        val hits = listOf(hit("LUV", 480.0, "08056 Zwickau"), hit("Luv", 250.0, "Hannover"), hit("LUV", 4.0, "23554 Lübeck"))
        assertEquals(listOf(4.0, 250.0, 480.0), NaviSearch.ranked(hits, "luv", here).map { Math.round(GeoMath.metres(here, it.at) / 1000.0).toDouble() })
    }

    @Test fun aTownInTheQueryComesFirst() {
        val hits = listOf(hit("LUV", 4.0, "23554 Lübeck"), hit("Luv", 480.0, "08056 Zwickau Sachsen"))
        assertEquals("Zwickau", NaviSearch.ranked(hits, "Luv Zwickau", here).first().address.substringAfter(' ').substringBefore(' '))
    }

    @Test fun aTownByItsNameStaysOnTop() {
        val hits = listOf(hit("Hamburg", 60.0, "Hamburg", settlement = true), hit("Hamburger Straße", 2.0, "23554 Lübeck"))
        assertEquals("Hamburg", NaviSearch.ranked(hits, "hamburg", here).first().name)
    }

    /** Navi I-087 ("Wenn ich Lidl ausschreibe, sagt er Suchergebnisse für Lüdinghausen"): a name found as typed stays as it is. */
    @Test fun aShopFoundAsTypedIsNoMistypedTown() {
        val found = listOf(hit("Lidl", 10.0, "07545 Gera"), hit("Lidl", 40.0, "08523 Plauen"))
        assertEquals(true, NaviSearch.foundAsTyped(found, "Lidl"))
        assertEquals("the start of a word is enough while typing", true, NaviSearch.foundAsTyped(found, "lid"))
        assertEquals(false, NaviSearch.foundAsTyped(listOf(hit("Lüdinghausen", 300.0, "59348 Lüdinghausen", settlement = true)), "Lidl"))
        assertEquals(false, NaviSearch.foundAsTyped(emptyList(), "Lidl"))
        assertEquals("each word must be there", false, NaviSearch.foundAsTyped(found, "Lidl Zwickau"))
    }
}
