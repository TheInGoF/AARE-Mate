// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Route
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.route.PreviewDrive
import app.idmate.mate.navi.vehicle.EnergyModel
import org.maplibre.spatialk.geojson.Position
// The guided route as a line: its points, the point and the free speed at a distance, the waypoints over own stops and chargers, the route as rows of the preview.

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
internal fun raw(route: uniffi.ferrostar.Route) = route.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
/**
 * The route [r] as a list for the preview (L-035): its waypoints before the destination placed along it (the driver's
 * own stops [own] and the charging stops [stops]), each with the clock time from now and the way, the destination last.
 */
internal fun planRows(r: uniffi.ferrostar.Route, own: List<Pair<Position, String>>, stops: List<ChargePlanner.Stop>, destination: String,
                      destinationPercent: Double?, vias: List<NaviSession.Via>? = null,
                      /** Navi I-084: the car - the level at the driver's own stops from the plan's model */
                      car: EnergyModel.Car? = null, drive: PreviewDrive? = null): List<NaviTripPlan.Row> {
    val marks = NaviStops.marks(raw(r), NaviWayTime.steps(r),
        r.waypoints.drop(1).dropLast(1).map { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) })
        .map { if (drive == null) it else NaviStops.Mark(it.at, it.metres, drive.secondsAt(it.metres, it.seconds)) }
    val ferries = NaviTripPlan.ferries(r).map {
        if (drive == null) it else NaviTripPlan.Ferry(it.name, it.metres, drive.secondsAt(it.metres, it.seconds), it.rideSeconds, it.seaM)
    }
    val at = r.waypoints.lastOrNull()?.let { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) }
    val levels = if (car == null || own.isEmpty()) null else runCatching {
        val track = drive?.track ?: ChargePlanner.track(r, car, heights = NaviKeep.heights, weather = NaviKeep.weather)
        NaviTripPlan.levelAlong(car.socPercent, 0.0, { m -> NaviTripPlan.usedPercent(track, car.capacityWh, m) }, stops.map { it.atM to it.leavePercent })
    }.getOrNull()
    val roadS = NaviWayTime.wholeS(r)
    return NaviTripPlan.rows(marks, stops, own, 0.0, 0.0, r.distance, drive?.seconds(roadS) ?: roadS, System.currentTimeMillis(), destination, destinationPercent, at,
        ferries = ferries, vias = vias, levelAt = levels)
}
