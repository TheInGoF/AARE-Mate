// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

/**
 * Why a route does not run the way first found (Navi L-069, 04.12.2026: "Vollsperrung bei Coswig … umgeleitet, was ich
 * überhaupt nicht verstanden habe … es fehlt ein bisschen Kommunikation"): the closed road it goes round, what is said of
 * the closure and how much longer the way round takes. Pure, the words shown and said are made from it.
 */
internal object NaviDetour {
    /** What the traffic service says of one closed stretch: its road numbers and its words. */
    class Words(val roads: List<String>, val texts: List<String>)

    /** [road] closed ("" when no number is known), [cause] in the service's words ("" when it only says closed), [moreMin] longer. */
    data class Found(val road: String, val cause: String, val moreMin: Int)

    /** The road to name: the motorway among [numbers] before any other, written without the gap ("A 9" → "A9"). */
    fun road(numbers: List<String>): String {
        val all = numbers.map { it.trim() }.filter { it.isNotEmpty() }
        return (all.firstOrNull { MOTORWAY.matches(it) } ?: all.firstOrNull()).orEmpty().replace(GAP, "$1$2")
    }

    /** The first of [texts] that says more than "closed" (an accident, a broken down lorry …). */
    fun cause(texts: List<String>): String = texts.map { it.trim() }.firstOrNull { it.isNotEmpty() && !PLAIN.matches(it) }.orEmpty()

    /**
     * The closures the first routes ran over ([words], may be empty: closed lines without words) and the time of the
     * fastest route before ([beforeS]) and after going round them ([afterS]).
     */
    fun of(words: List<Words>, beforeS: Double, afterS: Double): Found {
        // the road most of the closed stretches lie on
        val road = words.map { road(it.roads) }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty()
        val named = words.filter { road.isEmpty() || road(it.roads) == road }
        return Found(road, cause(named.flatMap { it.texts }), Math.round((afterS - beforeS) / 60).toInt().coerceAtLeast(0))
    }

    /**
     * Whether a closed road still lies ahead: one of its [points] is nearer to the destination [dest] than the car [car]
     * is, and not behind the car's back by more than the way to the destination (a rough look, no route needed).
     */
    fun stillAhead(car: org.maplibre.spatialk.geojson.Position, dest: org.maplibre.spatialk.geojson.Position,
                   points: List<org.maplibre.spatialk.geojson.Position>): Boolean {
        val left = app.idmate.mate.core.GeoMath.metres(car, dest)
        return points.any { p -> app.idmate.mate.core.GeoMath.metres(p, dest) < left && app.idmate.mate.core.GeoMath.metres(p, car) < left }
    }

    /** From this many minutes on the longer time is named. */
    const val MORE_MIN = 3

    private val MOTORWAY = Regex("^A ?\\d{1,3}$")
    private val GAP = Regex("^([A-Z]{1,2}) (\\d+)")
    private val PLAIN = Regex("(?i)(straße |road |fahrbahn )?(voll)?(ge)?sperr(t|ung)\\.?|(road )?closed\\.?|closure\\.?")
}
