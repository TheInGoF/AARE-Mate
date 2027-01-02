// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.route.NaviDetour
import app.idmate.mate.navi.traffic.NaviClosures.ON_ROUTE_M
import app.idmate.mate.navi.traffic.NaviClosures.sameWay
import org.json.JSONArray
import org.maplibre.spatialk.geojson.Position
import kotlin.math.abs

/** TomTom's reports read and placed along a route (from NaviTraffic, Navi L-088). */
internal object NaviIncidents {
    /** What is asked of each report; [withEnd]: when it is expected to be over, too. */
    fun fields(withEnd: Boolean) = "{incidents{geometry{type,coordinates},properties{iconCategory,magnitudeOfDelay,delay,roadNumbers," +
        (if (withEnd) "endTime," else "") + "events{description}}}}"

    /** Whether the service takes the question for the end of a report; one that refuses it is asked without from then on. */
    @Volatile var endKnown = true

    /** TomTom's time ("2027-01-02T16:25:46Z") in epoch milliseconds; null for none or one not understood. */
    fun timeMs(text: String?): Long? = text?.takeIf { it.isNotBlank() && it != "null" }?.let { t -> runCatching { java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli() }.getOrNull() }

    /**
     * The reports of [list] the route [line] runs into, placed along it ([cum]: the metres to each of its points): one
     * counts when its start lies within [ON_ROUTE_M] of the line, in the route's direction.
     */
    fun place(list: JSONArray, line: List<Position>, cum: DoubleArray): List<NaviTraffic.Ahead> {
        val out = ArrayList<NaviTraffic.Ahead>()
        for (i in 0 until list.length()) {
            val o = list.getJSONObject(i)
            val coords = o.optJSONObject("geometry")?.takeIf { it.optString("type") == "LineString" }?.optJSONArray("coordinates") ?: continue
            if (coords.length() == 0) continue
            val start = at(coords, 0)
            val next = if (coords.length() > 1) at(coords, minOf(coords.length() - 1, 3)) else null
            val pr = o.optJSONObject("properties") ?: continue
            // its place along the route: the nearest point of the line, if close enough
            val best = nearest(line, 0, start)
            if (best < 0) continue
            // in the route's direction only: a closed road crossing the route (a tunnel under it) is not on it
            if (next != null && !sameWay(start, next, line, best)) continue
            val text = pr.optJSONArray("events")?.optJSONObject(0)?.optString("description").orEmpty()
            // where it ends along the route (17.11.2026: the jam's stretch coloured on the line, as Google does):
            // the route's point nearest the incident's last point, further on than its start; else its own length
            val last = at(coords, coords.length() - 1)
            var own = 0.0
            for (k in 1 until coords.length()) own += GeoMath.metres(at(coords, k - 1), at(coords, k))
            val endIdx = nearest(line, best, last)
            val endM = if (endIdx > best) cum[endIdx] else cum[best] + own.coerceAtLeast(100.0)
            val roads = pr.optJSONArray("roadNumbers")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            out += NaviTraffic.Ahead(NaviTraffic.Incident(pr.optInt("iconCategory"), start, if (pr.isNull("delay")) null else pr.optInt("delay"), text,
                pr.optInt("magnitudeOfDelay"), NaviDetour.road(roads), if (pr.isNull("endTime")) null else timeMs(pr.optString("endTime"))),
                cum[best], endM, along = endIdx > best && cum[endIdx] - cum[best] >= 0.5 * own)
        }
        return out
    }

    private fun at(coords: JSONArray, k: Int) = coords.getJSONArray(k).let { Position(longitude = it.getDouble(0), latitude = it.getDouble(1)) }

    /**
     * The point of [line] from [from] on nearest to [p], within [ON_ROUTE_M]; -1 for none. Points further north or south
     * than that are left out before the distance is reckoned: the whole way is looked at every few minutes, some ten
     * thousand points for each of some hundred reports.
     */
    private fun nearest(line: List<Position>, from: Int, p: Position): Int {
        var best = -1; var bestD = ON_ROUTE_M
        for (k in from until line.size) {
            if (abs(line[k].latitude - p.latitude) > NEAR_LAT) continue
            val d = GeoMath.metres(line[k], p)
            if (d < bestD) { bestD = d; best = k }
        }
        return best
    }

    /** More than [ON_ROUTE_M] in degrees of latitude (33 m). */
    private const val NEAR_LAT = 0.0003
}
