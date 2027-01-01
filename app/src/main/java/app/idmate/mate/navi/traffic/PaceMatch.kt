// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import app.idmate.mate.navi.guide.NaviLimits
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.spatialk.geojson.Position
import kotlin.math.ceil

/**
 * From positions with their times to the time taken from junction to junction (Navi L-083): Valhalla lays the track on the
 * map's roads (trace_attributes), and the time over each road between two junctions is read from the positions on it - also
 * over each of its equal parts of at most [PART_M], for the colours. The same road always gives the same parts, so that
 * another drive finds them again.
 */
internal object PaceMatch {
    /** Where the car was, at [t] seconds. */
    class At(val t: Double, val lat: Double, val lon: Double)

    /** The OpenStreetMap way [way] from one junction to the next, driven once: [limit] as in [NaviLimits] (0: unknown), the seconds over its equal [parts]. */
    class Stretch(val way: Long, val line: List<Position>, val limit: Int, val metres: Double, val parts: List<Double>) {
        val seconds get() = parts.sum()
        fun json(): JSONObject = JSONObject().put("weg", way).put("limit", limit).put("m", Math.round(metres * 10) / 10.0)
            .put("teile", JSONArray(parts.map { Math.round(it * 100) / 100.0 }))
            .put("linie", JSONArray(line.map { JSONArray(listOf(Math.round(it.latitude * 1e5) / 1e5, Math.round(it.longitude * 1e5) / 1e5)) }))
    }

    /** What a track gave: its [stretches], and from which position on it is still needed for the next ones (0: all of it). */
    class Found(val stretches: List<Stretch>, val keepFrom: Int)

    const val PART_M = 200.0
    /** A road shorter than this (the middle of a junction) is less than what the positions can tell. */
    private const val SHORT_M = 5.0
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
            val metres = start[i + 1] - start[i]
            if (metres < SHORT_M) continue
            val parts = ceil(metres / PART_M).toInt().coerceAtLeast(1)
            val times = (0..parts).map { p -> timeAt(start[i] + metres * p / parts) }
            val took = times.zipWithNext { x, y -> if (x == null || y == null) 0.0 else y - x }
            if (took.any { it <= 0 || metres / parts / it > TOO_FAST }) continue
            out += Stretch(way, shape.subList(a, b + 1), NaviLimits.limitOf(e), metres, took)
        }
        // the next track starts on the last road used, a little before its end: the road after it is a whole one then
        val keep = index[s.indexOfLast { it < start[last + 1] }.coerceAtLeast(0)]
        return Found(out, keep)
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
