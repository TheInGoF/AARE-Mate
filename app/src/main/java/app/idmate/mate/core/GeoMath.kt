// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import org.maplibre.spatialk.geojson.Position
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Distance and compass direction between two points on the flat earth around them: exact enough for the short stretches
 * Mate measures (well below 0.1 % up to some 100 km). The one place for these sums (System L-126: they stood in
 * ChargerIndex, DashDrive, ChargeEnergy and NaviRoundabout, the same each time). TripDetector keeps its great-circle sum
 * for whole trips; NaviTrack, NaviTraffic and NaviFlowTiles keep their own variants (latitude of the start point).
 */
object GeoMath {
    /** Metres of one degree of latitude. */
    const val M_PER_DEG = 111_320.0

    fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val y = (lat2 - lat1) * M_PER_DEG
        val x = (lon2 - lon1) * M_PER_DEG * cos(Math.toRadians((lat1 + lat2) / 2))
        return sqrt(x * x + y * y)
    }

    fun metres(a: Position, b: Position): Double = metres(a.latitude, a.longitude, b.latitude, b.longitude)

    /** Compass direction from the first point to the second: 0 = north, 90 = east, from 0 up to 360. */
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val x = (lon2 - lon1) * cos(Math.toRadians((lat1 + lat2) / 2))
        return (Math.toDegrees(atan2(x, lat2 - lat1)) + 360.0) % 360.0
    }

    fun bearing(a: Position, b: Position): Double = bearing(a.latitude, a.longitude, b.latitude, b.longitude)
}
