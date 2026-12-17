// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.navi.traffic.NaviJams
import app.idmate.mate.navi.traffic.NaviTraffic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Navi I-091 (02.12.2026: "auf einer 20-Minuten-Route bestimmt 10 Minuten später ... es ist ja auch nicht jede Ampel
 * rot"): the route service's time with a share more on town roads, learned from the drives - and the jams counted in
 * the arrival as the map names them.
 */
@RunWith(RobolectricTestRunner::class)
class NaviWayTimeTest {
    @After fun back() { NaviWayTime.surcharge = NaviWayTime.START }

    @Test fun theSurchargeCountsOnTownRoadsOnly() {
        assertEquals(1.0, NaviWayTime.weight(30.0), 1e-9)
        assertEquals(1.0, NaviWayTime.weight(50.0), 1e-9)
        assertEquals(0.5, NaviWayTime.weight(70.0), 1e-9)
        assertEquals(0.0, NaviWayTime.weight(90.0), 1e-9)
        assertEquals(0.0, NaviWayTime.weight(130.0), 1e-9)
        // a step of 500 m in 45 s is 40 km/h; a ferry and a step without a time take none
        assertEquals(1.0, NaviWayTime.weight(500.0, 45.0), 1e-9)
        assertEquals(0.0, NaviWayTime.weight(500.0, 45.0, ferry = true), 1e-9)
        assertEquals(0.0, NaviWayTime.weight(500.0, 0.0), 1e-9)
    }

    @Test fun theNineDrivesOfTheLogsGiveTheStartValue() {
        // 22.-27.11.2026, roads planned slower than 70 km/h: 185.5 min on the clock against 167.6 min of the route service
        val seen = NaviWayTime.seen(185.5 * 60, 200.0 * 60, 167.6 * 60)!!
        assertEquals(NaviWayTime.START, seen, 0.015)
    }

    @Test fun aDriveTooShortTellsNothingAndAJamIsNotTheTownsState() {
        assertNull(NaviWayTime.seen(200.0, 180.0, 180.0))                 // 3 min of the service's time
        assertNull(NaviWayTime.seen(70.0, 1_200.0, 60.0))                 // a motorway trip: one minute on slow roads
        assertEquals(0.60, NaviWayTime.seen(3_000.0, 1_200.0, 1_200.0)!!, 1e-9)   // 30 min more on 20: counted as 60 % at most
        assertEquals(-0.10, NaviWayTime.seen(900.0, 1_200.0, 1_200.0)!!, 1e-9)
    }

    /** A drive in steps of a second: [seconds] on a road of [weight], the service's time falling by [pace] of the clock. */
    private fun NaviWayTime.Drive.drive(seconds: Int, weight: Double, pace: Double) = repeat(seconds) { tick(1.0, pace, weight, standing = false) }
    private fun NaviWayTime.Drive.stand(seconds: Int, weight: Double) = repeat(seconds) { tick(1.0, 0.0, weight, standing = true) }

    /** Navi I-094: only the town's roads are set against each other - a motorway driven faster than planned says nothing of them. */
    @Test fun aFastMotorwayDoesNotPullTheTownsSurchargeDown() {
        val d = NaviWayTime.Drive()
        // ten minutes of the service's time through town, taken 12 % slower: driving, and five lights of 14 s
        d.drive(602, 1.0, 600.0 / 602); d.stand(70, 1.0)
        // then half an hour of the service's time on the motorway in 27 minutes
        d.drive(1_620, 0.0, 1_800.0 / 1_620)
        assertEquals(0.12, d.seen()!!, 0.001)
        assertEquals(2_400.0, d.serviceS, 0.5); assertEquals(600.0, d.slowServiceS, 0.5)
        // the whole drive was quicker than said (2292 s against 2400): the surcharge would have gone down with it before
        assertTrue(602 + 70 + 1_620 < d.serviceS)
    }

    @Test fun aBreakIsNoTrafficLight() {
        val d = NaviWayTime.Drive()
        d.drive(600, 1.0, 1.0)
        d.stand(100, 1.0)                       // a long light: counts
        assertEquals(700.0, d.slowClockS, 1e-6)
        d.drive(10, 1.0, 1.0)
        d.stand(600, 1.0)                       // ten minutes at the baker's: nothing of it counts, not even its first minutes
        assertEquals(710.0, d.slowClockS, 1e-6)
        d.drive(10, 1.0, 1.0)
        assertEquals(720.0, d.slowClockS, 1e-6)
        // a gap in the steps (the tablet slept) and a new route's jump tell nothing
        d.tick(45.0, 30.0, 1.0, standing = false); d.tick(1.0, null, 1.0, standing = false)
        assertEquals(721.0, d.slowClockS, 1e-6); assertEquals(620.0, d.serviceS, 1e-6)
    }

    @Test fun oneDriveMovesItALittleManyDrivesAllTheWay() {
        // from the start value, a 17-minute drive that showed 20 %: about a third of the way
        val one = NaviWayTime.blend(0.12, 1_800.0, 0.20, 1_000.0)
        assertEquals(0.1486, one, 1e-3)
        var a = 0.12; var kept = 1_800.0
        repeat(40) { a = NaviWayTime.blend(a, kept, 0.20, 1_000.0); kept = (kept + 1_000.0).coerceAtMost(7_200.0) }
        assertEquals(0.20, a, 0.005)
        // never beyond its bounds
        assertEquals(NaviWayTime.MOST, NaviWayTime.blend(0.39, 100.0, 0.60, 5_000.0), 0.02)
        assertTrue(NaviWayTime.blend(0.01, 100.0, -0.10, 5_000.0) >= NaviWayTime.LEAST)
    }

    @Test fun learnedIsKept() {
        val c = ApplicationProvider.getApplicationContext<Context>()
        c.getSharedPreferences("navi_way_time", Context.MODE_PRIVATE).edit().clear().commit()
        val seen = NaviWayTime.learn(c, slowClockS = 1_200.0, serviceS = 1_000.0, slowS = 1_000.0)
        assertEquals(0.20, seen!!, 1e-9)
        assertEquals(0.1486, NaviWayTime.surcharge, 1e-3)
        assertEquals(0.1486, c.getSharedPreferences("navi_way_time", Context.MODE_PRIVATE).getFloat("surcharge", 0f).toDouble(), 1e-3)
        // too short: nothing changes
        assertNull(NaviWayTime.learn(c, 100.0, 90.0, 90.0))
        assertEquals(0.1486, NaviWayTime.surcharge, 1e-3)
    }

    @Test fun insideAJamItsRestStillCounts() {
        val jams = listOf(NaviTraffic.Jam(1_000.0, 3_000.0, 240.0), NaviTraffic.Jam(8_000.0, 9_000.0, 120.0))
        assertEquals(360.0, NaviJams.delayAheadS(jams, 0.0), 1e-9)
        assertEquals(360.0, NaviJams.delayAheadS(jams, 1_000.0), 1e-9)
        // half way through the first: half of it and the whole second (the arrival jumped 4 min early at its start before)
        assertEquals(240.0, NaviJams.delayAheadS(jams, 2_000.0), 1e-9)
        assertEquals(120.0, NaviJams.delayAheadS(jams, 3_000.0), 1e-9)
        assertEquals(0.0, NaviJams.delayAheadS(jams, 9_500.0), 1e-9)
    }

    @Test fun comparisonMatchesTownSurchargeInArrival() {
        NaviWayTime.surcharge = 0.12
        val town = uniffi.ferrostar.RouteStep(emptyList(), 15_000.0, 1_800.0, "Test", emptyList(), "", emptyList(),
            emptyList(), null, emptyList(), null, null)
        // 30 min each before the surcharge. Six minutes of traffic minus 3.6 minutes in town leaves 2.4.
        val saved = app.idmate.mate.navi.guide.NaviFaster.savedS(1800.0, 360.0, listOf(town), 0.0)
        assertEquals(144.0, saved, 0.001)
        assertTrue(saved < app.idmate.mate.navi.guide.NaviKeep.MIN_SAVING_S)
    }
}
