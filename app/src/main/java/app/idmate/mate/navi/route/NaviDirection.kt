// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import org.maplibre.spatialk.geojson.Position

/**
 * The road the driver chose stays the road (Navi L-068, 04.12.2026: "ich wähle die Alternativroute, dass ich über Berlin
 * fahren möchte ... dann soll er auch bei dieser groben Richtung bleiben und nicht sagen, oh, ich habe eine 5 Minuten
 * schnellere Route gefunden, und dann legt er einfach alles, den kompletten Plan um ... Und danach soll er auf der Route,
 * die ich gewählt habe, Ladestationen platzieren ... Er braucht dann einen festen Wert"). Every route Mate asked for after
 * the choice - over the charging stops, on from a stop, after leaving the route - was Valhalla's fastest between the
 * waypoints, whatever road had been chosen: one charging stop on the stretch both roads share, and the way on went over
 * the other one. Now the chosen route's line gives points to drive through ([anchors]) with each such request, and of
 * several routes the one most like it is taken ([pick]). Pure, for the tests.
 */
object NaviDirection {
    /** A stretch between two stops shorter than this needs no point to drive through. */
    private const val SHORT_M = 40_000.0
    /** About one point to drive through per this length of a stretch. */
    private const val EVERY_M = 120_000.0
    /** Navi L-082 (a): the same kept close to the line ([anchors] close) - a short alternative has nothing else that keeps it. */
    private const val CLOSE_SHORT_M = 3_000.0
    private const val CLOSE_EVERY_M = 10_000.0
    /** A stop further from the chosen line than this is not on it: no points for the stretches at it. */
    private const val ON_LINE_M = 5_000.0
    /** The car this far from the chosen line has left that road for good ([left]). */
    const val LEFT_M = 8_000.0
    /** Along the chosen line, a point every this far is looked at for [share]. */
    private const val SAMPLE_M = 2_000.0
    private const val NEAR_M = 1_500.0
    /** A route sharing this much more of the chosen road than the first one is taken instead of it. */
    private const val MORE = 0.2

    private fun along(line: List<Position>) = DoubleArray(line.size).also { for (i in 1 until line.size) it[i] = it[i - 1] + GeoMath.metres(line[i - 1], line[i]) }
    private fun nearest(line: List<Position>, p: Position) = line.indices.minByOrNull { GeoMath.metres(line[it], p) } ?: 0

    /**
     * For a route from [stops] first over the others to the last (the car or start, the stops, the destination - in the
     * order along [like]): the points of the chosen line to drive through, each with the index of the stop it comes
     * before. None where a stop is not on the line or lies behind the one before it. [close]: points on the short
     * stretches too, closer together.
     */
    fun anchors(like: List<Position>, stops: List<Position>, close: Boolean = false): List<Pair<Int, Position>> {
        if (like.size < 3 || stops.size < 2) return emptyList()
        val cum = along(like)
        val at = stops.map { p -> nearest(like, p).takeIf { GeoMath.metres(like[it], p) <= ON_LINE_M || NaviStops.offLineM(like, p) <= ON_LINE_M } }
        val out = ArrayList<Pair<Int, Position>>()
        for (k in 1 until stops.size) {
            val a = at[k - 1] ?: continue
            val b = at[k] ?: continue
            val len = cum[b] - cum[a]
            if (len < if (close) CLOSE_SHORT_M else SHORT_M) continue
            val n = Math.ceil(len / if (len < SHORT_M) CLOSE_EVERY_M else EVERY_M).toInt()
            var last = a
            for (i in 1..n) {
                val want = cum[a] + len * i / (n + 1)
                var j = last
                while (j < b && cum[j] < want) j++
                if (j <= last || j >= b) continue
                out += k to like[j]; last = j
            }
        }
        return out
    }

    /** Whether a route of [metres] kept close to [like] is about as long as that line - else a point to drive through led astray. */
    fun fits(like: List<Position>, metres: Double) = metres <= along(like).last() * 1.15 + 2_000

    /** The part of [like] from where [here] is on it; null when the car is further than [LEFT_M] from it (it left that road). */
    fun ahead(like: List<Position>, here: Position): List<Position>? {
        if (like.size < 2) return null
        if (NaviStops.offLineM(like, here) > LEFT_M) return null
        return like.subList(nearest(like, here), like.size)
    }

    /**
     * How much of [like] the route [line] runs along, 0..1: of points every two kilometres ([sampleM]), those with the line
     * close by ([nearM]).
     */
    fun share(like: List<Position>, line: List<Position>, sampleM: Double = SAMPLE_M, nearM: Double = NEAR_M): Double {
        if (like.size < 2 || line.size < 2) return 0.0
        // the route's points in a grid, so each sample only looks at the stretch near it
        val cell = 0.05
        fun key(p: Position) = Math.floor(p.longitude / cell).toLong() * 100_000L + Math.floor(p.latitude / cell).toLong()
        val grid = HashMap<Long, ArrayList<Int>>()
        for (i in line.indices) grid.getOrPut(key(line[i])) { ArrayList() }.add(i)
        var n = 0; var near = 0; var since = sampleM
        for (i in like.indices) {
            if (i > 0) since += GeoMath.metres(like[i - 1], like[i])
            if (since < sampleM) continue
            since = 0.0; n++
            val p = like[i]
            var hit = false
            loop@ for (dx in -1..1) for (dy in -1..1) {
                val k = (Math.floor(p.longitude / cell).toLong() + dx) * 100_000L + Math.floor(p.latitude / cell).toLong() + dy
                for (j in grid[k].orEmpty()) {
                    val seg = line.subList(maxOf(0, j - 1), minOf(line.size, j + 2))
                    if (NaviStops.offLineM(seg, p) <= nearM) { hit = true; break@loop }
                }
            }
            if (hit) near++
        }
        return if (n == 0) 0.0 else near.toDouble() / n
    }

    /**
     * Which of the routes (their lines, the first Valhalla's best) to take so the chosen road [like] is kept: the first,
     * unless another shares clearly more of it. [fallback] is taken where none does (the choice by jams, I-080).
     */
    fun pick(like: List<Position>?, lines: List<List<Position>>, fallback: Int = 0): Int {
        if (like == null || lines.size < 2) return fallback
        val shares = lines.map { share(like, it) }
        val best = shares.indices.maxByOrNull { shares[it] } ?: return fallback
        return if (shares[best] >= shares[fallback.coerceIn(lines.indices)] + MORE) best else fallback
    }
}
