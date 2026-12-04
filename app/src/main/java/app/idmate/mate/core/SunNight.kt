// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/**
 * Day or night by the sun (System I-168): for a car that sends no day/night signal, or one whose signal only
 * repeats the look set on its own screen. Night begins when the sun is [DUSK_DEG] below the horizon - the light is
 * gone then, a little after sunset - and ends the same way in the morning.
 */
object SunNight {
    const val DUSK_DEG = -2.0

    /** The sun's height over the horizon in degrees at a place and a time (UTC milliseconds); good to about 1°. */
    fun elevation(lat: Double, lon: Double, utcMs: Long): Double {
        val days = utcMs / 86_400_000.0 - 10_957.5                    // days since 1.1.2000 12:00 UTC
        val meanLon = Math.toRadians((280.460 + 0.9856474 * days).mod(360.0))
        val anomaly = Math.toRadians((357.528 + 0.9856003 * days).mod(360.0))
        val ecl = meanLon + Math.toRadians(1.915) * sin(anomaly) + Math.toRadians(0.020) * sin(2 * anomaly)
        val tilt = Math.toRadians(23.439 - 0.0000004 * days)
        val decl = asin(sin(tilt) * sin(ecl))
        val rightAsc = Math.atan2(cos(tilt) * sin(ecl), cos(ecl))
        val sidereal = Math.toRadians((280.46061837 + 360.98564736629 * days + lon).mod(360.0))
        val hour = sidereal - rightAsc
        val la = Math.toRadians(lat)
        return Math.toDegrees(asin(sin(la) * sin(decl) + cos(la) * cos(decl) * cos(hour)))
    }

    fun isNight(lat: Double, lon: Double, utcMs: Long): Boolean = elevation(lat, lon, utcMs) < DUSK_DEG

    /**
     * Without a position: the place guessed from the clock's time zone (15° of longitude an hour, a middle latitude).
     * Rough by up to an hour - better than night all day.
     */
    fun isNightByClock(utcMs: Long, zoneOffsetMs: Int): Boolean = isNight(50.0, zoneOffsetMs / 3_600_000.0 * 15.0 - 7.5, utcMs)
}
