// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.guide.NaviFaster
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.traffic.NaviTraffic
import kotlinx.coroutines.runBlocking
import net.prototux.aare.Settings
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.spatialk.geojson.Position
import org.robolectric.RobolectricTestRunner
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.TripProgress
import uniffi.ferrostar.TripState

/**
 * Navi L-085: the times learned from junction to junction in the arrival. The route and its roads are real answers of
 * Valhalla over the made-up network of PaceMatchTest (test resource valhalla/route.json): 400 + 900 + 600 m of way 100
 * (limit 50), 3162 m of way 101 (limit 100) and a motorway, all of it one step of 6785 m in 310 s.
 */
@RunWith(RobolectricTestRunner::class)
class LearnedTimesTest {
    private val c: Context = ApplicationProvider.getApplicationContext()
    private val sample = JSONObject(javaClass.getResource("/valhalla/route.json")!!.readText())
    private val line = sample.getJSONArray("line").let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { Position(longitude = it.getDouble(1), latitude = it.getDouble(0)) } } }
    private var learned = JSONArray()
    private var code = 200
    private val server = CollectingServer { path, _ -> if (path.endsWith("trace_attributes")) 200 to sample.getString("answer") else code to JSONObject().put("abschnitte", learned).toString() }

    @Before fun setUp() { Settings(c).apply { mapServer = server.address; sharePace = true }; NaviWayTime.surcharge = 0.12 }
    @After fun tearDown() { server.close(); LearnedTimes.clear(); NaviWayTime.surcharge = NaviWayTime.START }

    private fun step(from: Int, to: Int, metres: Double, seconds: Double) = RouteStep(line.subList(from, to + 1).map { GeographicCoordinate(it.latitude, it.longitude) },
        metres, seconds, "A", emptyList(), "", emptyList(), emptyList(), null, emptyList(), null, null)
    private fun route(vararg steps: RouteStep) = Route(line.map { GeographicCoordinate(it.latitude, it.longitude) },
        BoundingBox(GeographicCoordinate(50.0, 12.0), GeographicCoordinate(50.1, 12.1)), steps.sumOf { it.distance }, emptyList(), steps.toList())
    private val whole = sample.getDouble("metres"); private val service = sample.getDouble("seconds")
    private val one get() = route(step(0, 8, whole, service), step(7, 8, 0.0, 0.0))
    /** As the service gives it: the way, both ends with 5 decimals, the seconds, the drives. */
    private fun known(way: Long, from: Int, to: Int, seconds: Double) = JSONArray(listOf(way, line[from].latitude, line[from].longitude, line[to].latitude, line[to].longitude, seconds, 4))
        .also { for (i in 1..4) it.put(i, Math.round(it.getDouble(i) * 1e5) / 1e5) }
    private fun load(r: Route) = runBlocking { assertNotNull(NaviLimits.load(c, line, r)); LearnedTimes.settled(5_000) }
    private fun at(r: Route, driven: Double): TripState.Navigating {
        var begin = 0.0; val left = r.steps.dropWhile { s -> (begin + s.distance <= driven && s.distance > 0).also { if (it) begin += s.distance } }
        val here = uniffi.ferrostar.UserLocation(r.geometry.first(), 5.0, null, java.time.Instant.EPOCH, null)
        return TripState.Navigating(0uL, here, here, left, emptyList(), TripProgress(distanceToNextManeuver = begin + left.first().distance - driven, distanceRemaining = r.distance - driven,
            durationRemaining = 0.0, durationToNextManeuver = 0.0), uniffi.ferrostar.TripSummary(0.0, 0.0, java.util.Date(0), null), uniffi.ferrostar.RouteDeviation.NoDeviation, null, null, null)
    }

    @Test fun theLearnedTimeTakesThePlaceOfTheServices() {
        val r = one
        val before = NaviWayTime.wholeS(r)
        // 900 m of way 100 at the service's 50 km/h: 65 s; learned: 100 s with the light
        learned = JSONArray(listOf(known(100, 1, 3, 100.0)))
        load(r)
        val factor = 1 + 0.12 * NaviWayTime.weight(r.steps[0])
        assertEquals(before + 100 - 65 * factor, NaviWayTime.wholeS(r), 1.5)
        // the way asked for is the way of the route, nothing else goes out
        assertEquals("""{"wege":[100,101,102]}""", server.posted.last { it.first == "/sammeln/zeiten" }.second)
        // compared with other roads it stays out
        assertEquals(before, NaviWayTime.wholeS(r, learned = false), 1e-6)
        assertEquals(0.0, NaviFaster.savedS(NaviWayTime.leftS(at(r, 0.0), learned = false), 0.0, r.steps, 0.0), 1e-6)
    }

    @Test fun theTimeLeftFallsWhereTheRoadIs() {
        val r = one
        learned = JSONArray(listOf(known(100, 1, 3, 100.0)))
        load(r)
        assertEquals(NaviWayTime.wholeS(r), NaviWayTime.leftS(at(r, 0.0)), 1e-6)
        // over the known road (400 to 1300 m) the time left falls by its 100 s, half of it in the middle
        assertEquals(100.0, NaviWayTime.leftS(at(r, 400.0)) - NaviWayTime.leftS(at(r, 1_300.0)), 1.0)
        assertEquals(50.0, NaviWayTime.leftS(at(r, 400.0)) - NaviWayTime.leftS(at(r, 850.0)), 1.0)
        // behind it nothing is known: the town of this step is over, the motorway's time as the map has it
        assertEquals(NaviWayTime.leftS(at(r, 6_000.0)), 785.0 / (105 / 3.6), 4.0)
        assertEquals(0.0, NaviWayTime.leftS(at(r, whole)), 1e-6)
    }

    @Test fun everyRoadKnownIsTheSumOfTheTimes() {
        val r = route(step(0, 4, 1_900.0, 150.0), step(4, 7, 3_162.0, 120.0), step(7, 8, 1_723.255, 60.0))
        learned = JSONArray(listOf(known(100, 0, 1, 40.0), known(100, 1, 3, 90.0), known(100, 3, 4, 50.0), known(101, 4, 7, 130.0), known(102, 7, 8, 47.0)))
        load(r)
        assertEquals(357.0, NaviWayTime.wholeS(r), 0.01)
        assertEquals(listOf(180.0, 130.0, 47.0), r.steps.map { NaviWayTime.seconds(it) }.map { Math.round(it * 10) / 10.0 })
        assertEquals(177.0, NaviWayTime.leftS(at(r, 1_900.0)), 1.0)
        // a new route over the same last steps has them at once
        assertEquals(177.0, NaviWayTime.wholeS(route(r.steps[1], r.steps[2])), 0.01)
    }

    @Test fun theOtherDirectionAndOtherRoadsDoNotCount() {
        val r = one
        val before = NaviWayTime.wholeS(r)
        learned = JSONArray(listOf(known(100, 3, 1, 500.0), known(100, 1, 4, 500.0), known(7, 1, 3, 500.0)))
        load(r)
        assertEquals(before, NaviWayTime.wholeS(r), 1e-6)
    }

    @Test fun offOrWithoutAnswerNothingChanges() {
        val r = one
        val before = NaviWayTime.wholeS(r)
        learned = JSONArray(listOf(known(100, 1, 3, 100.0)))
        code = 404      // a collecting point from before
        load(r)
        assertEquals(before, NaviWayTime.wholeS(r), 1e-6)
        code = 200; load(r)
        assertTrue(NaviWayTime.wholeS(r) > before + 20)
        // switched off: not asked any more, and what was known is gone
        Settings(c).sharePace = false
        val asked = server.posted.count { it.first == "/sammeln/zeiten" }
        load(r)
        assertEquals(asked, server.posted.count { it.first == "/sammeln/zeiten" })
        assertEquals(before, NaviWayTime.wholeS(r), 1e-6)
        assertNull(LearnedTimes.of(r.steps[0]))
    }

    /** A jam every day at the same place is in the learned time already; only what goes beyond it comes on top. */
    @Test fun theEverydayJamCountsOnce() {
        val r = one
        assertEquals(0.0, LearnedTimes.moreS(r, 0.0, whole), 0.0)
        learned = JSONArray(listOf(known(100, 1, 3, 165.0)))
        load(r)
        val more = LearnedTimes.moreS(r, 400.0, 1_300.0)
        assertEquals(165 - 65 * (1 + 0.12 * NaviWayTime.weight(r.steps[0])), more, 1.5)
        assertEquals(more / 2, LearnedTimes.moreS(r, 850.0, 5_000.0), 1.0)
        fun incident(delay: Int) = NaviTraffic.Ahead(NaviTraffic.Incident(6, line[1], delay, "jam", 2), 400.0, 1_300.0, along = true)
        try {
            NaviKeep.trafficAhead.value = listOf(incident(300))
            val said = NaviKeep.trafficDelayS(r, 0.0)
            assertTrue("$said", said > more)
            assertEquals(said - more, NaviKeep.arrivalDelayS(r, 0.0), 2.0)
            // inside the jam: the rest of it against the rest of the road
            assertEquals((said - more) / 2, NaviKeep.arrivalDelayS(r, 850.0), 3.0)
            NaviKeep.trafficAhead.value = listOf(incident(70))
            assertEquals(0.0, NaviKeep.arrivalDelayS(r, 0.0), 1e-6)
        } finally { NaviKeep.trafficAhead.value = emptyList() }
    }

    /** The preview: the driver's own pace changes the time only where none is known. */
    @Test fun thePaceOfThePreviewStaysOffTheKnownRoads() {
        val track = ChargePlanner.Track(emptyList(), DoubleArray(0), DoubleArray(0), DoubleArray(0))
        val d = PreviewDrive.measure(4, { _, _, _ -> 50.0 }) { fn -> track.also { for (m in listOf(1_000.0, 2_000.0, 3_000.0)) fn(m, line[0], 100.0) } }
        assertEquals(108.0, d.seconds(0.0), 1e-6)
        assertEquals(54.0, d.without(listOf(500.0 to 1_000.0, 1_500.0 to 2_500.0)).seconds(0.0), 1e-6)
        assertEquals(0.0, d.without(listOf(0.0 to 3_000.0)).seconds(0.0), 1e-6)
        assertEquals(36.0, d.without(listOf(1_000.0 to 2_000.0)).secondsAt(2_000.0, 0.0), 1e-6)
    }
}
