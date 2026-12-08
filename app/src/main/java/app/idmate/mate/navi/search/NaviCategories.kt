// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.search

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.guide.NaviRest
import org.maplibre.spatialk.geojson.Position

/**
 * Categories in the search (F6 step 3, O189 "Kategorien (Lader, Rastplatz)", as Google Maps offers them): the nearest
 * fast chargers or service areas - while guiding the ones ahead on the route (within [ROUTE_M] of it) by the way to
 * them, otherwise the ones around by the straight distance. A typed word can ask for them too.
 */
internal object NaviCategories {
    enum class Kind { CHARGER, REST }

    /** One found: where, its line in the list, how far (metres; along the route while guiding). */
    class Found(val at: Position, val metres: Double, val charger: Charger? = null, val rest: NaviRest.Stop? = null)

    private val WORDS = mapOf(
        Kind.CHARGER to listOf("lader", "laden", "ladesaule", "ladestation", "schnelllader", "supercharger", "ladepunkt",
            "charger", "chargers", "charging", "chargepoint"),
        Kind.REST to listOf("rastplatz", "raststatte", "rasthof", "rastanlage", "pause", "reststop", "restarea", "services"))

    /**
     * The category a typed text asks for, if it is one of its words as a whole (forgiving typos). Only a whole word:
     * a beginning typed so far ("Lade" on the way to Ladenburg, "Rest" to Restaurant) asks for nothing yet (Navi I-060a).
     */
    fun asked(query: String): Kind? {
        val w = NaviFuzzy.words(query).singleOrNull() ?: return null
        if (w.length < 4) return null
        return WORDS.entries.firstOrNull { (_, words) -> words.any { matches(w, it) } }?.key
    }

    /** [typed] is [word]: the same, or with a typo or two by length - but never only its beginning, nor the word going on. */
    private fun matches(typed: String, word: String): Boolean {
        if (typed == word) return true
        if (word.startsWith(typed) || typed.startsWith(word) || kotlin.math.abs(typed.length - word.length) > 1) return false
        val allowed = when { typed.length <= 4 -> 0.0; typed.length <= 7 -> 1.0; else -> 2.0 }
        return allowed > 0.0 && NaviFuzzy.distance(typed, word) <= allowed
    }

    /**
     * The nearest [max] of [kind]: along [line] (the route) from [drivenM] when a route is guided, else around [here] within
     * [AROUND_M]. [chargers] and [rest] look up what lies near a point.
     */
    fun find(kind: Kind, here: Position, line: List<Position>?, drivenM: Double, chargers: (Position, Double) -> List<Charger>,
             rest: (Position, Double) -> List<NaviRest.Stop>, max: Int = 8): List<Found> {
        fun lookup(p: Position, r: Double): List<Found> = when (kind) {
            Kind.CHARGER -> chargers(p, r).map { Found(it.at, 0.0, charger = it) }
            Kind.REST -> rest(p, r).map { Found(it.at, 0.0, rest = it) }
        }
        if (line == null || line.size < 2) {
            return lookup(here, AROUND_M).map { Found(it.at, GeoMath.metres(here, it.at), it.charger, it.rest) }
                .sortedBy { it.metres }.distinctBy { it.at }.take(max)
        }
        // I-190: a long straight stretch has no points between its ends (a motorway: some km); looked up only there,
        // what lies at its middle was missed - points put in every STEP_M
        val route = dense(line)
        // along the route ahead: looked up every STEP_M, each found measured at the point of the route nearest to it -
        // not at the point it was found from, which put all within ROUTE_M of the car at "0 m" (bauplan step 12);
        // what lies behind the car is left out
        val cum = DoubleArray(route.size)
        for (i in 1 until route.size) cum[i] = cum[i - 1] + GeoMath.metres(route[i - 1], route[i])
        val out = LinkedHashMap<Position, Found>()
        var walked = STEP_M
        for (i in route.indices) {
            if (i > 0) walked += cum[i] - cum[i - 1]
            if (cum[i] < drivenM || walked < STEP_M) continue
            walked = 0.0
            for (f in lookup(route[i], ROUTE_M)) {
                if (f.at in out) continue
                var j = i
                while (j > 0 && cum[i] - cum[j - 1] <= ROUTE_M + STEP_M) j--
                var along = cum[i]; var bestD = Double.MAX_VALUE
                while (j + 1 < route.size && cum[j] - cum[i] <= ROUTE_M + STEP_M) {
                    val (t, d) = onSegment(route[j], route[j + 1], f.at)
                    if (d < bestD) { bestD = d; along = cum[j] + t * (cum[j + 1] - cum[j]) }
                    j++
                }
                if (along < drivenM - BEHIND_M) continue
                out[f.at] = Found(f.at, maxOf(0.0, along - drivenM), f.charger, f.rest)
            }
            if (out.size >= max * 2) break
        }
        return out.values.sortedBy { it.metres }.take(max)
    }

    /** [line] with points put in where two lie more than [STEP_M] apart, evenly between them. */
    private fun dense(line: List<Position>): List<Position> {
        val out = ArrayList<Position>(line.size)
        for (i in line.indices) {
            if (i > 0) {
                val a = line[i - 1]; val b = line[i]
                val n = Math.ceil(GeoMath.metres(a, b) / STEP_M).toInt()
                for (k in 1 until n) out += Position(longitude = a.longitude + (b.longitude - a.longitude) * k / n,
                    latitude = a.latitude + (b.latitude - a.latitude) * k / n)
            }
            out += line[i]
        }
        return out
    }

    /** Where [q] meets the segment [a]-[b] (0..1) and how far off it is, in metres (flat near the segment). */
    private fun onSegment(a: Position, b: Position, q: Position): Pair<Double, Double> {
        val k = Math.cos(Math.toRadians(a.latitude)) * 111_320.0
        val bx = (b.longitude - a.longitude) * k; val by = (b.latitude - a.latitude) * 111_320.0
        val qx = (q.longitude - a.longitude) * k; val qy = (q.latitude - a.latitude) * 111_320.0
        val len2 = bx * bx + by * by
        val t = if (len2 == 0.0) 0.0 else ((qx * bx + qy * by) / len2).coerceIn(0.0, 1.0)
        return t to Math.hypot(qx - t * bx, qy - t * by)
    }

    const val ROUTE_M = 1_000.0
    const val AROUND_M = 25_000.0
    private const val STEP_M = 500.0
    /** Just passed still counts as here: the point of the car on the route lags a little. */
    private const val BEHIND_M = 50.0
}
