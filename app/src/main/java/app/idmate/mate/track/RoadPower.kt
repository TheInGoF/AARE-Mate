// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import app.idmate.mate.navi.vehicle.EnergyModel

/**
 * System L-156 ("kann man anhand der Fahrzeugmasse die Leistung auf der Straße berechnen?"): the power the car puts on the
 * road, from its mass and how its speed changes, with what the air, the tyres and the slope take. Not the motors' power:
 * that is higher by the drive's losses. Negative while braking.
 */
internal class RoadPower {
    private val speeds = ArrayDeque<DoubleArray>()    // t, v
    private val heights = ArrayDeque<DoubleArray>()   // metres driven, height

    /** m/s2, from the speeds of the last second (at least three reports); null too few yet. */
    val acceleration: Double? get() = if (speeds.size < 3) null else slope(speeds)
    /** Rise per metre of the way, from the last [SLOPE_M]; 0 unknown. */
    val grade: Double get() = if (heights.size < 5 || heights.last()[0] - heights.first()[0] < SLOPE_MIN_M) 0.0
        else slope(heights).coerceIn(-MAX_GRADE, MAX_GRADE)

    fun speed(t: Double, v: Double) {
        if (speeds.isNotEmpty() && t - speeds.last()[0] > GAP_S) speeds.clear()
        speeds += doubleArrayOf(t, v)
        while (speeds.size > 3 && t - speeds.first()[0] > WINDOW_S) speeds.removeFirst()
    }

    fun height(metres: Double, height: Double) {
        if (heights.isNotEmpty() && metres - heights.last()[0] < 5) return
        heights += doubleArrayOf(metres, height)
        while (metres - heights.first()[0] > SLOPE_M) heights.removeFirst()
    }

    /** In W at the road for a car of [massKg] in air of [airC] °C; null while the speed is not known well enough. */
    fun watts(massKg: Double, airC: Double): Double? {
        val a = acceleration ?: return null
        val v = speeds.sumOf { it[1] } / speeds.size
        if (v < 0.5) return 0.0
        return EnergyModel.roadW(v, a, grade, massKg, airC)
    }

    /** The slope of the straight line through the points. */
    private fun slope(p: Collection<DoubleArray>): Double {
        val mx = p.sumOf { it[0] } / p.size; val my = p.sumOf { it[1] } / p.size
        val xx = p.sumOf { (it[0] - mx) * (it[0] - mx) }
        return if (xx == 0.0) 0.0 else p.sumOf { (it[0] - mx) * (it[1] - my) } / xx
    }

    private companion object {
        const val WINDOW_S = 1.0
        const val GAP_S = 2.5
        const val SLOPE_M = 300.0
        const val SLOPE_MIN_M = 120.0
        const val MAX_GRADE = 0.15
    }
}
