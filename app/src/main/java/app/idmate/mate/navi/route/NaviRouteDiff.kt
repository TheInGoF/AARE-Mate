// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.map.pointAt
import org.maplibre.spatialk.geojson.Position
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor

/**
 * Navi L-078 (14.12.2026: "zeig mal den Routenunterschied. Also gezoomt auf den Bereich, wo die Route sich ändert"):
 * where two routes from the same place to the same place run on different roads - where they part and where they meet
 * again. Also what tells whether a route offered as another one is another road at all (Navi I-115).
 */
internal object NaviRouteDiff {
    /**
     * The stretch on which the two routes differ. [forkM] to [joinM] are metres along ours, [otherForkM] to
     * [otherJoinM] along the other one. [oursLine] and [otherLine] are those stretches as lines, each with a short piece
     * of the common road before and after ([LEAD_M]), so the map shows where they part and meet.
     */
    class Diff(val forkM: Double, val joinM: Double, val otherForkM: Double, val otherJoinM: Double,
               val oursLine: List<Position>, val otherLine: List<Position>) {
        /** The middle of the other road: what tells this other road from another one. */
        val mid: Position = pointAt(otherLine, length(otherLine) / 2)
        /** The middle of our road on the stretch. */
        val oursMid: Position = pointAt(oursLine, length(oursLine) / 2)
    }

    /**
     * Where [ours] and [other] differ; null where they are the same road (no stretch of [MIN_OFF_M] or more apart).
     * Both begin at the car and end at the same place. Roads closer than [CELL_M] to [CELL_M] x 2 count as the same (the
     * two carriageways of a motorway).
     */
    fun of(ours: List<Position>, other: List<Position>): Diff? {
        if (ours.size < 2 || other.size < 2) return null
        val grid = Grid(ours.first())
        val a = Samples(ours); val b = Samples(other)
        val onOurs = grid.cells(a); val onOther = grid.cells(b)
        val (otherFork, otherJoin) = apart(b, grid, onOurs) ?: return null
        val (fork, join) = apart(a, grid, onOther) ?: return null
        return Diff(fork, join, otherFork, otherJoin, sub(ours, fork - LEAD_M, join + LEAD_M), sub(other, otherFork - LEAD_M, otherJoin + LEAD_M))
    }

    /** [line] from [fromM] metres along it on (the car's place on its route to the end). */
    fun tail(line: List<Position>, fromM: Double): List<Position> = sub(line, fromM, Double.MAX_VALUE)

    /** The part of [line] between [fromM] and [toM] metres along it, its ends placed on the line. */
    fun sub(line: List<Position>, fromM: Double, toM: Double): List<Position> {
        if (line.size < 2) return line
        val out = ArrayList<Position>()
        var m = 0.0
        for (i in 1 until line.size) {
            val d = GeoMath.metres(line[i - 1], line[i])
            val end = m + d
            if (end >= fromM && m <= toM && d > 0) {
                if (out.isEmpty()) out += if (m >= fromM) line[i - 1] else between(line[i - 1], line[i], (fromM - m) / d)
                out += if (end <= toM) line[i] else between(line[i - 1], line[i], (toM - m) / d)
            }
            m = end
            if (m > toM) break
        }
        return if (out.size >= 2) out else listOf(line.last(), line.last())
    }

    /** How far [p] is from [line], metres (to the nearest of its stretches). */
    fun offM(line: List<Position>, p: Position): Double {
        if (line.isEmpty()) return Double.MAX_VALUE
        if (line.size == 1) return GeoMath.metres(line[0], p)
        val kx = 111_320.0 * cos(Math.toRadians(p.latitude)); val ky = 111_320.0
        var best = Double.MAX_VALUE
        for (i in 1 until line.size) {
            val ax = (line[i - 1].longitude - p.longitude) * kx; val ay = (line[i - 1].latitude - p.latitude) * ky
            val bx = (line[i].longitude - p.longitude) * kx; val by = (line[i].latitude - p.latitude) * ky
            val dx = bx - ax; val dy = by - ay
            val l2 = dx * dx + dy * dy
            val f = if (l2 <= 0.0) 0.0 else (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
            val x = ax + f * dx; val y = ay + f * dy
            val d2 = x * x + y * y
            if (d2 < best) best = d2
        }
        return Math.sqrt(best)
    }

    fun length(line: List<Position>): Double { var m = 0.0; for (i in 1 until line.size) m += GeoMath.metres(line[i - 1], line[i]); return m }

    private fun between(a: Position, b: Position, f: Double) =
        Position(longitude = a.longitude + (b.longitude - a.longitude) * f, latitude = a.latitude + (b.latitude - a.latitude) * f)

    /** A line as points every [STEP_M] at most, each with its metres along the line. */
    private class Samples(line: List<Position>) {
        val at = ArrayList<Position>()
        val m = ArrayList<Double>()
        init {
            at += line[0]; m += 0.0
            var along = 0.0
            for (i in 1 until line.size) {
                val d = GeoMath.metres(line[i - 1], line[i])
                if (d <= 0) continue
                val n = ceil(d / STEP_M).toInt()
                for (k in 1..n) { at += between(line[i - 1], line[i], k.toDouble() / n); m += along + d * k / n }
                along += d
            }
        }
    }

    /** The land in squares of [CELL_M], flat around [origin] (good for a trip's length: only neighbours are compared). */
    private class Grid(origin: Position) {
        private val lon0 = origin.longitude; private val lat0 = origin.latitude
        private val kx = 111_320.0 * cos(Math.toRadians(lat0)) / CELL_M
        private val ky = 111_320.0 / CELL_M
        fun x(p: Position) = floor((p.longitude - lon0) * kx).toLong()
        fun y(p: Position) = floor((p.latitude - lat0) * ky).toLong()
        fun key(x: Long, y: Long) = (x shl 32) xor (y and 0xFFFFFFFFL)
        fun cells(s: Samples): HashSet<Long> = HashSet<Long>(s.at.size * 2).also { set -> for (p in s.at) set += key(x(p), y(p)) }
        /** Whether [p] lies in a square of [cells] or beside one. */
        fun near(p: Position, cells: Set<Long>): Boolean {
            val px = x(p); val py = y(p)
            for (dx in -1L..1L) for (dy in -1L..1L) if (key(px + dx, py + dy) in cells) return true
            return false
        }
    }

    /**
     * From where to where (metres along it) the line of [s] runs apart from the road in [cells]: the first and the last
     * place where [RUN] points in a row are off it (a single point off is a corner cut another way, no other road).
     */
    private fun apart(s: Samples, grid: Grid, cells: Set<Long>): Pair<Double, Double>? {
        val n = s.at.size
        val off = BooleanArray(n) { !grid.near(s.at[it], cells) }
        var first = -1; var last = -1
        for (i in 0..n - RUN) if ((0 until RUN).all { off[i + it] }) { first = i; break }
        if (first < 0) return null
        for (i in n - 1 downTo RUN - 1) if ((0 until RUN).all { off[i - it] }) { last = i; break }
        if (last < first || s.m[last] - s.m[first] < MIN_OFF_M) return null
        // the road was left a little before the first point off it
        return s.m[(first - 1).coerceAtLeast(0)] to s.m[(last + 1).coerceAtMost(n - 1)]
    }

    private const val STEP_M = 20.0
    private const val CELL_M = 40.0
    private const val RUN = 3
    /** Apart for less than this: the same road (another lane, a ramp cut differently). */
    const val MIN_OFF_M = 300.0
    /** The common road shown before and after the stretch. */
    const val LEAD_M = 200.0
}
