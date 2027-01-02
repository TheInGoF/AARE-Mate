// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.route.NaviServer
import app.idmate.mate.navi.traffic.NaviClosures.sameWay
import app.idmate.mate.navi.traffic.NaviClosures.segmentDistM
import app.idmate.mate.navi.traffic.NaviTraffic.Ahead
import app.idmate.mate.navi.traffic.NaviTraffic.Jam
import app.idmate.mate.navi.traffic.NaviTraffic.KnownJam
import app.idmate.mate.navi.traffic.NaviTraffic.onOurWay
import app.idmate.mate.navi.traffic.NaviTraffic.shownKind

/** The jams and the slow flow on a route (from NaviTraffic): what they cost, and their stretches coloured on the line. */
internal object NaviJams {
    /** A known jam lies on a route this close to one of its stretches (I-080). */
    private const val JAM_ON_ROUTE_M = 40.0
    /** The delay of the [jams] that lie on [route] in its driving direction (start within [ON_ROUTE_M], same way). */
    fun knownDelayS(route: List<org.maplibre.spatialk.geojson.Position>, jams: List<KnownJam>): Int = jams.sumOf { j ->
        // the nearest stretch of the line, not point: a motorway's points lie far apart on straight parts
        var best = -1; var bestD = JAM_ON_ROUTE_M
        for (k in 0 until route.size - 1) { val d = segmentDistM(j.start, route, k); if (d < bestD) { bestD = d; best = k } }
        if (best >= 0 && sameWay(j.start, j.ahead, route, best)) j.delayS else 0
    }

    /**
     * Which of the new [routes] (its duration in seconds and line) to guide after leaving the route: the least of
     * duration plus the known jams on it - Valhalla alone knows no traffic and led back into the jam the driver had
     * just left (22.11.2026: "Penetrantes zurück führen auf seine Wunsch Route. Weil er denkt die ist schneller.").
     */
    fun pickRoute(routes: List<Pair<Double, List<org.maplibre.spatialk.geojson.Position>>>, jams: List<KnownJam>): Int {
        if (routes.size < 2 || jams.isEmpty()) return 0
        return routes.indices.minByOrNull { routes[it].first + knownDelayS(routes[it].second, jams) } ?: 0
    }

    /**
     * The flow along the first [maxM] metres of [line]: slow stretches as (from, to, level) in metres along it
     * (17.11.2026, NaviFlowTiles.levelsAlong). Through the gate and its TomTom budget, as the closures.
     */
    suspend fun flowAlong(context: android.content.Context, line: List<org.maplibre.spatialk.geojson.Position>, maxM: Double = 30_000.0,
                          requireComplete: Boolean = false): List<NaviFlowTiles.Slow> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val base = net.prototux.aare.Settings(context).mapServer.trimEnd('/')
            if (base.isBlank() || line.size < 2 || TomTomBudget.exhausted(context, TomTomBudget.Kind.TILES)) {
                if (requireComplete) throw java.io.IOException("No traffic flow coverage")
                return@withContext emptyList()
            }
            val part = ArrayList<org.maplibre.spatialk.geojson.Position>(); var m = 0.0
            for (k in line.indices) { if (k > 0) m += GeoMath.metres(line[k - 1], line[k]); part += line[k]; if (m > maxM) break }
            val client = NaviServer.client(context)
            val fetch: (String) -> ByteArray? = { u -> runCatching { client.newCall(okhttp3.Request.Builder().url(u).build()).execute()
                .use { if (it.isSuccessful) it.body.bytes() else null } }.getOrNull() }
            val flows = NaviFlowTiles.flowLines(fetch, base, part, requireComplete)
            NaviFlowTiles.levelsAlong(part, flows).also {
                // the tile's words for the roads beside the count: which kinds the steps were taken from (Navi I-092)
                roadsSeen = flows.groupingBy { f -> f.type ?: "unnamed" }.eachCount().toSortedMap().entries.joinToString { (k, n) -> "$k $n" }
                android.util.Log.i("MateNavi", "flow along: ${flows.size} slow roads near ($roadsSeen), ${it.size} slow stretches on the route: " +
                    it.take(8).joinToString { s -> "%.0f-%.0f m L%d %.2f".format(java.util.Locale.ROOT, s.fromM, s.toM, s.grade, s.level) }) }
        }

    /** The slow roads of the last look at the flow by the tile's word for them ("Motorway 3, Major road 12"), for the log. */
    @Volatile var roadsSeen = ""
        private set

    /**
     * What the flow's slow stretches say in one line, for the diagnosis log (Navi I-092: the steps are estimates until
     * drives show what the tiles give): metres slow / jam / standing, the mean level and the minutes they would cost.
     */
    fun flowSaid(flow: List<NaviFlowTiles.Slow>, freeMs: (Double) -> Double): String {
        if (flow.isEmpty()) return "none"
        val m = DoubleArray(3); var weighed = 0.0; var len = 0.0; var costS = 0.0
        for (s in flow) {
            val l = s.toM - s.fromM
            m[s.grade.coerceIn(0, 2)] += l; weighed += s.level * l; len += l; costS += flowDelayS(s, freeMs((s.fromM + s.toM) / 2))
        }
        return "slow %.0f m, jam %.0f m, standing %.0f m, mean level %.2f, would cost %.1f min".format(java.util.Locale.ROOT, m[0], m[1], m[2],
            if (len > 0) weighed / len else 0.0, costS / 60)
    }

    /**
     * What a slow stretch costs against its road's everyday state, in seconds: the way at the speed of now (the free
     * speed times the level) less the way at the everyday speed ([NaviFlowTiles.EVERYDAY] - the wait at lights of any
     * day is no jam, Navi I-092).
     */
    fun flowDelayS(s: NaviFlowTiles.Slow, freeMs: Double): Double {
        val free = (s.toM - s.fromM) / freeMs.coerceAtLeast(1.0)
        val everyday = NaviFlowTiles.EVERYDAY[s.kind.coerceIn(NaviFlowTiles.FAST, NaviFlowTiles.TOWN)]
        return (free * (1 / s.level.coerceAtLeast(MIN_LEVEL) - 1 / everyday)).coerceAtLeast(0.0)
    }

    /**
     * O237 ("im Stau die Zeit im Stau anzeigen", as Google: "+4 min" at the jam): the jams ahead of [drivenM] with what
     * each costs. An incident's own delay from TomTom where it gives one; a slow stretch of the flow estimated from its
     * level and the route's free speed there ([freeMs], m/s; [flowDelayS]);
     * overlapping ones are one jam with the larger delay. Only those of [MIN_JAM_S] or more.
     */
    fun jams(ahead: List<Ahead>, flow: List<NaviFlowTiles.Slow>, drivenM: Double, freeMs: (Double) -> Double): List<Jam> {
        val all = ArrayList<Jam>()
        for (a in ahead) {
            if (!a.along || a.incident.kind == 8) continue
            val d = a.incident.delayS ?: continue
            // a report without a length of its own still costs its delay (it counted in the arrival before): a short stretch
            if (!onOurWay(a)) continue
            all += Jam(a.alongM, maxOf(a.endM, a.alongM + POINT_M), d.toDouble())
        }
        for (s in flow) {
            if (s.toM <= s.fromM) continue
            all += Jam(s.fromM, s.toM, flowDelayS(s, freeMs((s.fromM + s.toM) / 2)))
        }
        // one jam where they overlap or nearly touch
        val merged = ArrayList<Jam>()
        for (j in all.sortedBy { it.fromM }) {
            val last = merged.lastOrNull()
            if (last != null && j.fromM <= last.toM + JOIN_M) {
                // the same place twice (incident and flow): the larger delay; one after the other: both
                val overlap = (minOf(last.toM, j.toM) - j.fromM).coerceAtLeast(0.0)
                val delay = if (overlap > 0.5 * minOf(j.toM - j.fromM, last.toM - last.fromM)) maxOf(last.delayS, j.delayS) else last.delayS + j.delayS
                merged[merged.lastIndex] = Jam(last.fromM, maxOf(last.toM, j.toM), delay)
            } else merged += j
        }
        return merged.filter { it.toM > drivenM && it.delayS >= MIN_JAM_S }
    }
    /**
     * Navi L-068 (a): what the traffic costs on a whole route now, in seconds - the larger of TomTom's own delays for the
     * reports on its way and the jams of reports and flow ([jams]), as the look for a faster route counts it.
     */
    fun routeDelayS(reports: List<Ahead>, flow: List<NaviFlowTiles.Slow>, freeMs: (Double) -> Double): Double =
        maxOf(reports.filter { it.along && onOurWay(it) }.sumOf { (it.incident.delayS ?: 0).toDouble() }, delayAheadS(jams(reports, flow, 0.0, freeMs), 0.0))

    /** What the [jams] cost from [drivenM] on: those ahead whole, the one the car is in by its part still ahead. */
    fun delayAheadS(jams: List<Jam>, drivenM: Double): Double = jams.sumOf { j ->
        when {
            j.toM <= drivenM -> 0.0
            drivenM <= j.fromM || j.toM <= j.fromM -> j.delayS
            else -> j.delayS * (j.toM - drivenM) / (j.toM - j.fromM)
        }
    }
    private const val POINT_M = 50.0
    /** A level below this is taken as this (a road standing still for the moment is not a wait without end). */
    private const val MIN_LEVEL = 0.08
    private const val JOIN_M = 200.0
    const val MIN_JAM_S = 60.0

    /**
     * The jams' stretches on the route [line] as three GeoJSON line collections - slow (orange), jam (red), standing
     * (dark red), as Google colours the route (17.11.2026: "Stau-Anteile auf der Navigationslinie werden noch nicht
     * eingefärbt"). Closures stay the red crosses; what is driven already is left out.
     */
    /**
     * Navi I-070: the road works on the route (as shown, [shownKind] 9) as stretches of the drawn [line], from where the car
     * is (or they begin) to their end - a GeoJSON FeatureCollection; [scale] as for [stretches].
     */
    fun worksStretches(line: List<org.maplibre.spatialk.geojson.Position>, ahead: List<Ahead>, drivenM: Double, scale: Double = 1.0): String {
        val ranges = ahead.filter { onOurWay(it) && shownKind(it) == 9 }
            .map { maxOf(it.alongM, drivenM) * scale to maxOf(it.endM, it.alongM + 100) * scale }.filter { (a, b) -> b - a >= 20 }
        return linesAlong(line, ranges)
    }

    /** Stretches of [line] between metres along it, as a GeoJSON FeatureCollection of lines. */
    fun linesAlong(line: List<org.maplibre.spatialk.geojson.Position>, ranges: List<Pair<Double, Double>>): String {
        if (line.size < 2 || ranges.isEmpty()) return "{\"type\":\"FeatureCollection\",\"features\":[]}"
        val cum = DoubleArray(line.size); for (i in 1 until line.size) cum[i] = cum[i - 1] + GeoMath.metres(line[i - 1], line[i])
        fun at(m: Double): org.maplibre.spatialk.geojson.Position {
            if (m <= 0) return line.first()
            var k = 1; while (k < line.size - 1 && cum[k] < m) k++
            val seg = cum[k] - cum[k - 1]; val f = if (seg <= 0) 0.0 else ((m - cum[k - 1]) / seg).coerceIn(0.0, 1.0)
            return org.maplibre.spatialk.geojson.Position(longitude = line[k - 1].longitude + (line[k].longitude - line[k - 1].longitude) * f,
                latitude = line[k - 1].latitude + (line[k].latitude - line[k - 1].latitude) * f)
        }
        val feats = ranges.map { (a0, b0) ->
            val a = a0.coerceIn(0.0, cum.last()); val b = b0.coerceIn(a, cum.last())
            val pts = ArrayList<org.maplibre.spatialk.geojson.Position>(); pts += at(a)
            for (k in line.indices) if (cum[k] > a && cum[k] < b) pts += line[k]
            pts += at(b)
            "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":" +
                pts.joinToString(",", "[", "]") { "[%.6f,%.6f]".format(java.util.Locale.ROOT, it.longitude, it.latitude) } + "}}"
        }
        return feats.joinToString(",", "{\"type\":\"FeatureCollection\",\"features\":[", "]}")
    }

    fun stretches(line: List<org.maplibre.spatialk.geojson.Position>, ahead: List<Ahead>, drivenM: Double,
                  flow: List<NaviFlowTiles.Slow> = emptyList(),
                  /** [line] is the drawn (smoothed) line: metres of the route's own geometry times this */
                  scale: Double = 1.0): Triple<String, String, String> {
        val cum = DoubleArray(line.size); for (i in 1 until line.size) cum[i] = cum[i - 1] + GeoMath.metres(line[i - 1], line[i])
        fun at(m: Double): org.maplibre.spatialk.geojson.Position {
            if (m <= 0 || line.size < 2) return line.first()
            var k = 1; while (k < line.size - 1 && cum[k] < m) k++
            val seg = cum[k] - cum[k - 1]; val f = if (seg <= 0) 0.0 else ((m - cum[k - 1]) / seg).coerceIn(0.0, 1.0)
            return org.maplibre.spatialk.geojson.Position(longitude = line[k - 1].longitude + (line[k].longitude - line[k - 1].longitude) * f,
                latitude = line[k - 1].latitude + (line[k].latitude - line[k - 1].latitude) * f)
        }
        fun slice(a: Double, b: Double): String {
            val pts = ArrayList<org.maplibre.spatialk.geojson.Position>(); pts += at(a)
            for (k in line.indices) if (cum[k] > a && cum[k] < b) pts += line[k]
            pts += at(b)
            return pts.joinToString(",", "[", "]") { "[%.6f,%.6f]".format(java.util.Locale.ROOT, it.longitude, it.latitude) }
        }
        val levels = arrayOf(ArrayList<String>(), ArrayList(), ArrayList())
        if (line.size >= 2) for (a in ahead) {
            val i = a.incident
            if (i.kind == 8 || !a.along) continue        // road closed: its own red cross; not along our way: not coloured
            val lvl = when (i.magnitude) {
                3 -> 2; 2 -> 1; 1 -> 0
                else -> if ((i.delayS ?: 0) >= 600) 1 else if (i.kind == 6 || (i.delayS ?: 0) > 0) 0 else -1
            }
            if (lvl < 0) continue
            val from = maxOf(a.alongM, drivenM) * scale; val to = minOf(maxOf(a.endM, a.alongM + 50) * scale, cum.last())
            if (to - from < 20) continue
            levels[lvl] += "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":${slice(from, to)}}}"
        }
        // the flow's slow stretches (where an incident covers the same place, both are drawn; the darker lies on top)
        if (line.size >= 2) for ((f, t, lvl) in flow) {
            val from = maxOf(f, drivenM) * scale; val to = minOf(t * scale, cum.last())
            if (to - from < 20) continue
            levels[lvl] += "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":${slice(from, to)}}}"
        }
        fun fc(l: List<String>) = l.joinToString(",", "{\"type\":\"FeatureCollection\",\"features\":[", "]}")
        return Triple(fc(levels[0]), fc(levels[1]), fc(levels[2]))
    }
}
