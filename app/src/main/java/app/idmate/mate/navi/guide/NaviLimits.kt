// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import app.idmate.mate.core.GeoMath
import android.content.Context
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.route.NaviServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.spatialk.geojson.Position

/**
 * The speed limits along a route (bauplan step 6, N2): Valhalla's route in Ferrostar's OSRM form carries none, so the
 * route's line goes once more to Valhalla's trace_attributes (/route/trace_attributes behind the gate) and comes back
 * with the limit of each road piece by its points. While driving the limit is looked up by the distance driven along the
 * route, not by the nearest point: in the Tiergarten tunnel (few points, a long straight tube) the dense end of the same
 * route at the Pariser Platz lay nearer, its 20 showed in the tunnel and stuck (16.11.2026: "er zeigt 20 im tunnel an.
 * das kann nicht stimmen", "die 20 bleiben hängen").
 */
internal class NaviLimits internal constructor(private val points: List<Position>, private val limit: IntArray,
                                               /** The route these are the limits of; read only on it (Navi I-069). */
                                               val route: Any? = null,
                                               /** The OpenStreetMap way of each road piece by its points, 0 unknown (Navi L-027). */
                                               private val ways: LongArray = LongArray(points.size),
                                               /** Where the driver corrected the sign, by where it starts (Navi L-027). */
                                               private val fixed: List<Corrected> = emptyList()) {
    /** A stretch of the route with the sign's true value from the driver, in metres along the route. */
    internal class Corrected(val fromM: Double, val toM: Double, val kmh: Int)

    /** A place on the route with what the map says there: the limit (0 unknown), the way and the way's direction. */
    class Place(val at: Position, val bearing: Int, val way: Long, val onMap: Int)

    /**
     * Whether these limits belong to [guided] (Navi I-069, 27.11.2026: warned at 140 where there is no limit): they load in
     * the background, and a new route meanwhile got the old route's limits - read by the distance along the new one, from
     * somewhere else entirely.
     */
    fun of(guided: Any?): Boolean = route == null || route === guided

    /** One road of the route between two junctions: its OpenStreetMap way, from which point to which, and the map's own speed there. */
    class Road(val way: Long, val from: Int, val to: Int, val kmh: Double)

    /** Metres from the start to each point. */
    private val metres = DoubleArray(points.size).also { m ->
        for (i in 1 until points.size) m[i] = m[i - 1] + GeoMath.metres(points[i - 1], points[i])
    }

    /** The index of the point before [driven] metres along the route. */
    private fun pieceAt(driven: Double): Int {
        var lo = 0; var hi = points.lastIndex
        while (hi - lo > 1) { val mid = (lo + hi) / 2; if (metres[mid] <= driven) lo = mid else hi = mid }
        return lo
    }

    /**
     * The limit [driven] metres along the route (km/h), UNLIMITED where there is none (German motorway), null where it is
     * not known: the piece that point lies on. Where the driver corrected the sign, that value (Navi L-027).
     */
    fun along(driven: Double): Int? {
        if (points.size < 2) return null
        fixed.lastOrNull { driven >= it.fromM && driven < it.toM }?.let { return it.kmh }
        return limit[pieceAt(driven)].takeIf { it != 0 }
    }

    /** Navi L-027: the place [driven] metres along the route, for a correction of the sign there. */
    fun placeAt(driven: Double): Place? {
        if (points.size < 2) return null
        val i = pieceAt(driven)
        val a = points[i]; val b = points[i + 1]
        val t = ((driven - metres[i]) / (metres[i + 1] - metres[i]).coerceAtLeast(0.01)).coerceIn(0.0, 1.0)
        return Place(Position(longitude = a.longitude + (b.longitude - a.longitude) * t, latitude = a.latitude + (b.latitude - a.latitude) * t),
            GeoMath.bearing(a, b).toInt(), ways[i], limit[i])
    }

    /**
     * Navi L-027: these limits with the driver's corrections: each holds from its place on to the end of its way, in the
     * direction it was driven - and only where the map still has the value that was wrong: once the map is right, its own
     * value counts again.
     */
    fun corrected(signs: List<SignFix>): NaviLimits {
        if (signs.isEmpty() && fixed.isEmpty()) return this
        val byWay = signs.filter { it.way != 0L }.groupBy { it.way }
        // each correction at the piece nearest to it
        val best = HashMap<SignFix, Triple<Double, Int, Double>>()
        for (i in 0 until points.lastIndex) for (s in byWay[ways[i]].orEmpty()) {
            if (limit[i] != s.old || SignFix.turned(GeoMath.bearing(points[i], points[i + 1]), s.bearing) > SignFix.SAME_WAY_DEG) continue
            val (off, t) = beside(points[i], points[i + 1], s)
            if (off <= SIGN_OFF_M && off < (best[s]?.first ?: Double.MAX_VALUE)) best[s] = Triple(off, i, metres[i] + (metres[i + 1] - metres[i]) * t)
        }
        val found = best.map { (s, b) ->
            var j = b.second
            while (j + 1 < points.lastIndex && ways[j + 1] == s.way && limit[j + 1] == s.old) j++
            Corrected(b.third, metres[j + 1], s.new)
        }.sortedBy { it.fromM }
        return NaviLimits(points, limit, route, ways, found)
    }

    /** How far [s] lies beside the piece from [a] to [b] in metres, and where along it (0..1). */
    private fun beside(a: Position, b: Position, s: SignFix): Pair<Double, Double> {
        val kx = GeoMath.M_PER_DEG * Math.cos(Math.toRadians(a.latitude)); val ky = GeoMath.M_PER_DEG
        val dx = (b.longitude - a.longitude) * kx; val dy = (b.latitude - a.latitude) * ky
        val px = (s.lon - a.longitude) * kx; val py = (s.lat - a.latitude) * ky
        val t = ((px * dx + py * dy) / (dx * dx + dy * dy).coerceAtLeast(0.01)).coerceIn(0.0, 1.0)
        return Math.hypot(px - dx * t, py - dy * t) to t
    }

    /**
     * The limit near places taken in their order along a similar line (Navi L-056: the plan's own route over its stops
     * runs a little apart from the one the limits were asked for): each looked up from where the last one was found,
     * a little back and on - in one pass over the line, not a search of all of it at each place.
     */
    fun walker(): (Position) -> Int? {
        var at = 0
        return walk@{ p ->
            if (points.size < 2) return@walk null
            var best = at; var bd = Double.MAX_VALUE
            val from = maxOf(0, at - WALK_BACK); val to = minOf(points.lastIndex, at + WALK_ON)
            for (i in from..to) { val d = GeoMath.metres(points[i], p); if (d < bd) { bd = d; best = i } }
            at = best
            if (bd > WALK_OFF_M) null else limit[best].takeIf { it != 0 }
        }
    }

    companion object {
        const val UNLIMITED = -1
        private const val WALK_BACK = 20
        private const val WALK_ON = 400
        /** Further than this from the line the limits were asked for: not known there. */
        private const val WALK_OFF_M = 300.0
        /** A correction lies on the route's own line; the same way a little beside it is the other carriageway. */
        private const val SIGN_OFF_M = 15.0

        /**
         * The limits along [points] (the route's line); null when Valhalla cannot be asked. Long routes are asked in pieces
         * of at most [PIECE_M] and [PIECE_POINTS] (the map server refused a 304 km route with HTTP 400, 16.11.2026: "keine
         * tempo daten gerade?"), side by side, and put together again; a piece that fails leaves its stretch unknown. Each is
         * matched exactly where it can and snapped to the map where not ("walk_or_snap": over charging stops the exact
         * walk failed).
         */
        suspend fun load(context: Context, points: List<Position>, route: Any? = null): NaviLimits? = withContext(Dispatchers.IO) {
            val limit = IntArray(points.size); val ways = LongArray(points.size)
            val pieces = pieces(points)
            val ok = kotlinx.coroutines.coroutineScope {
                pieces.map { (from, to) -> async { piece(context, points.subList(from, to + 1))?.let { from to it } } }.map { it.await() }
            }.filterNotNull()
            for ((from, l) in ok) for (k in l.limit.indices) {
                if (l.limit[k] != 0) limit[from + k] = l.limit[k]
                if (l.ways[k] != 0L) ways[from + k] = l.ways[k]
            }
            // Navi L-085: the times learned on these roads, for the arrival
            if (route is uniffi.ferrostar.Route) app.idmate.mate.navi.route.LearnedTimes.ask(context, route, points,
                ok.flatMap { (from, l) -> l.roads.map { Road(it.way, from + it.from, from + it.to, it.kmh) } })
            android.util.Log.i("MateNavi", "speed limits: ${ok.size} of ${pieces.size} pieces")
            SignFixes.flush(context)
            if (ok.isEmpty()) null else NaviLimits(points, limit, route, ways).corrected(SignFixes.list(context))
        }

        private const val PIECE_M = 100_000.0
        private const val PIECE_POINTS = 1500

        /** Index ranges (inclusive, each sharing its last point with the next) of at most [PIECE_M] and [PIECE_POINTS]. */
        fun pieces(points: List<Position>): List<Pair<Int, Int>> {
            val out = ArrayList<Pair<Int, Int>>()
            var start = 0; var m = 0.0
            for (i in 1 until points.size) {
                m += GeoMath.metres(points[i - 1], points[i])
                if (m >= PIECE_M || i - start >= PIECE_POINTS) { out += start to i; start = i; m = 0.0 }
            }
            if (start < points.size - 1 || out.isEmpty()) out += start to points.size - 1
            return out
        }

        private class Piece(val limit: IntArray, val ways: LongArray, val roads: List<Road>)

        private fun piece(context: Context, points: List<Position>): Piece? = runCatching {
            val body = JSONObject().put("encoded_polyline", encode(points)).put("shape_match", "walk_or_snap").put("costing", "auto")
                .put("filters", JSONObject().put("action", "include")
                    .put("attributes", JSONArray(listOf("edge.speed_limit", "edge.speed", "edge.way_id", "edge.begin_shape_index", "edge.end_shape_index"))))
            val req = Request.Builder().url(NaviServer.valhalla(context) + "/trace_attributes")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            NaviServer.client(context).newCall(req).execute().use { r ->
                if (!r.isSuccessful) {
                    android.util.Log.w("MateNavi", "speed limits: HTTP ${r.code} for ${points.size} points: " + r.body.string().take(160))
                    return@runCatching null
                }
                val edges = JSONObject(r.body.string()).optJSONArray("edges") ?: return@runCatching null
                val limit = IntArray(points.size); val ways = LongArray(points.size); val roads = ArrayList<Road>()
                for (i in 0 until edges.length()) {
                    val e = edges.getJSONObject(i)
                    val v = limitOf(e)
                    val a = e.optInt("begin_shape_index", -1); val b = e.optInt("end_shape_index", -1)
                    if (a < 0 || b < a) continue
                    for (k in a..b.coerceAtMost(limit.lastIndex)) { limit[k] = v; ways[k] = e.optLong("way_id") }
                    if (b in a + 1..points.lastIndex) roads += Road(e.optLong("way_id"), a, b, e.optDouble("speed", 0.0))
                }
                Piece(limit, ways, roads)
            }
        }.onFailure { android.util.Log.w("MateNavi", "speed limits: $it") }.getOrNull()

        /** The limit of one of Valhalla's edges: km/h, [UNLIMITED], 0 unknown. */
        fun limitOf(edge: JSONObject): Int = when (val sl: Any? = edge.opt("speed_limit")) {
            is Number -> sl.toInt()
            "unlimited" -> UNLIMITED
            else -> 0
        }

        /** Polyline with 6 decimals, as Valhalla reads it. */
        fun encode(points: List<Position>): String {
            val sb = StringBuilder()
            var lat0 = 0L; var lon0 = 0L
            fun put(v: Long) {
                var x = if (v < 0) (v shl 1).inv() else v shl 1
                while (x >= 0x20) { sb.append(((0x20 or (x and 0x1f).toInt()) + 63).toChar()); x = x shr 5 }
                sb.append((x + 63).toInt().toChar())
            }
            for (p in points) {
                val lat = Math.round(p.latitude * 1e6); val lon = Math.round(p.longitude * 1e6)
                put(lat - lat0); put(lon - lon0); lat0 = lat; lon0 = lon
            }
            return sb.toString()
        }
    }
}
