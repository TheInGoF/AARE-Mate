// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import app.idmate.mate.core.GeoMath
import app.idmate.mate.language.Language
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.route.NaviServer
import app.idmate.mate.navi.traffic.NaviClosures.ON_ROUTE_M
import app.idmate.mate.navi.traffic.NaviClosures.chunks
import app.idmate.mate.navi.traffic.NaviClosures.sameWay

/** F2: the traffic's own signs on the map. */
internal object NaviTraffic {
    /**
     * A jam met on this trip (System I-080): where it starts, a point a little further on its road (its direction) and
     * what it costs. Kept while the trip lasts, so a new route after leaving the guided one still knows it.
     */
    class KnownJam(val start: org.maplibre.spatialk.geojson.Position, val ahead: org.maplibre.spatialk.geojson.Position,
                   val delayS: Int, val seenAtMs: Long)

    /** One of TomTom's incidents: [kind] its icon category, [delayS] what it costs (null: unknown), [text] its words. */
    class Incident(val kind: Int, val start: org.maplibre.spatialk.geojson.Position, val delayS: Int?, val text: String,
                   /** TomTom's magnitudeOfDelay: 0 unknown, 1 minor, 2 moderate, 3 major, 4 undefined (closures) */
                   val magnitude: Int = 0,
                   /** the road it is on, as TomTom numbers it ("A9"); "" when it names none (Navi L-070) */
                   val road: String = "")
    /** An incident on the guided route, [alongM] metres from the route's start, reaching to [endM] along it. */
    class Ahead(val incident: Incident, val alongM: Double, val endM: Double = alongM,
                /** its end lies further on along the route too - only then is it coloured on the line (a jam the other way
                 *  starts at our road as well, 17.11.2026: "ein Ampelstau in die andere Richtung wurde rot angezeigt") */
                val along: Boolean = false,
                /** about an exit, an entry or a service area the route drives past without taking it ([besideRamps]) */
                val passedRamp: Boolean = false,
                /** a road closed on the route that is no road works' own ([markClosed]): shown and said as closed, kept from */
                val closed: Boolean = false) {
        fun shifted(by: Double) = Ahead(incident, alongM + by, endM + by, along, passedRamp, closed)
    }

    /**
     * Whether [a] is on the way the route takes: a closure (lane or road) only when it runs along the route ([Ahead.along]:
     * its end further on along it too) - one that begins beside the route and leaves it is a ramp's or a service area's
     * (19.11.2026: "Es gibt also irgendwo auf der Route Punkte, wo er Durchfahrtsverbote erkennt ... das werden nicht zwei
     * Autobahnsperrungen an den gleichen Stellen gestern Abend und heute Mittag gewesen sein"). Other kinds as before (an
     * accident is often a single point).
     */
    /**
     * The sign an incident ahead is shown with (Navi I-070, 27.11.2026: "er hat die Baustelle nicht als Baustelle
     * gekennzeichnet"): TomTom gave the A9's works as "Fahrbahn auf zwei Fahrstreifen verengt" (lane closed, 7) - a lane
     * closed or narrowed is road works unless its words speak of an accident or a breakdown, and a "closed" stretch the
     * route runs through is too (works with the traffic switched over); the others as they are.
     */
    fun shownKind(a: Ahead): Int = when {
        a.incident.kind == 8 && a.along && !a.closed -> 9
        a.incident.kind == 7 && !MISHAP.containsMatchIn(a.incident.text) -> 9
        else -> a.incident.kind
    }
    internal val MISHAP = Regex("(?i)unfall|panne|liegengeblieben|accident|breakdown|broken.?down")

    fun onOurWay(a: Ahead): Boolean = !a.passedRamp && ((a.incident.kind != 7 && a.incident.kind != 8) || a.along)

    /**
     * The incidents about an exit, an entry or a service area (by their words) marked where the route drives straight
     * past - no exit, entry or fork of its own within [RAMP_NEAR_M] (19.11.2026: "es war eine Spursperrung der Abfahrt und
     * deswegen zeigt er mir das an, weil ich daran vorbeifahre. Vielleicht kriegt man das auch noch irgendwie rausgefiltert,
     * wenn das geradeaus gar nicht betrifft"). [rampsAtM]: where along the route it takes a ramp or a fork.
     */
    fun besideRamps(found: List<Ahead>, rampsAtM: List<Double>): List<Ahead> = found.map { a ->
        val words = a.incident.text.lowercase(java.util.Locale.ROOT)
        val aboutRamp = RAMP_WORDS.any { it in words }
        val taken = rampsAtM.any { it >= a.alongM - RAMP_NEAR_M && it <= a.endM + RAMP_NEAR_M }
        if (aboutRamp && !taken) Ahead(a.incident, a.alongM, a.endM, a.along, passedRamp = true) else a
    }
    /** TomTom's words for a ramp or a service area (German, as asked, and English). */
    private val RAMP_WORDS = listOf("ausfahrt", "abfahrt", "auffahrt", "zufahrt", "einfahrt", "anschlussstelle", "rastanlage", "raststätte",
        "rastplatz", "parkplatz", "tankstelle", "exit", "entry", "slip road", "ramp", "service area", "rest area", "parking")
    private const val RAMP_NEAR_M = 1000.0

    /** The kinds said and shown: accident, jam, lane closed, road closed, roadworks, broken-down vehicle. */
    const val KINDS = "1,6,7,8,9,14"

    /**
     * F2 step 2: the incidents a route [line] runs into, placed along it (TomTom through the gate, present ones, in
     * stretches as [closuresAlong]); an incident counts when its start lies within [ON_ROUTE_M] of the line.
     */
    suspend fun incidentsAlong(context: android.content.Context, line: List<org.maplibre.spatialk.geojson.Position>,
                               requireComplete: Boolean = false): List<Ahead> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val base = net.prototux.aare.Settings(context).mapServer.trimEnd('/')
            if (base.isBlank() || line.size < 2) {
                if (requireComplete) throw java.io.IOException("No traffic coverage")
                return@withContext emptyList()
            }
            val cum = DoubleArray(line.size); for (i in 1 until line.size) cum[i] = cum[i - 1] + GeoMath.metres(line[i - 1], line[i])
            val client = NaviServer.client(context)
            val out = ArrayList<Ahead>()
            for (chunk in chunks(line)) {
                val box = "%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.ROOT, chunk.minOf { it.longitude } - 0.01, chunk.minOf { it.latitude } - 0.01,
                    chunk.maxOf { it.longitude } + 0.01, chunk.maxOf { it.latitude } + 0.01)
                val fields = java.net.URLEncoder.encode("{incidents{geometry{type,coordinates},properties{iconCategory,magnitudeOfDelay,delay,roadNumbers,events{description}}}}", "UTF-8")
                val url = "$base/verkehr/traffic/services/5/incidentDetails?bbox=$box&fields=$fields&categoryFilter=$KINDS&timeValidityFilter=present&language=${Language.tag()}"
                val body = client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body.string() else null }
                val list = body?.let { org.json.JSONObject(it).optJSONArray("incidents") }
                if (list == null) {
                    if (requireComplete) throw java.io.IOException("Missing incident data for part of the route")
                    continue
                }
                for (i in 0 until list.length()) {
                    val o = list.getJSONObject(i)
                    val coords = o.optJSONObject("geometry")?.takeIf { it.optString("type") == "LineString" }?.optJSONArray("coordinates") ?: continue
                    if (coords.length() == 0) continue
                    val start = coords.getJSONArray(0).let { org.maplibre.spatialk.geojson.Position(longitude = it.getDouble(0), latitude = it.getDouble(1)) }
                    val next = if (coords.length() > 1) coords.getJSONArray(minOf(coords.length() - 1, 3)).let { org.maplibre.spatialk.geojson.Position(longitude = it.getDouble(0), latitude = it.getDouble(1)) } else null
                    val pr = o.optJSONObject("properties") ?: continue
                    // its place along the route: the nearest point of the line, if close enough
                    var best = -1; var bestD = ON_ROUTE_M
                    for (k in line.indices) { val d = GeoMath.metres(line[k], start); if (d < bestD) { bestD = d; best = k } }
                    if (best < 0) continue
                    // in the route's direction only: a closed road crossing the route (a tunnel under it) is not on it
                    if (next != null && !sameWay(start, next, line, best)) continue
                    val text = pr.optJSONArray("events")?.optJSONObject(0)?.optString("description").orEmpty()
                    // where it ends along the route (17.11.2026: the jam's stretch coloured on the line, as Google does):
                    // the route's point nearest the incident's last point, further on than its start; else its own length
                    val last = coords.getJSONArray(coords.length() - 1).let { org.maplibre.spatialk.geojson.Position(longitude = it.getDouble(0), latitude = it.getDouble(1)) }
                    var own = 0.0
                    for (k in 1 until coords.length()) own += GeoMath.metres(
                        coords.getJSONArray(k - 1).let { org.maplibre.spatialk.geojson.Position(longitude = it.getDouble(0), latitude = it.getDouble(1)) },
                        coords.getJSONArray(k).let { org.maplibre.spatialk.geojson.Position(longitude = it.getDouble(0), latitude = it.getDouble(1)) })
                    var endIdx = -1; var endD = ON_ROUTE_M
                    for (k in best until line.size) { val d = GeoMath.metres(line[k], last); if (d < endD) { endD = d; endIdx = k } }
                    val endM = if (endIdx > best) cum[endIdx] else cum[best] + own.coerceAtLeast(100.0)
                    out += Ahead(Incident(pr.optInt("iconCategory"), start, if (pr.isNull("delay")) null else pr.optInt("delay"), text,
                        pr.optInt("magnitudeOfDelay"),
                        app.idmate.mate.navi.route.NaviDetour.road(pr.optJSONArray("roadNumbers")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty())), cum[best], endM, along = endIdx > best && cum[endIdx] - cum[best] >= 0.5 * own)
                }
            }
            out.distinctBy { "%.4f,%.4f".format(java.util.Locale.ROOT, it.incident.start.latitude, it.incident.start.longitude) }.sortedBy { it.alongM }
        }

    /** A jam on the route: from [fromM] to [toM] along it, costing [delayS] seconds more than driving it freely. */
    class Jam(val fromM: Double, val toM: Double, val delayS: Double) {
        val midM get() = (fromM + toM) / 2
        /** Inside it at [drivenM]: the time to its end (driving the rest at the jam's pace), else null. */
        fun leftS(drivenM: Double, freeMs: Double): Double? {
            if (drivenM < fromM || drivenM >= toM || toM <= fromM) return null
            val whole = (toM - fromM) / freeMs.coerceAtLeast(1.0) + delayS
            return whole * (toM - drivenM) / (toM - fromM)
        }
    }
}
