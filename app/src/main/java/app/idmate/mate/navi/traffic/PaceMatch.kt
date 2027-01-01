// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.guide.NaviLimits
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.spatialk.geojson.Position
import kotlin.math.ceil

/**
 * From positions with their times to the time taken on each stretch of road (Navi L-083): Valhalla lays the track on the
 * map's roads (trace_attributes), each road between two junctions is cut into stretches of at most [STRETCH_M] - always the
 * same ones, so that another drive finds them again - and the time over each is read from the positions on it.
 */
internal object PaceMatch {
    /** Where the car was, at [t] seconds. */
    class At(val t: Double, val lat: Double, val lon: Double)

    /** One stretch of the OpenStreetMap way [way], driven once: [limit] as in [NaviLimits] (0: unknown). */
    class Stretch(val way: Long, val line: List<Position>, val limit: Int, val metres: Double, val seconds: Double) {
        fun json(): JSONObject = JSONObject().put("weg", way).put("limit", limit).put("m", Math.round(metres * 10) / 10.0).put("s", Math.round(seconds * 10) / 10.0)
            .put("linie", JSONArray(line.map { JSONArray(listOf(Math.round(it.latitude * 1e5) / 1e5, Math.round(it.longitude * 1e5) / 1e5)) }))
    }

    /** What a track gave: its [stretches], and from which position on it is still needed for the next ones (0: all of it). */
    class Found(val stretches: List<Stretch>, val keepFrom: Int)

    const val STRETCH_M = 200.0
    /** Left out where the drive began and ended, so that nothing leads to a door. */
    const val QUIET_M = 300.0
    /** Faster than this (m/s) is a position gone astray. */
    private const val TOO_FAST = 83.0

    fun request(track: List<At>): String = JSONObject()
        .put("encoded_polyline", NaviLimits.encode(track.map { Position(longitude = it.lon, latitude = it.lat) }))
        .put("shape_match", "map_snap").put("costing", "auto").put("units", "kilometers")
        .put("filters", JSONObject().put("action", "include").put("attributes", JSONArray(listOf("edge.way_id", "edge.speed_limit", "edge.length",
            "edge.begin_shape_index", "edge.end_shape_index", "shape", "matched.point", "matched.type", "matched.edge_index", "matched.distance_along_edge"))))
        .toString()

    /** [began]: the track starts where the drive did. The roads at both ends of the track are only partly driven and wait or go. */
    fun find(track: List<At>, answer: JSONObject, began: Boolean): Found {
        val edges = answer.optJSONArray("edges") ?: return Found(emptyList(), 0)
        val matched = answer.optJSONArray("matched_points") ?: return Found(emptyList(), 0)
        val shape = decode(answer.optString("shape"))
        val n = edges.length()
        if (n < 3 || shape.size < 2) return Found(emptyList(), 0)
        // where each road starts along the track, in metres; the first and the last one are given with their driven part only
        val start = DoubleArray(n + 1)
        val from = DoubleArray(n); val to = DoubleArray(n)
        for (i in 0 until n) edges.getJSONObject(i).let { e ->
            from[i] = e.optDouble("source_percent_along", 0.0); to[i] = e.optDouble("target_percent_along", 1.0)
            start[i + 1] = start[i] + e.optDouble("length", 0.0) * 1000
        }
        // the positions on the roads: metres along the track (never back) with their time
        val s = ArrayList<Double>(); val t = ArrayList<Double>(); val index = ArrayList<Int>()
        for (k in 0 until minOf(matched.length(), track.size)) {
            val m = matched.getJSONObject(k)
            val i = m.optLong("edge_index", -1)
            if (m.optString("type") == "unmatched" || i < 0 || i >= n) continue
            val e = i.toInt()
            val whole = (start[e + 1] - start[e]) / (to[e] - from[e]).coerceAtLeast(0.001)
            val at = (start[e] + (m.optDouble("distance_along_edge", 0.0) - from[e]) * whole).coerceIn(start[e], start[e + 1])
            s += maxOf(at, s.lastOrNull() ?: 0.0); t += track[k].t; index += k
        }
        if (s.size < 2) return Found(emptyList(), 0)
        /** When the car was [d] metres along; standing before a junction counts to the road before it. */
        fun timeAt(d: Double): Double? {
            if (d < s.first() || d > s.last()) return null
            var lo = 0; var hi = s.lastIndex
            while (hi - lo > 1) { val mid = (lo + hi) / 2; if (s[mid] <= d) lo = mid else hi = mid }
            val way = s[hi] - s[lo]
            return if (way <= 0) t[lo] else t[lo] + (t[hi] - t[lo]) * (d - s[lo]) / way
        }
        val end = s.last() - QUIET_M
        val last = (1 until n - 1).lastOrNull { start[it + 1] <= end } ?: return Found(emptyList(), 0)
        val out = ArrayList<Stretch>()
        for (i in 1..last) {
            if (from[i] > 0.0005 || to[i] < 0.9995 || (began && start[i] < QUIET_M)) continue
            val e = edges.getJSONObject(i)
            val way = e.optLong("way_id"); val a = e.optInt("begin_shape_index", -1); val b = e.optInt("end_shape_index", -1)
            if (way == 0L || a < 0 || b <= a || b > shape.lastIndex) continue
            val line = shape.subList(a, b + 1)
            val parts = ceil((start[i + 1] - start[i]) / STRETCH_M).toInt().coerceAtLeast(1)
            val each = (start[i + 1] - start[i]) / parts
            for (p in 0 until parts) {
                val t0 = timeAt(start[i] + each * p) ?: continue; val t1 = timeAt(start[i] + each * (p + 1)) ?: continue
                if (each < 1 || t1 <= t0 || each / (t1 - t0) > TOO_FAST) continue
                out += Stretch(way, cut(line, p.toDouble() / parts, (p + 1.0) / parts), NaviLimits.limitOf(e), each, t1 - t0)
            }
        }
        // the next track starts on the last road used, a little before its end: the road after it is a whole one then
        val keep = index[s.indexOfLast { it < start[last + 1] }.coerceAtLeast(0)]
        return Found(out, keep)
    }

    /** The part of [line] from the share [a] to the share [b] of its length. */
    internal fun cut(line: List<Position>, a: Double, b: Double): List<Position> {
        val m = DoubleArray(line.size); for (i in 1 until line.size) m[i] = m[i - 1] + GeoMath.metres(line[i - 1], line[i])
        fun at(d: Double): Position {
            var i = 1; while (i < line.lastIndex && m[i] < d) i++
            val f = if (m[i] > m[i - 1]) ((d - m[i - 1]) / (m[i] - m[i - 1])).coerceIn(0.0, 1.0) else 0.0
            return Position(longitude = line[i - 1].longitude + (line[i].longitude - line[i - 1].longitude) * f,
                latitude = line[i - 1].latitude + (line[i].latitude - line[i - 1].latitude) * f)
        }
        val from = m.last() * a; val to = m.last() * b
        return buildList { add(at(from)); addAll(line.filterIndexed { i, _ -> m[i] > from + 0.5 && m[i] < to - 0.5 }); add(at(to)) }
    }

    /** Valhalla's line with 6 decimals. */
    private fun decode(text: String): List<Position> {
        val out = ArrayList<Position>(); var i = 0; var lat = 0L; var lon = 0L
        fun next(): Long {
            var shift = 0; var v = 0L
            while (i < text.length) { val c = text[i++].code - 63; v = v or ((c and 0x1f).toLong() shl shift); shift += 5; if (c < 0x20) break }
            return if (v and 1L != 0L) (v shr 1).inv() else v shr 1
        }
        while (i < text.length) { lat += next(); lon += next(); out += Position(longitude = lon / 1e6, latitude = lat / 1e6) }
        return out
    }
}
