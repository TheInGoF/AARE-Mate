// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import app.idmate.mate.core.GeoMath
import app.idmate.mate.language.Language
import app.idmate.mate.navi.route.NaviServer
import app.idmate.mate.navi.traffic.NaviTraffic.Ahead
import app.idmate.mate.navi.traffic.NaviTraffic.Incident
import app.idmate.mate.navi.traffic.NaviTraffic.MISHAP

/** The closed roads on a route (from NaviTraffic): found for planning, kept from, told apart from road works, placed along the way. */
internal object NaviClosures {
    /**
     * F2 step 3: the closed roads a route [line] runs over, as points on them for Valhalla to keep away from. TomTom's
     * incidents through the gate (/verkehr/traffic/services/5/incidentDetails, closures only, present ones), asked for
     * stretches of the route at most [CHUNK_M] long (TomTom answers areas up to 10,000 km²); a closure counts when it
     * lies within [ON_ROUTE_M] of the line. The points are inside the closed stretch, away from its ends, so a road
     * crossing it is not taken out too.
     */
    suspend fun closuresAlong(context: android.content.Context, line: List<org.maplibre.spatialk.geojson.Position>): List<List<org.maplibre.spatialk.geojson.Position>> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val base = net.prototux.aare.Settings(context).mapServer.trimEnd('/')
            if (base.isBlank() || line.size < 2) return@withContext emptyList()
            val client = NaviServer.client(context)
            val out = ArrayList<List<org.maplibre.spatialk.geojson.Position>>()
            val works = ArrayList<String>()
            // Navi E-035 (27.11.2026: "Autobahnbaustellen, da fährt man grundsätzlich erstmal durch … nur wegen einer Baustelle
            // muss er nicht umleiten, wegen einer Straßensperrung schon"): road works and narrowed lanes on a motorway, and the
            // motorway closures TomTom gives for them (a carriageway closed, the traffic switched over), kept apart
            val motorwayWorks = ArrayList<List<org.maplibre.spatialk.geojson.Position>>()
            val motorwayClosed = ArrayList<Pair<List<org.maplibre.spatialk.geojson.Position>, Boolean>>()
            for (chunk in chunks(line)) {
                val minLon = chunk.minOf { it.longitude } - 0.01; val maxLon = chunk.maxOf { it.longitude } + 0.01
                val minLat = chunk.minOf { it.latitude } - 0.01; val maxLat = chunk.maxOf { it.latitude } + 0.01
                val fields = java.net.URLEncoder.encode("{incidents{geometry{type,coordinates},properties{iconCategory,magnitudeOfDelay,roadNumbers,events{description}}}}", "UTF-8")
                // the box formatted on its own: the encoded fields hold "%7B..." that format() would take for its own
                val box = "%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.ROOT, minLon, minLat, maxLon, maxLat)
                // closures (8), and road works (9) for the log only (24.11.2026, 19:30: led through road works no closure
                // had been reported for - whether TomTom knew them could not be seen)
                val url = "$base/verkehr/traffic/services/5/incidentDetails?bbox=$box&fields=$fields&categoryFilter=7,8,9&timeValidityFilter=present&language=${Language.tag()}"
                val body = client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body.string() else null } ?: continue
                val incidents = org.json.JSONObject(body).optJSONArray("incidents") ?: continue
                for (i in 0 until incidents.length()) {
                    val g = incidents.getJSONObject(i).optJSONObject("geometry") ?: continue
                    val coords = g.optJSONArray("coordinates") ?: continue
                    val pts = if (g.optString("type") == "LineString") (0 until coords.length()).map { k -> coords.getJSONArray(k).let {
                        org.maplibre.spatialk.geojson.Position(longitude = it.getDouble(0), latitude = it.getDouble(1)) } } else continue
                    val props = incidents.getJSONObject(i).optJSONObject("properties")
                    val kind = props?.optInt("iconCategory") ?: 0
                    val motorway = onMotorway(props)
                    // E-035: lanes narrowed or works on a motorway mark the works there; no closure themselves
                    if (motorway && (kind == 7 || kind == 9)) motorwayWorks += pts
                    if (kind == 7) continue
                    if (kind == 9) {
                        val on = onRoute(pts, chunk)
                        if (on.isNotEmpty()) works += "%d m (magnitude %d)".format(java.util.Locale.ROOT,
                            on.sumOf { l -> l.zipWithNext { p, q -> GeoMath.metres(p, q) }.sum() }.toInt(), props.optInt("magnitudeOfDelay"))
                        continue
                    }
                    // the part of the closed stretch the route runs on (19.11.2026: see onRoute); on a motorway weighed below
                    val on = onRoute(pts, chunk)
                    // Navi L-069: what is said of the closed stretch, for the words to the driver
                    if (on.isNotEmpty()) {
                        val words = app.idmate.mate.navi.route.NaviDetour.Words(
                            props?.optJSONArray("roadNumbers")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
                            props?.optJSONArray("events")?.let { a -> (0 until a.length()).map { a.optJSONObject(it)?.optString("description").orEmpty() } }.orEmpty())
                        if (closedWords.size > 2_000) closedWords.clear()
                        on.forEach { closedWords[closedKey(it)] = words }
                    }
                    if (motorway) on.forEach { motorwayClosed += it to worksWords(props) } else out += on
                }
            }
            // E-035: a motorway closure that is the works' (its words say so, or works or narrowed lanes lie within
            // [WORKS_NEAR_M]) is driven through; one without any works is a closure as before
            var throughWorks = 0
            for ((l, said) in motorwayClosed) {
                if (said || motorwayWorks.any { w -> near(w, l, WORKS_NEAR_M) }) throughWorks++ else out += l
            }
            if (throughWorks > 0) net.prototux.aare.DiagLog.add("closures on the motorway taken as road works, driven through: $throughWorks", area = "NAVI")
            if (works.isNotEmpty()) net.prototux.aare.DiagLog.add("road works on the route (not avoided): ${works.size} - ${works.take(6).joinToString()}", area = "NAVI")
            // and the closed roads of the flow tiles - they mark whole closed roads where the incidents name a piece
            val fetch: (String) -> ByteArray? = { u -> runCatching { client.newCall(okhttp3.Request.Builder().url(u).build()).execute()
                .use { if (it.isSuccessful) it.body.bytes() else null } }.getOrNull() }
            val flow = NaviFlowTiles.closedLines(fetch, base, line)
            var fromFlow = 0
            var told = 0
            for (l in flow) {
                val parts = onRoute(l, line)
                // E-035: a closed carriageway of the flow tiles at motorway works is the works' too
                if (parts.isNotEmpty() && motorwayWorks.any { w -> near(w, l, WORKS_NEAR_M) }) { throughWorks++; continue }
                if (parts.isNotEmpty()) { out += parts; fromFlow++; continue }
                // for checking: a closed line near the route that was not taken - how near, which way
                if (told < 8) {
                    val d = l.minOf { p -> line.minOf { GeoMath.metres(it, p) } }
                    if (d < 100) { told++; android.util.Log.i("MateNavi", "closure not taken: %.5f,%.5f-%.5f,%.5f nearest %.0f m".format(java.util.Locale.ROOT,
                        l.first().latitude, l.first().longitude, l.last().latitude, l.last().longitude, d)) }
                }
            }
            android.util.Log.i("MateNavi", "closures along: ${out.size - fromFlow} from incidents, $fromFlow from ${flow.size} closed flow lines")
            out.distinctBy { it.first().let { p -> "%.5f,%.5f".format(java.util.Locale.ROOT, p.latitude, p.longitude) } }
        }

    /** Navi L-069: the road numbers and words of the closed stretches found by [closuresAlong], by [closedKey]. */
    val closedWords = java.util.concurrent.ConcurrentHashMap<String, app.idmate.mate.navi.route.NaviDetour.Words>()
    fun closedKey(l: List<org.maplibre.spatialk.geojson.Position>): String =
        l.first().let { p -> "%.5f,%.5f".format(java.util.Locale.ROOT, p.latitude, p.longitude) }

    /** E-035: works or narrowed lanes this near a motorway closure make it the works'. */
    const val WORKS_NEAR_M = 1_500.0

    /** Whether TomTom's incident lies on a motorway: a road number "A 9", "A9", "E 51" among its roads. */
    fun onMotorway(props: org.json.JSONObject?): Boolean {
        val a = props?.optJSONArray("roadNumbers") ?: return false
        return (0 until a.length()).any { MOTORWAY.matches(a.optString(it).trim()) }
    }
    private val MOTORWAY = Regex("^[AE] ?\\d{1,3}.*")

    /** Whether TomTom's words for an incident speak of road works (the closure is the works' own). */
    fun worksWords(props: org.json.JSONObject?): Boolean {
        val ev = props?.optJSONArray("events") ?: return false
        return (0 until ev.length()).any { i -> WORKS.containsMatchIn(ev.optJSONObject(i)?.optString("description").orEmpty()) }
    }
    private val WORKS = Regex("(?i)baustelle|bauarbeit|arbeitsstelle|verkehrsführung|gegenverkehr|road ?works|construction|contraflow|maintenance")

    /** Whether any point of [a] lies within [m] of any point of [b]. */
    fun near(a: List<org.maplibre.spatialk.geojson.Position>, b: List<org.maplibre.spatialk.geojson.Position>, m: Double): Boolean =
        a.any { p -> b.any { q -> GeoMath.metres(p, q) <= m } }

    /** Whether the closure [pts] near its point [p] runs along [line] (close by and in its direction, either way). */
    private fun runsAlong(p: org.maplibre.spatialk.geojson.Position, pts: List<org.maplibre.spatialk.geojson.Position>,
                          line: List<org.maplibre.spatialk.geojson.Position>): Boolean {
        val k = line.indices.minByOrNull { GeoMath.metres(line[it], p) } ?: return false
        if (GeoMath.metres(line[k], p) >= ON_ROUTE_M) return false
        val j = pts.indices.minByOrNull { GeoMath.metres(pts[it], p) } ?: return false
        return sameWay(pts[maxOf(0, j - 1)], pts[minOf(pts.size - 1, j + 1)], line, k, either = true)
    }

    /**
     * The parts of the closed stretch [pts] the route [line] runs on, each at least [MIN_ON_ROUTE_M] long (19.11.2026, the
     * log: 40 closed stretches "along" the routes, none of them free - the other carriageway and the closed accesses of
     * service areas counted, since a closure counted where any point of it lay within 25 m in either direction). A point
     * counts when it lies on the same road (within [SAME_ROAD_M], either way: a closed street in town) or close by in the
     * route's own direction (within [ON_ROUTE_M]: not the other carriageway). A ramp touching the route for a few metres
     * gives nothing - its points beside the motorway would close the motorway itself; a long tunnel the route runs on in
     * part gives that part.
     */
    fun onRoute(pts: List<org.maplibre.spatialk.geojson.Position>, line: List<org.maplibre.spatialk.geojson.Position>): List<List<org.maplibre.spatialk.geojson.Position>> {
        val samples = inside(pts, SAMPLE_M, 0.0).ifEmpty { pts }
        val out = ArrayList<List<org.maplibre.spatialk.geojson.Position>>()
        var run = ArrayList<org.maplibre.spatialk.geojson.Position>()
        fun close() { if (run.size * SAMPLE_M >= MIN_ON_ROUTE_M) out += run; run = ArrayList() }
        for ((i, p) in samples.withIndex()) {
            val k = line.indices.minByOrNull { GeoMath.metres(line[it], p) }
            // to the line itself, not to its nearest point (the route's points lie up to some 50 m apart)
            val d = k?.let { segmentDistM(p, line, it) } ?: Double.MAX_VALUE
            val a = samples[maxOf(0, i - 1)]; val b = samples[minOf(samples.size - 1, i + 1)]
            val on = k != null && (d <= SAME_ROAD_M && sameWay(a, b, line, k, either = true) || d <= ON_ROUTE_M && sameWay(a, b, line, k))
            if (on) run += p else close()
        }
        close()
        return out
    }

    /** Metres from [p] to [line] near its point [k] (the segments before and after it). */
    internal fun segmentDistM(p: org.maplibre.spatialk.geojson.Position, line: List<org.maplibre.spatialk.geojson.Position>, k: Int): Double {
        val kx = Math.cos(Math.toRadians(p.latitude)) * 111_320.0
        fun xy(q: org.maplibre.spatialk.geojson.Position) = (q.longitude - p.longitude) * kx to (q.latitude - p.latitude) * 111_320.0
        var best = GeoMath.metres(line[k], p)
        for (j in maxOf(0, k - 1) until minOf(line.size - 1, k + 1)) {
            val (ax, ay) = xy(line[j]); val (bx, by) = xy(line[j + 1])
            val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
            val t = if (l2 > 0) (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0) else 0.0
            best = minOf(best, Math.hypot(ax + t * dx, ay + t * dy))
        }
        return best
    }

    /**
     * The points Valhalla keeps away from: inside each closed part, every [DENSE_M] - at most [MAX_POINTS] in all, spread
     * over the parts, one at least for each (Valhalla takes 50: 1647 were refused with every request, 19.11.2026).
     */
    fun excludePoints(lines: List<List<org.maplibre.spatialk.geojson.Position>>): List<org.maplibre.spatialk.geojson.Position> {
        val per = lines.map { inside(it, DENSE_M, DENSE_END_M) }.filter { it.isNotEmpty() }
        if (per.sumOf { it.size } <= MAX_POINTS) return per.flatten()
        val each = maxOf(1, MAX_POINTS / maxOf(1, per.size))
        return per.flatMap { ps -> if (ps.size <= each) ps else (0 until each).map { j -> ps[(j * (ps.size - 1)) / maxOf(1, each - 1)] }.distinct() }
            .take(MAX_POINTS)
    }

    /**
     * The points kept from for a closure found on the way ([fresh]) beside those the trip has already ([known]), never
     * more than Valhalla takes ([MAX_POINTS]; Navi L-088): a closure of some km alone fills that, and with the planned
     * trip's points every request for a way round it was refused. Each side is thinned out evenly where both do not fit.
     */
    fun together(fresh: List<org.maplibre.spatialk.geojson.Position>, known: List<org.maplibre.spatialk.geojson.Position>): List<org.maplibre.spatialk.geojson.Position> {
        val rest = known.filter { it !in fresh }
        if (fresh.size + rest.size <= MAX_POINTS) return fresh + rest
        fun thinned(ps: List<org.maplibre.spatialk.geojson.Position>, n: Int) =
            if (ps.size <= n) ps else if (n <= 1) ps.take(n) else (0 until n).map { ps[it * (ps.size - 1) / (n - 1)] }
        val kept = thinned(fresh, maxOf(MAX_POINTS / 2, MAX_POINTS - rest.size))
        return kept + thinned(rest, MAX_POINTS - kept.size)
    }

    /**
     * How many metres of [route] still run on the closed [lines] (checked every ~20 m, close by and along them), leaving
     * out [FREE_ENDS_M] at the start and the end - a trip may start or end on a closed road. 0: the route is free.
     */
    fun onClosures(route: List<org.maplibre.spatialk.geojson.Position>, lines: List<List<org.maplibre.spatialk.geojson.Position>>): Double {
        if (route.size < 2 || lines.isEmpty()) return 0.0
        // System I-153 (seconds on the screen's thread for a long route): a stretch is only measured against the points
        // in its box - the box wider than the 12 m asked for below, so nothing near is left out - and not at all when
        // the route never comes there
        var w = Double.MAX_VALUE; var s = Double.MAX_VALUE; var e = -Double.MAX_VALUE; var n = -Double.MAX_VALUE
        for (p in route) { w = minOf(w, p.longitude); e = maxOf(e, p.longitude); s = minOf(s, p.latitude); n = maxOf(n, p.latitude) }
        val near = ArrayList<List<org.maplibre.spatialk.geojson.Position>>(); val boxes = ArrayList<DoubleArray>()
        for (l in lines) {
            if (l.isEmpty()) continue
            val b = doubleArrayOf(l.minOf { it.longitude } - BOX_LON, l.minOf { it.latitude } - BOX_LAT, l.maxOf { it.longitude } + BOX_LON, l.maxOf { it.latitude } + BOX_LAT)
            if (b[0] <= e && b[2] >= w && b[1] <= n && b[3] >= s) { near += l; boxes += b }
        }
        if (near.isEmpty()) return 0.0
        val cum = DoubleArray(route.size); for (i in 1 until route.size) cum[i] = cum[i - 1] + GeoMath.metres(route[i - 1], route[i])
        var on = 0.0; var last = -1e9
        for (i in route.indices) {
            if (cum[i] - last < 20 || cum[i] < FREE_ENDS_M || cum.last() - cum[i] < FREE_ENDS_M) continue
            last = cum[i]
            val p = route[i]
            if (near.indices.any { k ->
                    val b = boxes[k]; val l = near[k]
                    p.longitude >= b[0] && p.longitude <= b[2] && p.latitude >= b[1] && p.latitude <= b[3] &&
                        l.any { GeoMath.metres(it, p) < 12 } && runsAlong(p, l, route) }) on += 20
        }
        return on
    }

    /**
     * Thin areas along the closed [lines] for Valhalla's exclude_polygons - the whole road, not points (17.11.2026: "das
     * setzt die ganze Straße ... nicht nur punktuell"): a narrow box round each piece of the stretch, [CLEAR_END_M] short
     * of its ends so the roads at its junctions stay open.
     */
    fun excludeAreas(lines: List<List<org.maplibre.spatialk.geojson.Position>>, maxVertices: Int = MAX_VERTICES): List<List<org.maplibre.spatialk.geojson.Position>> {
        // one narrow band per stretch (left side forward, right side back), few corners: Valhalla takes at most 100
        // corners for all its areas (error 176, 17.11.2026 - the boxes went over it and the areas were never used)
        val out = ArrayList<List<org.maplibre.spatialk.geojson.Position>>(); var used = 0; var perimeter = 0.0
        for (l in lines) {
            val len = (1 until l.size).sumOf { GeoMath.metres(l[it - 1], l[it]) }
            val pts = inside(l, maxOf(25.0, (len - 2 * CLEAR_END_M) / 6), CLEAR_END_M).let { if (it.size == 1) listOf(it[0], it[0]) else it }
            val ring = band(pts, 4.0)
            // and at most [MAX_PERIMETER_M] of edges for all of them (Valhalla's max_exclude_polygons_length, 10 km)
            val edge = (1 until ring.size).sumOf { GeoMath.metres(ring[it - 1], ring[it]) }
            if (used + ring.size > maxVertices || perimeter + edge > MAX_PERIMETER_M) break
            out += ring; used += ring.size; perimeter += edge
        }
        return out
    }

    private fun band(pts: List<org.maplibre.spatialk.geojson.Position>, halfM: Double): List<org.maplibre.spatialk.geojson.Position> {
        val k = Math.cos(Math.toRadians(pts[0].latitude)) * 111_320.0
        fun side(i: Int, sign: Double): org.maplibre.spatialk.geojson.Position {
            val a = pts[maxOf(0, i - 1)]; val b = pts[minOf(pts.size - 1, i + 1)]
            var dx = (b.longitude - a.longitude) * k; var dy = (b.latitude - a.latitude) * 111_320.0
            val len = Math.hypot(dx, dy).takeIf { it > 0.1 } ?: run { dx = 1.0; dy = 0.0; 1.0 }
            val nx = -dy / len * halfM * sign; val ny = dx / len * halfM * sign
            return org.maplibre.spatialk.geojson.Position(longitude = pts[i].longitude + nx / k, latitude = pts[i].latitude + ny / 111_320.0)
        }
        val left = pts.indices.map { side(it, 1.0) }; val right = pts.indices.reversed().map { side(it, -1.0) }
        return left + right + listOf(left[0])
    }

    /** Points inside a closed stretch: every [STEP_M] from [END_M] after its start to [END_M] before its end, or its middle. */
    fun inside(pts: List<org.maplibre.spatialk.geojson.Position>, step: Double = STEP_M, end: Double = END_M): List<org.maplibre.spatialk.geojson.Position> {
        if (pts.size < 2) return emptyList()
        val cum = DoubleArray(pts.size); for (i in 1 until pts.size) cum[i] = cum[i - 1] + GeoMath.metres(pts[i - 1], pts[i])
        val len = cum.last()
        val marks = if (len < 2 * end + 1) listOf(len / 2) else generateSequence(end) { it + step }.takeWhile { it <= len - end }.toList()
        return marks.map { m ->
            val j = (1 until pts.size).first { cum[it] >= m }
            val t = if (cum[j] > cum[j - 1]) (m - cum[j - 1]) / (cum[j] - cum[j - 1]) else 0.0
            org.maplibre.spatialk.geojson.Position(longitude = pts[j - 1].longitude + t * (pts[j].longitude - pts[j - 1].longitude),
                latitude = pts[j - 1].latitude + t * (pts[j].latitude - pts[j - 1].latitude))
        }
    }

    /**
     * Whether a-b runs along [line] at its point [k] (within [SAME_WAY_DEG]); [either]: in either direction (a closure
     * blocks both ways for the route, an incident counts in the driving direction only).
     */
    fun sameWay(a: org.maplibre.spatialk.geojson.Position, b: org.maplibre.spatialk.geojson.Position, line: List<org.maplibre.spatialk.geojson.Position>,
                k: Int, either: Boolean = false): Boolean {
        if (line.size < 2) return true
        val p = line[maxOf(0, minOf(k, line.size - 2))]; val q = line[maxOf(1, minOf(k + 1, line.size - 1))]
        var d = Math.abs(bearing(a, b) - bearing(p, q)) % 360.0
        if (d > 180) d = 360 - d
        return d <= SAME_WAY_DEG || (either && d >= 180 - SAME_WAY_DEG)
    }

    private fun bearing(a: org.maplibre.spatialk.geojson.Position, b: org.maplibre.spatialk.geojson.Position): Double {
        val y = (b.longitude - a.longitude) * Math.cos(Math.toRadians(a.latitude))
        val x = b.latitude - a.latitude
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360
    }

    /** The line in stretches of at most [CHUNK_M]. */
    internal fun chunks(line: List<org.maplibre.spatialk.geojson.Position>): List<List<org.maplibre.spatialk.geojson.Position>> {
        val out = ArrayList<List<org.maplibre.spatialk.geojson.Position>>()
        var cur = ArrayList<org.maplibre.spatialk.geojson.Position>(); var m = 0.0
        for (p in line) {
            if (cur.isNotEmpty()) m += GeoMath.metres(cur.last(), p)
            cur += p
            if (m >= CHUNK_M) { out += cur; cur = arrayListOf(p); m = 0.0 }
        }
        if (cur.size > 1) out += cur
        return out
    }

    private const val CHUNK_M = 60_000.0
    internal const val ON_ROUTE_M = 25.0
    private const val SAME_WAY_DEG = 40.0
    private const val END_M = 40.0
    private const val STEP_M = 300.0
    private const val DENSE_M = 50.0
    /** Valhalla's limit of excluded places is 50 (its default service limit); a few kept free. */
    const val MAX_POINTS = 48
    private const val MAX_PERIMETER_M = 9_000.0
    private const val SAMPLE_M = 25.0
    private const val SAME_ROAD_M = 10.0
    private const val MIN_ON_ROUTE_M = 200.0
    private const val DENSE_END_M = 20.0
    private const val FREE_ENDS_M = 400.0   // a start or destination in a closed block cannot be helped
    private const val CLEAR_END_M = 15.0
    // around a stretch's box in [onClosures], in degrees: more than its 12 m anywhere (22 m north-south, east-west up to 86° of latitude)
    private const val BOX_LAT = 0.0002
    private const val BOX_LON = 0.002
    private const val MAX_VERTICES = 96

    /**
     * Navi I-097 (04.12.2026, the A9 closed after an accident: "Zu einem hat er ja die Vollsperrung nicht erkannt. Oder
     * erkannt, aber nicht davor gewarnt"): every closed stretch the route ran through was shown and said as road works
     * ([shownKind], from the motorway works whose carriageway TomTom marks closed) - a road closed for an accident too.
     * Now the closures on the route are told apart as when planning (Navi E-035): on a motorway a closure is the works'
     * when its words say so or works or narrowed lanes lie within [WORKS_NEAR_M] of it; every other one is closed
     * ([Ahead.closed]) - one whose words speak of an accident always, and one off the motorways always.
     */
    fun markClosed(found: List<Ahead>): List<Ahead> = found.map { a ->
        if (a.incident.kind != 8 || !a.along || a.passedRamp) return@map a
        // a closed road of the flow tiles has neither road number nor words ([placeClosed]): weighed as a motorway's, so
        // the closed carriageway of motorway works is driven through as when planning (Navi I-101)
        val fromFlow = a.incident.road.isEmpty() && a.incident.text.isEmpty()
        val works = (fromFlow || MOTORWAY.matches(a.incident.road.trim())) && !MISHAP.containsMatchIn(a.incident.text) &&
            (WORKS.containsMatchIn(a.incident.text) || found.any { w -> w !== a && w.along &&
                (w.incident.kind == 9 || (w.incident.kind == 7 && !MISHAP.containsMatchIn(w.incident.text))) &&
                w.alongM <= a.endM + WORKS_NEAR_M && w.endM >= a.alongM - WORKS_NEAR_M })
        if (works == !a.closed) a else Ahead(a.incident, a.alongM, a.endM, a.along, a.passedRamp, closed = !works)
    }

    /**
     * Navi I-097: the roads the flow tiles mark closed on the first [maxM] metres of [line], placed along it as closures
     * (they mark a whole closed road where the incidents name a piece or nothing) - they were only looked at when
     * planning, never on the way. Through the gate, the same tiles as [flowAlong].
     */
    suspend fun closedFlowAlong(context: android.content.Context, line: List<org.maplibre.spatialk.geojson.Position>, maxM: Double = 30_000.0): List<Ahead> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val base = net.prototux.aare.Settings(context).mapServer.trimEnd('/')
            if (base.isBlank() || line.size < 2 || TomTomBudget.exhausted(context, TomTomBudget.Kind.TILES)) return@withContext emptyList()
            val part = ArrayList<org.maplibre.spatialk.geojson.Position>(); var m = 0.0
            for (k in line.indices) { if (k > 0) m += GeoMath.metres(line[k - 1], line[k]); part += line[k]; if (m > maxM) break }
            val client = NaviServer.client(context)
            val fetch: (String) -> ByteArray? = { u -> runCatching { client.newCall(okhttp3.Request.Builder().url(u).build()).execute()
                .use { if (it.isSuccessful) it.body.bytes() else null } }.getOrNull() }
            placeClosed(part, NaviFlowTiles.closedLines(fetch, base, part))
        }

    /** The closed [lines] where the route [line] runs on them ([onRoute]), as closures along it; "" for their words. */
    fun placeClosed(line: List<org.maplibre.spatialk.geojson.Position>, lines: List<List<org.maplibre.spatialk.geojson.Position>>): List<Ahead> {
        if (line.size < 2) return emptyList()
        val cum = DoubleArray(line.size); for (i in 1 until line.size) cum[i] = cum[i - 1] + GeoMath.metres(line[i - 1], line[i])
        fun at(p: org.maplibre.spatialk.geojson.Position) = cum[line.indices.minByOrNull { GeoMath.metres(line[it], p) } ?: 0]
        val pieces = lines.flatMap { onRoute(it, line) }.filter { it.size >= 2 }.map { on ->
            val a = at(on.first()); val b = at(on.last())
            Ahead(Incident(8, if (a <= b) on.first() else on.last(), null, ""), minOf(a, b), maxOf(a, b), along = true)
        }.sortedBy { it.alongM }
        // a road closed across tiles comes in pieces: one closure, said and handled once (Navi I-101)
        val out = ArrayList<Ahead>()
        for (p in pieces) {
            val last = out.lastOrNull()
            if (last != null && p.alongM <= last.endM + PIECE_JOIN_M) out[out.lastIndex] = Ahead(last.incident, last.alongM, maxOf(last.endM, p.endM), along = true)
            else out += p
        }
        return out
    }
    private const val PIECE_JOIN_M = 300.0

    /**
     * The closures of the flow tiles ([flow]) beside the reported ones ([reported]): one that a reported closure covers
     * already is left out (within [SAME_M] along the route).
     */
    fun withClosedFlow(reported: List<Ahead>, flow: List<Ahead>): List<Ahead> =
        (reported + flow.filter { f -> reported.none { r -> r.incident.kind == 8 && r.alongM <= f.endM + SAME_M && r.endM >= f.alongM - SAME_M } }).sortedBy { it.alongM }
    private const val SAME_M = 500.0
}
