// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

class NaviRefusedTest {
    // a road due north, a point every 100 m, 10 km
    private val road = (0..100).map { Position(longitude = 12.0, latitude = 52.0 + it * 0.0009) }

    @Test fun pointsLieAheadOfWhereTheCarLeft() {
        val here = Position(longitude = 12.002, latitude = 52.0 + 20 * 0.0009)   // beside the point 2 km along
        val p = NaviRefused.points(road, here)
        assertEquals(3, p.size)
        val along = p.map { GeoMath.metres(road[20], it) }
        assertTrue(along.toString(), along[0] in 550.0..750.0 && along[1] in 1_450.0..1_650.0 && along[2] in 2_950.0..3_150.0)
    }

    @Test fun nothingBeyondTheEndOfTheRoute() {
        assertEquals(1, NaviRefused.points(road, road[92]).size)
        assertTrue(NaviRefused.points(road.take(1), road[0]).isEmpty())
    }
}
