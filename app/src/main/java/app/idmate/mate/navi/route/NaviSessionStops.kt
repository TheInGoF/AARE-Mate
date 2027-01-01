// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.route.NaviSession.Kind
import app.idmate.mate.navi.route.NaviSession.Via
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import uniffi.ferrostar.WellKnownRouteProvider

// One route over the trip's stops (from NaviSession): asked along the road chosen, kept off the closures, the way on
// from a charging stop and Valhalla's answer kept for it.

/**
 * One route of [kind] over [via] (the charging stops), with the driver's route settings, kept off the trip's closures -
 * but not near the start, a stop or the destination (Navi I-035, the log of 19.11.2026: every route over the chargers
 * "refused: Route request failed with status code 400", so the plan's stops were only shown beside a route without
 * them; a charger at a service area whose access TomTom reports closed lies on an excluded road, and Valhalla finds no
 * road for it - as for the car's own place, 17.11.2026). Refused all the same: Valhalla's own words into the log, and
 * asked once more without the closures.
 */
internal suspend fun NaviSession.planOne(kind: Kind, from: Position, to: Position, via: List<Position>, o: RouteOptions,
                                         chargers: List<Position> = emptyList(), like: List<Position>? = direction,
                                         /** Navi L-082 (a): an alternative goes on as it was on its short stretches too */
                                         close: Boolean = false): Route = withContext(Dispatchers.IO) {
    val here = UserLocation(GeographicCoordinate(from.latitude, from.longitude), 5.0, null, Instant.now(), null)
    val stops = (via + listOf(to)).map { p ->
        val at = GeographicCoordinate(p.latitude, p.longitude)
        // a charger of the plan (Navi I-066): only a road right by it - one reached only from far off (a site behind a
        // fence, the village road behind a service area) is refused, and the plan takes another charger, not a way round
        if (chargers.any { GeoMath.metres(it, p) < 1.0 } || ownChargerAt(p)) chargerWaypoint(at)
        else Waypoint(at, WaypointKind.BREAK, null)
    }
    val points = stops
    val places = listOf(from) + via + listOf(to)
    val (keptPoints, keptAreas) = awayFrom(places, closures, closureAreas, NEAR_STOP_M)
    if (keptPoints.size < closures.size || keptAreas.size < closureAreas.size)
        net.prototux.aare.DiagLog.add("route over the stops: ${closures.size - keptPoints.size} closure point(s) and ${closureAreas.size - keptAreas.size} area(s) near a stop left out")
    // Navi L-068: along the road chosen - its points to drive through between the stops
    for ((anchors, line) in roads(like, from, via + listOf(to), close && kind == Kind.ALT)) {
        val kept = runCatching { planner(options(kind, 0, o, keptPoints, keptAreas)).getRoutes(here, through(stops, anchors)).first() }
            .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e
                net.prototux.aare.DiagLog.add("route over the stops: refused along the road chosen (${anchors.size} point(s) to drive through) - asked without them", area = "NAVI") }
            .getOrNull()?.let { plain(it, anchors) }?.takeIf { it.waypoints.size == stops.size + 1 && (line == null || NaviDirection.fits(line, it.distance)) }
        if (kept != null) { keepVias(kept, viasFrom(via, chargers)); return@withContext kept }
    }
    val json = options(kind, 0, o, keptPoints, keptAreas)
    val r = try { planner(json).getRoutes(here, points).first() }
    catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        explain(json, places, "route over the stops")
        if (keptPoints.isEmpty() && keptAreas.isEmpty()) throw e
        net.prototux.aare.DiagLog.add("route over the stops: refused with ${keptPoints.size} closure point(s) and ${keptAreas.size} area(s) - asked again without them")
        planner(options(kind, 0, o, emptyList(), emptyList())).getRoutes(here, points).first()
    }
    keepVias(r, viasFrom(via, chargers))
    r
}

/**
 * Navi I-082 (29.11.2026: "wenn ich nach der Ladung losfahre, wäre es cool, wenn erstmal alles da ist wie vor der
 * Ladung auch … statt sich erst darauf zu berufen, was der Server so antwortet"): the way on from a charging stop -
 * one route of [kind] from [from] over [via] to [to], as [planOne] asks for it - with Valhalla's answer as it came,
 * so the trip can go on from it without asking again ([routeOf]).
 */
internal suspend fun NaviSession.wayOn(kind: Kind, from: Position, to: Position, via: List<Position>, chargers: List<Position>): Pair<Route, ByteArray> = withContext(Dispatchers.IO) {
    val here = UserLocation(GeographicCoordinate(from.latitude, from.longitude), 5.0, null, Instant.now(), null)
    val points = (via + listOf(to)).map { p ->
        val at = GeographicCoordinate(p.latitude, p.longitude)
        if (chargers.any { GeoMath.metres(it, p) < 1.0 } || ownChargerAt(p)) chargerWaypoint(at) else Waypoint(at, WaypointKind.BREAK, null)
    }
    val (keptPoints, keptAreas) = awayFrom(listOf(from) + via + listOf(to), closures, closureAreas, NEAR_STOP_M)
    // Navi L-068: the way on along the road chosen - its points to drive through between the stops
    val roads = roads(direction, from, via + listOf(to), kind == Kind.ALT)
    fun ask(json: String, over: List<Waypoint>? = null): Pair<Route, ByteArray> {
        val a = uniffi.ferrostar.RouteAdapter.fromWellKnownRouteProvider(WellKnownRouteProvider.Valhalla("$valhalla/route", "auto", json))
        val q = a.generateRequest(here, over ?: points) as? uniffi.ferrostar.RouteRequest.HttpPost ?: error("no request")
        val b = okhttp3.Request.Builder().url(q.url).post(q.body.toRequestBody((q.headers["Content-Type"] ?: "application/json").toMediaTypeOrNull()))
        q.headers.forEach { (k, v) -> b.header(k, v) }
        val bytes = routeHttp.newCall(b.build()).execute().use { r -> if (!r.isSuccessful) error("status ${r.code}"); r.body.bytes() }
        return a.parseResponse(bytes).first() to bytes
    }
    for ((anchors, line) in roads) runCatching { ask(options(kind, 0, routeOptions, keptPoints, keptAreas), through(points, anchors)) }
        .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }.getOrNull()
        ?.let { (r, bytes) -> plain(r, anchors).takeIf { it.waypoints.size == points.size + 1 && (line == null || NaviDirection.fits(line, it.distance)) }?.let { it to bytes } }
        ?.let { kept -> keepVias(kept.first, viasFrom(via, chargers)); return@withContext kept }
    val out = runCatching { ask(options(kind, 0, routeOptions, keptPoints, keptAreas)) }
        .recoverCatching { e -> if (e is kotlinx.coroutines.CancellationException || (keptPoints.isEmpty() && keptAreas.isEmpty())) throw e
            ask(options(kind, 0, routeOptions, emptyList(), emptyList())) }.getOrThrow()
    keepVias(out.first, viasFrom(via, chargers))
    out
}

/** Navi I-082: a route from Valhalla's answer kept by [wayOn] - no request; its waypoints' meaning from [vias]. */
internal fun NaviSession.routeOf(bytes: ByteArray, vias: List<Via>): Route? = runCatching {
    val a = uniffi.ferrostar.RouteAdapter.fromWellKnownRouteProvider(WellKnownRouteProvider.Valhalla("$valhalla/route", "auto", "{}"))
    // Navi L-068: an answer along the chosen road holds its points driven through - not stops of the trip
    a.parseResponse(bytes).first().let { r -> plain(r, emptyList()) }.also { r -> if (vias.size == r.waypoints.size - 2) keepVias(r, vias) }
}.getOrNull()

/** Valhalla's own words for a refused request (Ferrostar keeps only the status), into the diagnosis log - no places. */
private fun NaviSession.explain(json: String, places: List<Position>, what: String) {
    runCatching {
        val q = org.json.JSONObject(json).put("costing", "auto").put("locations", org.json.JSONArray(
            places.map { org.json.JSONObject().put("lat", it.latitude).put("lon", it.longitude) }))
        http.newCall(okhttp3.Request.Builder().url("$valhalla/route?json=" + java.net.URLEncoder.encode(q.toString(), "UTF-8")).build())
            .execute().use { r ->
                val body = r.body.string()
                // only the error's code and words (Valhalla's error answers carry no places)
                val words = runCatching { org.json.JSONObject(body).let { "error ${it.optInt("error_code")}: ${it.optString("error")}" } }.getOrDefault(body.take(160))
                net.prototux.aare.DiagLog.add("$what: Valhalla answered ${r.code} - $words")
            }
    }.onFailure { net.prototux.aare.DiagLog.add("$what: refused, and asking Valhalla why failed: ${it.message ?: it}") }
}
/** Closures this close to the start, a stop or the destination are not sent with a route over stops. */
private val NEAR_STOP_M = 1500.0

/**
 * Navi L-068: the points of the chosen road [like] to drive through on the way from [from] over [stops] (the last the
 * destination), none where it needs none. Navi L-082 (a): with [close] first those that keep the short stretches on it
 * too, with the line the answer is measured against ([NaviDirection.fits]) - a point led astray: the usual ones.
 */
private fun roads(like: List<Position>?, from: Position, stops: List<Position>, close: Boolean): List<Pair<List<Pair<Int, Position>>, List<Position>?>> {
    val ahead = like?.let { NaviDirection.ahead(it, from) } ?: return emptyList()
    val usual = NaviDirection.anchors(ahead, listOf(from) + stops) to null
    val near = if (close) NaviDirection.anchors(ahead, listOf(from) + stops, close = true) to ahead else usual
    return listOf(near, usual).distinctBy { it.first }.filter { it.first.isNotEmpty() }
}

/** [stops] with the points to drive through put in before the stop each belongs to (index 1 = the first stop). */
private fun through(stops: List<Waypoint>, anchors: List<Pair<Int, Position>>): List<Waypoint> = stops.flatMapIndexed { i, w ->
    anchors.filter { it.first == i + 1 }.map { Waypoint(GeographicCoordinate(it.second.latitude, it.second.longitude), WaypointKind.VIA, null) } + w
}

/** [r] without the points driven through among its waypoints: the trip's stops are what the rest of Mate counts. */
private fun plain(r: Route, anchors: List<Pair<Int, Position>>): Route {
    val last = r.waypoints.lastIndex
    val kept = r.waypoints.filterIndexed { i, w -> i == 0 || i == last || (w.kind != WaypointKind.VIA &&
        anchors.none { a -> GeoMath.metres(a.second, Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat)) < 30.0 }) }
    return if (kept.size == r.waypoints.size) r else r.copy(waypoints = kept)
}
