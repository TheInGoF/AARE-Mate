// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.navi.route.CollectingServer
import net.prototux.aare.Settings
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.spatialk.geojson.Position
import org.robolectric.RobolectricTestRunner

/** Navi L-027: a sign corrected by the driver - shown from there on, kept for the next drive, reported once. */
@RunWith(RobolectricTestRunner::class)
class SignFixesTest {
    private val c: Context = ApplicationProvider.getApplicationContext()
    private val server = CollectingServer()
    private fun p(north: Double) = Position(longitude = 12.0, latitude = 50.0 + north / 111_320.0)
    /** 4 km north: way 7 with limit 100 for 3 km (points at 0, 1000, 2500), then way 8 with limit 50. */
    private val points = listOf(p(0.0), p(1000.0), p(2500.0), p(3000.0), p(4000.0))
    private fun map(first: Int = 100) = NaviLimits(points, intArrayOf(first, first, first, 50, 50), null, longArrayOf(7, 7, 7, 8, 8))
    private val signs get() = server.posted.map { JSONObject(it.second) }

    @Before fun setUp() { Settings(c).mapServer = server.address; c.getSharedPreferences("sign_fixes", 0).edit().clear().commit() }
    @After fun tearDown() = server.close()

    private fun waitFor(n: Int) {
        val until = System.currentTimeMillis() + 10_000
        while (signs.size < n && System.currentTimeMillis() < until) Thread.sleep(20)
        assertEquals(n, signs.size)
    }

    private fun tap(at: Double, kmh: Int, on: NaviLimits = map().corrected(SignFixes.list(c))): NaviLimits {
        SignFixes.choose(c, on.placeAt(at)!!, kmh)
        return on.corrected(SignFixes.list(c))
    }

    @Test fun holdsFromThereToTheEndOfTheWay() {
        val l = tap(1500.0, 70)
        assertEquals(listOf(100, 100, 70, 70, 50), listOf(200.0, 1490.0, 1510.0, 2990.0, 3010.0).map { l.along(it) })
        waitFor(1)
        assertEquals("/sammeln/schild", server.posted.single().first)
        signs.single().let { s ->
            assertEquals(listOf(100, 70, 7, 0), listOf("alt", "neu", "weg", "richtung").map { s.getInt(it) })
            assertEquals(p(1500.0).latitude, s.getDouble("lat"), 1e-5)
            // nothing of the time or the device
            assertEquals(setOf("lat", "lon", "richtung", "weg", "alt", "neu", "kennung"), s.keys().asSequence().toSet())
        }
    }

    @Test fun onlyInThisDirectionAndOnlyWhileTheMapIsWrong() {
        tap(1500.0, 70)
        val back = NaviLimits(points.reversed(), intArrayOf(50, 100, 100, 100, 100), null, longArrayOf(8, 7, 7, 7, 7))
        assertEquals(100, back.corrected(SignFixes.list(c)).along(2000.0))
        // OpenStreetMap was put right meanwhile (80): the map counts again
        assertEquals(80, map(80).corrected(SignFixes.list(c)).along(2000.0))
    }

    @Test fun chosenAgainReplacesTheReport() {
        tap(1500.0, 70); waitFor(1)
        val l = tap(1600.0, 80); waitFor(2)
        assertEquals(80, l.along(1550.0))
        assertEquals(1, SignFixes.list(c).size)
        assertEquals(signs[0].getString("kennung"), signs[1].getString("kennung"))
        assertEquals(80, signs[1].getInt("neu"))
    }

    @Test fun takenBack() {
        tap(1500.0, 70); waitFor(1)
        val l = tap(1550.0, 100); waitFor(2)
        assertEquals(100, l.along(1600.0))
        assertTrue(SignFixes.list(c).isEmpty())
        assertEquals(signs[1].getInt("alt"), signs[1].getInt("neu"))
        assertEquals(signs[0].getString("kennung"), signs[1].getString("kennung"))
    }

    /** Works for a part of the way: 70 from one sign, the map's 100 again from the next - the report of the first stays. */
    @Test fun endedFurtherOn() {
        tap(1100.0, 70); waitFor(1)
        val l = tap(2200.0, 100)
        assertEquals(listOf(70, 100), listOf(2000.0, 2300.0).map { l.along(it) })
        Thread.sleep(200)
        assertEquals(1, signs.size)
    }

    @Test fun theMapIsRight() { val l = tap(1500.0, 100); assertEquals(100, l.along(1600.0)); assertTrue(SignFixes.list(c).isEmpty()) }

    @Test fun unknownToTheMapAndNoLimit() {
        val l = tap(500.0, NaviLimits.UNLIMITED, map(0))
        assertEquals(listOf(null, NaviLimits.UNLIMITED), listOf(400.0, 600.0).map { l.along(it) })
        waitFor(1)
        assertEquals(listOf(0, -1), listOf("alt", "neu").map { signs.single().getInt(it) })
    }

    @Test fun waitsWithoutTheServer() {
        server.answer = { _, _ -> 502 to "" }
        tap(1500.0, 70); waitFor(1)
        Thread.sleep(100)
        server.answer = { _, _ -> 201 to "" }
        SignFixes.flush(c); waitFor(2)
        Thread.sleep(200)
        SignFixes.flush(c); Thread.sleep(200)
        assertEquals(2, signs.size)
    }
}
