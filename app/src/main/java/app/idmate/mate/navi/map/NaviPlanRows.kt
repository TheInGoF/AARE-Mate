// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import app.idmate.mate.core.GeoMath
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Route
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.search.Places
import app.idmate.mate.navi.search.Preview
import app.idmate.mate.navi.vehicle.EnergyModel
import org.maplibre.spatialk.geojson.Position

/** The route's own speed at [m] metres along it (its step's distance by its time), m/s - the free speed for the jams. */
internal fun freeMs(r: uniffi.ferrostar.Route, m: Double): Double {
    var at = 0.0
    for (st in r.steps) { at += st.distance; if (at >= m) return if (st.duration > 0) st.distance / st.duration else 13.9 }
    return 13.9
}
/** The point [m] metres along [line]. */
internal fun pointAt(line: List<Position>, m: Double): Position {
    var at = 0.0
    for (i in 1 until line.size) {
        val d = GeoMath.metres(line[i - 1], line[i])
        if (at + d >= m && d > 0) { val f = (m - at) / d
            return Position(longitude = line[i - 1].longitude + (line[i].longitude - line[i - 1].longitude) * f,
                latitude = line[i - 1].latitude + (line[i].latitude - line[i - 1].latitude) * f) }
        at += d
    }
    return line.last()
}
/**
 * Navi I-089 (29.11.2026: "wenn ich die Ladestation Tesla einfüge, hatte ich zweimal Tesla drin … dieser ganze Workflow muss
 * überdacht werden"): the waypoints over the driver's own stops and the planned chargers - a charger at one of the own
 * stops (the stop is that charging stop) once, as the own stop; before, both went in and the place stood twice.
 */
internal fun waypointsOver(own: List<Position>, chargers: List<Position>): List<Position> =
    own + chargers.filter { c -> own.none { GeoMath.metres(it, c) < NaviTripPlan.OWN_AT_CHARGER_M } }
/** Where the destination choice stands. */
internal sealed interface NaviStep {
    data object None : NaviStep
    data object Lists : NaviStep
    data object Menu : NaviStep
    /** O217: a place held on the map - navigate there, or (while guiding) stop there on the way. */
    data class Pick(val at: Position, val charger: Charger? = null, val fromPreview: Places.Place? = null) : NaviStep
    /** O209: the stops ahead and the destination, from the menu while guiding. */
    data object Plan : NaviStep
    data object Recent : NaviStep
    data object Search : NaviStep
    /** The route settings (O188); [back] is where the panel came from - a preview is planned again on return. */
    data class Options(val back: NaviStep) : NaviStep
    data class List(val category: Places.Category) : NaviStep
    data class Preview(val place: Places.Place) : NaviStep
}
internal fun raw(route: uniffi.ferrostar.Route) = route.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
/**
 * The route [r] as a list for the preview (L-035): its waypoints before the destination placed along it (the driver's
 * own stops [own] and the charging stops [stops]), each with the clock time from now and the way, the destination last.
 */
internal fun planRows(r: uniffi.ferrostar.Route, own: List<Pair<Position, String>>, stops: List<ChargePlanner.Stop>, destination: String,
                      destinationPercent: Double?, vias: List<NaviSession.Via>? = null,
                      /** Navi I-084: the car - the level at the driver's own stops from the plan's model */
                      car: EnergyModel.Car? = null): List<NaviTripPlan.Row> {
    val marks = NaviStops.marks(raw(r), r.steps.map { it.distance to it.duration },
        r.waypoints.drop(1).dropLast(1).map { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) })
    val at = r.waypoints.lastOrNull()?.let { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) }
    val levels = if (car == null || own.isEmpty()) null else runCatching {
        val track = ChargePlanner.track(r, car, heights = NaviKeep.heights, weather = NaviKeep.weather)
        NaviTripPlan.levelAlong(car.socPercent, 0.0, { m -> NaviTripPlan.usedPercent(track, car.capacityWh, m) }, stops.map { it.atM to it.leavePercent })
    }.getOrNull()
    return NaviTripPlan.rows(marks, stops, own, 0.0, 0.0, r.distance, r.steps.sumOf { it.duration }, System.currentTimeMillis(), destination, destinationPercent, at,
        ferries = NaviTripPlan.ferries(r), vias = vias, levelAt = levels)
}
/** What a place chosen in the lists is for: a new trip, another destination, or a stop on the way. */
internal enum class Purpose { NEW, CHANGE, STOP }
/** A route of the preview to choose (O180). */
internal class RouteOption(val kind: NaviSession.Kind, val route: uniffi.ferrostar.Route, val preview: Preview)
