// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import android.content.Context
import app.idmate.mate.link.ReadApiCall
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.search.Places
import org.json.JSONObject
import org.maplibre.spatialk.geojson.Position

/**
 * A trip planned in IDmate's route tab and sent to the car (Navi L-057, IDMate L-017, 29.11.2026: "das Navi als
 * Routenplaner in IDMate … An Mate senden"): the destination, the charging stops, the speeds per stretch and the line,
 * from the read API (`/api/v1/route-plan`). Mate Navi offers it at the start like a trip to go on with, and plans the
 * route from where the car is over those stops (as [NaviResume] does). Since Navi L-082 with what it was planned with
 * ([TripRules]) and when it is to start. Calls block - off the main thread.
 */
internal object IdmatePlan {
    /** [departMs] when the trip is to start, null: at once. */
    class Plan(val id: Long, val saved: NaviResume.Saved, val stops: Int, val departMs: Long? = null) {
        /** Navi L-082 (e): when it is to start, as [locale] writes it, with the day unless it is today's; null once it is time. */
        fun departText(nowMs: Long, locale: java.util.Locale, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String? {
            val at = departMs?.takeIf { it > nowMs } ?: return null
            val day = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
            val time = app.idmate.mate.language.Clock.format(at, java.util.TimeZone.getTimeZone(zone))
            return if (day == java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()) time
            else day.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.SHORT).withLocale(locale)) + ", " + time
        }
    }

    /** The plan waiting for the car, null when none waits (or no IDmate access, or a server without it). */
    fun fetch(context: Context): Plan? = runCatching { parse(request(context, "/route-plan", null) ?: return null) }
        .onFailure { android.util.Log.w("MateNavi", "IDmate route plan: ${it.message}") }.getOrNull()

    /** The plan was taken over (or turned down): IDmate offers it no more. */
    fun taken(context: Context, id: Long) {
        runCatching { request(context, "/route-plan/$id/taken", "{}") }
            .onFailure { android.util.Log.w("MateNavi", "IDmate route plan taken: ${it.message}") }
    }

    /** The read API's telegram as a trip to go on with; null without a plan in it. */
    fun parse(json: String): Plan? {
        val d = JSONObject(json).optJSONObject("data") ?: return null
        if (!d.has("id")) return null
        val to = d.getJSONObject("to")
        val place = Places.Place("idmate-plan", "", to.optString("name").ifBlank { "Ziel" }, "",
            to.getDouble("lat"), to.getDouble("lon"))
        val stops = d.optJSONArray("stops")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { s ->
            ChargePlanner.Stop(Charger(Position(longitude = s.getDouble("lon"), latitude = s.getDouble("lat")), s.optInt("kw", 150),
                s.optInt("points", 1), s.optString("operator").ifBlank { s.optString("name") }),
                s.optDouble("at_m", 0.0), s.optDouble("arrive_pct", 0.0), s.optDouble("leave_pct", 0.0), s.optDouble("charge_min", 0.0))
        } } }.orEmpty()
        val line = d.optJSONArray("line")?.let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let {
            Position(longitude = it.getDouble(1), latitude = it.getDouble(0)) } } }.orEmpty()
        // the speed recommended per stretch, by the charger each ends at, as the trip keeps them (ChargeSpeed.Legs)
        val kmh = d.optJSONArray("speed")?.let { a -> (0 until a.length()).map { a.getInt(it) } }
        val legs = if (kmh != null && kmh.size == stops.size + 1) ChargeSpeed.Legs(stops.mapIndexed { i, s -> s.charger.at to kmh[i] }, kmh.last()) else null
        // Navi L-082 (a): the road chosen there, so a new route keeps to what it was chosen for; one not known: the fastest
        val kind = when (d.optString("kind")) {
            "best" -> NaviSession.Kind.BEST; "short" -> NaviSession.Kind.SHORT; "alt" -> NaviSession.Kind.ALT
            "eco" -> NaviSession.Kind.ECO; else -> NaviSession.Kind.FAST }.name
        // Navi I-081: the driver's own stops of the plan go with it as stops of their own (not chargers), with their names
        val own = d.optJSONArray("via")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let {
            Position(longitude = it.getDouble("lon"), latitude = it.getDouble("lat")) to it.optString("name").ifBlank { "Zwischenziel" } } } }.orEmpty()
        // Navi L-082 (b-d): what it was planned with, for this trip only; (e) when it is to start
        val rules = TripRules.fromIdmate(d, place)
        val depart = runCatching { java.time.Instant.parse(d.optString("depart")).toEpochMilli() }.getOrNull()
        return Plan(d.getLong("id"), NaviResume.Saved(place, own, System.currentTimeMillis(), kind, stops, line, legs,
            arriveLeast = rules?.atDestination, rules = rules), stops.size, depart)
    }

    private fun request(context: Context, path: String, post: String?): String? =
        ReadApiCall.call(context, path, post)
}
