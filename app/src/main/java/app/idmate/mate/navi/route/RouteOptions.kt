// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.navi.guide.NaviKeep
import org.json.JSONObject

/** The driver's route settings (O181), from the phone app's page Navi and the route options at the car. */
internal data class RouteOptions(val avoidFerries: Boolean = false, val avoidMotorways: Boolean = false, val avoidTolls: Boolean = false, val avoidBorders: Boolean = false) {
    companion object {
        /** As set in Mate - or as the trip says that brought its own ([trip], Navi L-082; the one guided unless given). */
        fun of(s: net.prototux.aare.Settings, trip: TripRules? = NaviKeep.tripRules.value) =
            trip?.avoid ?: RouteOptions(s.avoidFerries, s.avoidMotorways, s.avoidTolls, s.avoidBorders)
    }

    /** Kept as the driver's settings. */
    fun keep(s: net.prototux.aare.Settings) {
        s.avoidFerries = avoidFerries; s.avoidMotorways = avoidMotorways; s.avoidTolls = avoidTolls; s.avoidBorders = avoidBorders
    }

    /** For the log: what is avoided ("motorways, tolls"), "nothing" when nothing is. */
    fun describe(): String = listOfNotNull("motorways".takeIf { avoidMotorways }, "tolls".takeIf { avoidTolls },
        "ferries".takeIf { avoidFerries }, "borders".takeIf { avoidBorders }).joinToString().ifEmpty { "nothing" }

    /** Valhalla's costing values for these settings (key to value; null: the key is not sent). */
    fun costing(): Map<String, Number?> = linkedMapOf(
        "use_ferry" to 0.0.takeIf { avoidFerries },
        "use_highways" to 0.0.takeIf { avoidMotorways },
        "use_tolls" to 0.0.takeIf { avoidTolls },
        "country_crossing_penalty" to 3600.takeIf { avoidBorders })
}

/**
 * System L-147 V2 / Navi I-111 (06.12.2026, review of the operation: route options changed while guiding led nowhere): the
 * guided route is planned anew for route options the driver changed while guiding - only when one of them really changed
 * against [before], and only while a trip is guided (before the start the next plan takes them anyway).
 */
internal fun optionsReplanNeeded(before: RouteOptions, now: RouteOptions, guiding: Boolean): Boolean = guiding && before != now

/** Valhalla's weight of the distance against the time, 0 (time only) to 1. */
internal const val USE_DISTANCE = "use_distance"

/** The driver's route settings [o] put into Valhalla's costing options [auto] (the "auto" object of costing_options). */
internal fun putRouteOptions(auto: JSONObject, o: RouteOptions) {
    o.costing().forEach { (k, v) -> if (v != null) auto.put(k, v) }
}

/**
 * System L-147 V2 / Navi I-111: a route request for Valhalla ([json], as Ferrostar sends it) with the driver's route
 * settings as they are now ([o]) - the guidance's own provider was made with those of the session's start, so a new route
 * after leaving the guided one kept avoiding (or not avoiding) what the driver had changed since. Other costing values (the
 * economical route's top speed) stay. [byDistance]: how much the distance weighs on the road the driver chose (Navi
 * L-081). Returns whether the request changed.
 */
internal fun withRouteOptions(json: JSONObject, o: RouteOptions, byDistance: Double? = null): Boolean {
    val costing = json.optJSONObject("costing_options") ?: JSONObject()
    val auto = costing.optJSONObject("auto") ?: JSONObject()
    val want = o.costing() + (USE_DISTANCE to byDistance)
    val same = want.all { (k, v) -> if (v == null) !auto.has(k) else auto.has(k) && auto.optDouble(k) == v.toDouble() }
    if (same) return false
    want.keys.forEach { auto.remove(it) }
    want.forEach { (k, v) -> if (v != null) auto.put(k, v) }
    if (auto.length() > 0) costing.put("auto", auto) else costing.remove("auto")
    if (costing.length() > 0) json.put("costing_options", costing) else json.remove("costing_options")
    return true
}
