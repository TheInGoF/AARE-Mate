// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import org.junit.Assert.assertEquals
import org.junit.Test
import org.maplibre.spatialk.geojson.Position
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * System L-126: GeoMath took the place of the same sums in ChargerIndex, DashDrive, ChargeEnergy and NaviRoundabout.
 * The sums as they stood there (2.5.37), against GeoMath, for many points: the same results.
 */
class GeoMathBacktest {
    private fun chargerIndexDistanceM(a: Position, b: Position): Double {
        val x = (a.longitude - b.longitude) * cos(Math.toRadians((a.latitude + b.latitude) / 2))
        val y = a.latitude - b.latitude
        return Math.sqrt(x * x + y * y) * 111_320.0
    }
    private fun dashDriveDistanceM(a: Position, b: Position): Double {
        val dLat = (b.latitude - a.latitude) * 111_320.0
        val dLon = (b.longitude - a.longitude) * 111_320.0 * cos(Math.toRadians((a.latitude + b.latitude) / 2))
        return sqrt(dLat * dLat + dLon * dLon)
    }
    private fun dashDriveBearingDeg(a: Position, b: Position): Double {
        val dLat = b.latitude - a.latitude
        val dLon = (b.longitude - a.longitude) * cos(Math.toRadians((a.latitude + b.latitude) / 2))
        return (Math.toDegrees(atan2(dLon, dLat)) + 360) % 360
    }
    private fun chargeEnergyBearing(a: Position, b: Position): Double {
        val x = (b.longitude - a.longitude) * cos(Math.toRadians((a.latitude + b.latitude) / 2))
        val y = b.latitude - a.latitude
        return (Math.toDegrees(atan2(x, y)) + 360.0) % 360.0
    }
    private fun roundaboutBearing(a: Pair<Double, Double>, b: Pair<Double, Double>): Double =
        (Math.toDegrees(atan2((b.second - a.second) * cos(Math.toRadians((a.first + b.first) / 2)), b.first - a.first)) + 360) % 360

    @Test fun sameAsTheOldSums() {
        val r = Random(126)
        repeat(20_000) {
            val a = Position(longitude = r.nextDouble(-10.0, 30.0), latitude = r.nextDouble(35.0, 70.0))
            // from a few metres to some 400 km
            val d = Math.pow(10.0, r.nextDouble(-4.5, 0.6))
            val b = Position(longitude = a.longitude + r.nextDouble(-d, d), latitude = a.latitude + r.nextDouble(-d, d))
            val m = GeoMath.metres(a, b)
            assertEquals(chargerIndexDistanceM(a, b), m, 1e-9 * maxOf(1.0, m))
            assertEquals(dashDriveDistanceM(a, b), m, 1e-9 * maxOf(1.0, m))
            val br = GeoMath.bearing(a, b)
            assertEquals(dashDriveBearingDeg(a, b), br, 1e-9)
            assertEquals(chargeEnergyBearing(a, b), br, 1e-9)
            assertEquals(roundaboutBearing(a.latitude to a.longitude, b.latitude to b.longitude),
                GeoMath.bearing(a.latitude, a.longitude, b.latitude, b.longitude), 1e-9)
        }
    }
}
