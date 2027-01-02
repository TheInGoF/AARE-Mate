// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import app.idmate.mate.core.GeoMath
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.spatialk.geojson.Position
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Navi L-088: TomTom's reports placed along a route, their end read, and the day's calls counted by kind. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NaviIncidentsTest {
    /** 60 km to the north, a point every 50 m. */
    private val line = (0..1200).map { north(it * 50.0) }
    private val cum = DoubleArray(line.size).also { for (i in 1 until line.size) it[i] = it[i - 1] + GeoMath.metres(line[i - 1], line[i]) }
    private fun north(m: Double, eastM: Double = 0.0) = Position(longitude = 12.0 + eastM / (111_320.0 * Math.cos(Math.toRadians(51.0))), latitude = 51.0 + m / 111_320.0)
    private fun report(kind: Int, pts: List<Position>, more: String = "") =
        """{"geometry":{"type":"LineString","coordinates":[${pts.joinToString(",") { "[${it.longitude},${it.latitude}]" }}]},"properties":{"iconCategory":$kind,"magnitudeOfDelay":4,"roadNumbers":["A9","E51"],"events":[{"description":"Gesperrt"}]$more}}"""
    private fun place(vararg r: String) = NaviIncidents.place(JSONArray("[${r.joinToString(",")}]"), line, cum)
    private fun stretch(from: Double, to: Double, eastM: Double = 0.0) = (0..10).map { north(from + (to - from) * it / 10, eastM) }

    @Test fun aReportOnTheWayIsPlaced() {
        val a = place(report(8, stretch(40_000.0, 43_000.0, 8.0), ""","endTime":"2027-01-02T16:25:46Z","delay":null""")).single()
        assertEquals(40_000.0, a.alongM, 60.0); assertEquals(43_000.0, a.endM, 60.0)
        assertTrue(a.along); assertEquals("A9", a.incident.road); assertNull(a.incident.delayS)
        assertEquals(java.time.Instant.parse("2027-01-02T16:25:46Z").toEpochMilli(), a.incident.endsAtMs)
    }

    @Test fun besideAcrossAndAgainstItAreNot() {
        assertTrue(place(report(8, stretch(40_000.0, 43_000.0, 40.0))).isEmpty())
        assertTrue("the other way", place(report(8, stretch(43_000.0, 40_000.0))).isEmpty())
        assertTrue("crossing", place(report(8, (0..10).map { north(30_000.0, it * 30.0) })).isEmpty())
        assertFalse("an exit: begins on it, leaves it", place(report(8, (0..10).map { north(30_000.0 + it * 60.0, it * 20.0) })).single().along)
    }

    @Test fun theEndMayBeMissing() {
        assertNull(place(report(6, stretch(1_000.0, 2_000.0))).single().incident.endsAtMs)
        assertNull(place(report(6, stretch(1_000.0, 2_000.0), ""","endTime":null""")).single().incident.endsAtMs)
        assertNull(place(report(6, stretch(1_000.0, 2_000.0), ""","endTime":"soon"""")).single().incident.endsAtMs)
        assertTrue("endTime" in NaviIncidents.fields(true)); assertFalse("endTime" in NaviIncidents.fields(false))
    }

    /** The stretches asked for follow each other without a gap: a report is never lost between two of them. */
    @Test fun theStretchesAskedForCoverTheWholeWay() {
        val long = (0..6000).map { north(it * 50.0) }   // 300 km
        val parts = NaviClosures.chunks(long)
        assertEquals(5, parts.size)
        var first = 0
        for (c in parts) { assertEquals(long[first], c.first()); first += c.size - 1; assertEquals(long[first], c.last()) }
        assertEquals(long.size - 1, first)
    }

    private val app get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    @After fun clear() { app.getSharedPreferences("tomtom_budget", 0).edit().clear().commit() }

    @Test fun reportsAndTilesAreCountedApart() {
        assertEquals(TomTomBudget.Kind.TILES, TomTomBudget.kindOf("/verkehr/traffic/map/4/tile/flow/relative/12/2200/1343.pbf"))
        assertEquals(TomTomBudget.Kind.MESSAGES, TomTomBudget.kindOf("/verkehr/traffic/services/5/incidentDetails"))
        repeat(TomTomBudget.TIGHT) { TomTomBudget.count(app, TomTomBudget.Kind.TILES) }
        assertFalse(TomTomBudget.tight(app))
        repeat(TomTomBudget.TIGHT) { TomTomBudget.count(app, TomTomBudget.Kind.MESSAGES) }
        assertTrue(TomTomBudget.tight(app)); assertFalse(TomTomBudget.exhausted(app, TomTomBudget.Kind.MESSAGES))
        repeat(TomTomBudget.Kind.MESSAGES.limit - TomTomBudget.TIGHT) { TomTomBudget.count(app, TomTomBudget.Kind.MESSAGES) }
        assertTrue(TomTomBudget.exhausted(app, TomTomBudget.Kind.MESSAGES))
        assertFalse("the colours go on", TomTomBudget.exhausted(app, TomTomBudget.Kind.TILES))
        assertEquals(TomTomBudget.TIGHT, TomTomBudget.used(app, TomTomBudget.Kind.TILES))
    }

    @Test fun aNewMonthStartsAtNothing() {
        app.getSharedPreferences("tomtom_budget", 0).edit().putString("day", "2026-12-31").putInt("MESSAGES", 1999).putInt("TILES", 9000).putInt("count", 2000).commit()
        assertEquals(0, TomTomBudget.used(app, TomTomBudget.Kind.MESSAGES))
        TomTomBudget.count(app, TomTomBudget.Kind.MESSAGES)
        assertEquals(1, TomTomBudget.used(app, TomTomBudget.Kind.MESSAGES)); assertEquals(0, TomTomBudget.used(app, TomTomBudget.Kind.TILES))
    }

    /** O-026: the allowances are a month's. The count of the day before the update begins the month, a later day goes on with it. */
    @Test fun theMonthGoesOnOverItsDays() {
        val first = java.time.LocalDate.now().withDayOfMonth(1)
        app.getSharedPreferences("tomtom_budget", 0).edit().putString("day", first.toString()).putInt("MESSAGES", 300).commit()
        assertEquals(300, TomTomBudget.used(app, TomTomBudget.Kind.MESSAGES))
        TomTomBudget.count(app, TomTomBudget.Kind.MESSAGES)
        assertEquals(301, TomTomBudget.used(app, TomTomBudget.Kind.MESSAGES))
        app.getSharedPreferences("tomtom_budget", 0).edit().putString("month", first.minusMonths(1).toString().take(7)).commit()
        assertEquals(0, TomTomBudget.used(app, TomTomBudget.Kind.MESSAGES))
    }
}
