// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargerIndex
import org.maplibre.spatialk.geojson.Position

/**
 * Where the stops on the way lie along the guided route (O206, 16.11.2026: "ankunft restzeit restweg zum zwischenziel
 * wird nicht angezeigt. wäre aber cool wenn er beides anzeigen könnte ohne zu klobig zu werden"): metres and seconds from
 * the start to each stop before the destination, so the tile can say what is left to the next one.
 */
internal object NaviStops {
    class Mark(val at: Position, val metres: Double, val seconds: Double)

    /**
     * [points] the route's line, [steps] each step's metres and seconds in order, [stops] the waypoints before the
     * destination in order. Each stop is placed at the nearest point after the previous one; its time follows the steps'
     * own pace.
     */
    fun marks(points: List<Position>, steps: List<Pair<Double, Double>>, stops: List<Position>): List<Mark> {
        if (points.size < 2 || stops.isEmpty()) return emptyList()
        val m = DoubleArray(points.size)
        for (i in 1 until points.size) m[i] = m[i - 1] + GeoMath.metres(points[i - 1], points[i])
        return positions(points, stops).mapIndexed { index, place ->
            val metres = place.sample(m)
            Mark(stops[index], metres, secondsAt(metres, steps))
        }
    }

    /** Fraction along a segment. Distance, time and cumulative energy must be sampled at the same place. */
    class Along(val end: Int, val fraction: Double) {
        fun sample(values: DoubleArray): Double = if (end == 0) values.first()
            else values[end - 1] + fraction * (values[end] - values[end - 1])
    }

    /** A straight can have several stops between two vertices. Never go back past the previous stop. */
    fun positions(line: List<Position>, stops: List<Position>): List<Along> {
        var previous = Along(1, 0.0)
        return stops.map { stop -> position(line, stop, previous).also { previous = it } }
    }

    fun position(line: List<Position>, stop: Position, from: Along = Along(1, 0.0)): Along {
        if (line.size < 2) return Along(0, 0.0)
        val (end, fraction) = nearest(line, stop, from)
        return Along(end, fraction)
    }

    /** Seconds from the start to [metres] along the route, at the pace of the step it lies in. */
    fun secondsAt(metres: Double, steps: List<Pair<Double, Double>>): Double {
        var d = 0.0; var t = 0.0
        for ((len, sec) in steps) {
            if (metres <= d + len) return t + if (len > 0) sec * (metres - d) / len else 0.0
            d += len; t += sec
        }
        return t
    }

    /** What is left to the next stop ahead, given how far and how long the car has come; null when none is ahead. */
    class Ahead(val mark: Mark, val metresLeft: Double, val secondsLeft: Double)

    fun next(marks: List<Mark>, drivenM: Double, drivenS: Double): Ahead? =
        marks.firstOrNull { it.metres > drivenM + PASSED_M }?.let { Ahead(it, it.metres - drivenM, (it.seconds - drivenS).coerceAtLeast(0.0)) }

    /**
     * The waypoints in the order they lie along [line] (O222: the charging stops were put after the driver's own stops,
     * and Valhalla visits them in the order given): each at the point of the line nearest to it.
     */
    fun inOrder(line: List<Position>, points: List<Position>): List<Position> {
        if (line.size < 2 || points.size < 2) return points
        val cum = DoubleArray(line.size); for (i in 1 until line.size) cum[i] = cum[i - 1] + GeoMath.metres(line[i - 1], line[i])
        // measured between the line's points too: on a motorway's straight, or a line of start and destination only (no route
        // yet), all would fall on the same point and keep the order given (I-192)
        return points.sortedBy { p -> nearest(line, p).let { (i, t) -> cum[i - 1] + t * (cum[i] - cum[i - 1]) } }
    }

    /**
     * Metres from [p] to the nearest point of [line], between its points too (a motorway's line has points far apart on a
     * straight; Navi I-075: whether the route goes to a planned charger at all).
     */
    fun offLineM(line: List<Position>, p: Position): Double {
        if (line.isEmpty()) return Double.MAX_VALUE
        if (line.size == 1) return GeoMath.metres(line[0], p)
        return nearest(line, p).third
    }

    /**
     * The piece of [line] (at least two points) nearest to [p]: the index of its end point, how far along it (0 to 1) and
     * the metres off it.
     */
    private fun nearest(line: List<Position>, p: Position, from: Along = Along(1, 0.0)): Triple<Int, Double, Double> {
        val kx = 111_320.0 * Math.cos(Math.toRadians(p.latitude)); val ky = 111_320.0
        var bestEnd = from.end
        var bestFraction = from.fraction
        var bestDistance = Double.MAX_VALUE
        for (i in from.end until line.size) {
            val ax = (line[i - 1].longitude - p.longitude) * kx; val ay = (line[i - 1].latitude - p.latitude) * ky
            val bx = (line[i].longitude - p.longitude) * kx; val by = (line[i].latitude - p.latitude) * ky
            val dx = bx - ax; val dy = by - ay
            val len = dx * dx + dy * dy
            val first = if (i == from.end) from.fraction else 0.0
            val t = if (len <= 0.0) first else (-(ax * dx + ay * dy) / len).coerceIn(first, 1.0)
            val x = ax + t * dx; val y = ay + t * dy
            val off = Math.sqrt(x * x + y * y)
            // A road taken in both directions may differ only by floating-point noise. Prefer the first pass.
            if (off + 1e-6 < bestDistance) {
                bestEnd = i
                bestFraction = t
                bestDistance = off
                if (off < 1e-6) break
            }
        }
        return Triple(bestEnd, bestFraction, bestDistance)
    }

    /**
     * Navi I-078 (29.11.2026: "beim Wiederaufnehmen der Route nach einem Ladestopp zeigt er die ganze Zeit 0 % am Ziel … er
     * zeigt die nächsten Ladestopps nicht mehr als Ladestopps an, sondern 3 Zwischenziele"): a waypoint of the route is a
     * planned charger this close. Valhalla puts a charger's waypoint on a road within 300 m (never the motorway beside
     * it, I-075); at 150 m one further off was taken for a stop of the driver's own - its charge not counted, the level
     * at the destination 0 %.
     */
    const val STOP_MATCH_M = 400.0

    /** A stop this close behind or ahead counts as reached. */
    private const val PASSED_M = 30.0
}
