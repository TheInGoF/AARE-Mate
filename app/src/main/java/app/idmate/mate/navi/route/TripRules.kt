// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.navi.charge.ChargeNetworks
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.search.Places
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.spatialk.geojson.Position

/**
 * Navi L-082 (01.01.2027: the route from IDmate taken over whole): what a trip planned in IDmate was planned with - the
 * levels, the favourite networks, what the route avoids, how it is driven. It holds for the trip to [to] only, on the way
 * and after a restart of Mate too; Mate's own settings stay as they are. Null: not said (an IDmate before 1.2.389) - as
 * set in Mate. What the driver changes on that trip is changed here.
 */
internal data class TripRules(
    val to: Places.Place,
    val atCharger: Double? = null, val atDestination: Double? = null, val chargeUpTo: Double? = null,
    val minKw: Int? = null, val minMinutes: Double? = null,
    /** the favourite networks (ids of [ChargeNetworks]; empty: any), and whether others only where those do not reach */
    val preferred: Set<String>? = null, val only: Boolean = false,
    val avoid: RouteOptions? = null,
    val style: TravelSpeed.Style? = null, val kmh: Int? = null) {

    /** Whether [place] is the destination these hold for. */
    fun isFor(place: Places.Place?) = place != null && place.lat == to.lat && place.lon == to.lon
    fun isFor(at: Position) = at.latitude == to.lat && at.longitude == to.lon

    /** [r] (Mate's settings) with what the trip says instead. */
    fun over(r: ChargePlanner.Rules) = r.copy(
        atCharger = atCharger ?: r.atCharger, atDestination = atDestination ?: r.atDestination, chargeUpTo = chargeUpTo ?: r.chargeUpTo,
        minKw = minKw ?: r.minKw, minMinutes = minMinutes ?: r.minMinutes,
        preferred = preferred ?: r.preferred, only = if (preferred != null) only else r.only)

    /** The driver chose a travel speed or style himself: that one holds from now on. */
    fun withoutPace() = copy(style = null, kmh = null)

    /** In the words of IDmate's read API ([read] takes both). */
    fun toJson(): JSONObject {
        val rules = JSONObject().put("at_charger", atCharger).put("at_destination", atDestination).put("charge_up_to", chargeUpTo)
            .put("min_kw", minKw).put("min_minutes", minMinutes)
        if (preferred != null) rules.put("preferred", JSONArray(preferred)).put("only", only)
        val j = JSONObject().put("style", style?.name?.lowercase()).put("kmh", kmh)
        if (rules.length() > 0) j.put("rules", rules)
        avoid?.let { a -> j.put("avoid", JSONArray(AVOID.filter { (_, on) -> on(a) }.map { it.first })) }
        return j
    }

    /** For the log: what the trip brings, the rest as set in Mate. */
    fun describe(): String = listOfNotNull(
        atCharger?.let { "%.0f %% at a charger".format(java.util.Locale.ROOT, it) },
        atDestination?.let { "%.0f %% at the destination".format(java.util.Locale.ROOT, it) },
        chargeUpTo?.let { "charged up to %.0f %%".format(java.util.Locale.ROOT, it) },
        minKw?.let { "from $it kW" }, minMinutes?.takeIf { it > 0 }?.let { "at least %.0f min a stop".format(java.util.Locale.ROOT, it) },
        preferred?.let { p -> if (p.isEmpty()) "any network" else p.sorted().joinToString("+") + if (only) " only" else " preferred" },
        avoid?.let { "avoiding ${it.describe()}" },
        kmh?.let { "$it km/h" } ?: style?.let { "style ${it.name.lowercase()}" }).joinToString()

    companion object {
        private val AVOID: List<Pair<String, (RouteOptions) -> Boolean>> = listOf("motorways" to { it.avoidMotorways }, "tolls" to { it.avoidTolls },
            "ferries" to { it.avoidFerries }, "borders" to { it.avoidBorders })

        /**
         * From a plan of IDmate's read API ([d]) as [read] does. Nothing named to avoid there: nothing to avoid, where the
         * style tells that this IDmate would say so (it leaves an empty list out; one before 1.2.389 never names any).
         */
        fun fromIdmate(d: JSONObject, to: Places.Place): TripRules? {
            val r = read(d, to)
            return if (r?.avoid == null && d.has("style")) (r ?: TripRules(to)).copy(avoid = RouteOptions()) else r
        }

        /**
         * From [d] in IDmate's words ([toJson] kept with the trip), for the trip to [to]; null when it says nothing. What is
         * missing or makes no sense stays as set in Mate.
         */
        fun read(d: JSONObject, to: Places.Place): TripRules? {
            val r = d.optJSONObject("rules") ?: JSONObject()
            fun number(key: String, least: Double, most: Double) = r.optDouble(key).takeIf { it in least..most }
            fun names(a: JSONArray) = (0 until a.length()).mapTo(LinkedHashSet()) { a.optString(it) }
            val style = TravelSpeed.Style.entries.firstOrNull { it.name.equals(d.optString("style"), ignoreCase = true) }
            val preferred = r.optJSONArray("preferred")?.let { a -> names(a).filterTo(LinkedHashSet()) { ChargeNetworks.name(it) != null } }
            val avoid = d.optJSONArray("avoid")?.let { names(it) }
            return TripRules(to, number("at_charger", 0.0, 100.0), number("at_destination", 0.0, 100.0), number("charge_up_to", 20.0, 100.0),
                number("min_kw", 1.0, 1000.0)?.toInt(), number("min_minutes", 0.0, 120.0),
                preferred, preferred != null && r.optBoolean("only"),
                avoid?.let { RouteOptions(avoidFerries = "ferries" in it, avoidMotorways = "motorways" in it, avoidTolls = "tolls" in it, avoidBorders = "borders" in it) },
                style, d.optInt("kmh").takeIf { it in 80..200 }).takeIf { it != TripRules(to) }
        }
    }
}
