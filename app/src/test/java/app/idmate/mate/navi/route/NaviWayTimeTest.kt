// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
        // 22.-27.11.2026: 170.6 min said, 189.0 min driven, nearly all of it on town roads
        val seen = NaviWayTime.seen(189.0 * 60, 170.6 * 60, 170.6 * 60 * 0.9)!!
        assertEquals(NaviWayTime.START, seen, 0.01)
    }

    @Test fun aDriveTooShortTellsNothingAndAJamIsNotTheTownsState() {
        assertNull(NaviWayTime.seen(200.0, 180.0, 180.0))                 // 3 min of the service's time
        assertNull(NaviWayTime.seen(1_300.0, 1_200.0, 60.0))              // a motorway trip: one minute on slow roads
        assertEquals(0.60, NaviWayTime.seen(3_000.0, 1_200.0, 1_200.0)!!, 1e-9)   // 30 min more on 20: counted as 60 % at most
        assertEquals(-0.10, NaviWayTime.seen(900.0, 1_200.0, 1_200.0)!!, 1e-9)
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
        val seen = NaviWayTime.learn(c, clockS = 1_200.0, serviceS = 1_000.0, slowS = 1_000.0)
        assertEquals(0.20, seen!!, 1e-9)
        assertEquals(0.1486, NaviWayTime.surcharge, 1e-3)
        assertEquals(0.1486, c.getSharedPreferences("navi_way_time", Context.MODE_PRIVATE).getFloat("surcharge", 0f).toDouble(), 1e-3)
        // too short: nothing changes
        assertNull(NaviWayTime.learn(c, 100.0, 90.0, 90.0))
        assertEquals(0.1486, NaviWayTime.surcharge, 1e-3)
    }

    @Test fun insideAJamItsRestStillCounts() {
        val jams = listOf(NaviTraffic.Jam(1_000.0, 3_000.0, 240.0), NaviTraffic.Jam(8_000.0, 9_000.0, 120.0))
        assertEquals(360.0, NaviTraffic.delayAheadS(jams, 0.0), 1e-9)
        assertEquals(360.0, NaviTraffic.delayAheadS(jams, 1_000.0), 1e-9)
        // half way through the first: half of it and the whole second (the arrival jumped 4 min early at its start before)
        assertEquals(240.0, NaviTraffic.delayAheadS(jams, 2_000.0), 1e-9)
        assertEquals(120.0, NaviTraffic.delayAheadS(jams, 3_000.0), 1e-9)
        assertEquals(0.0, NaviTraffic.delayAheadS(jams, 9_500.0), 1e-9)
    }
}
