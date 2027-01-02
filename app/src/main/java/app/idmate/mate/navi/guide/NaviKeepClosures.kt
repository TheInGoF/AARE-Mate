// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import android.content.Context
import app.idmate.mate.navi.map.freeMs
import app.idmate.mate.navi.route.NaviDetour
import app.idmate.mate.navi.route.NaviRouteDiff
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.traffic.NaviClosures
import app.idmate.mate.navi.traffic.NaviJams
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.navi.traffic.NaviTrafficSigns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.prototux.aare.R
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

// A closed road on the guided route: gone round at once when near, offered in time when far ahead (from NaviKeepTraffic).

/** What a card about a closed [road] is headed with. */
private fun closureTitle(app: Context, road: String) =
    if (road.isEmpty()) app.getString(R.string.detour_popup_title) else app.getString(R.string.detour_popup_title_road, road)

/** The closed stretch [c] as the route [all] runs over it. */
private fun stretchOf(all: List<Position>, c: NaviTraffic.Ahead) =
    NaviRouteDiff.sub(all, (c.alongM - 20).coerceAtLeast(0.0), maxOf(c.endM, c.alongM + 50) + 20)

/**
 * 17.11.2026 (drive): "Er hat eine Straßensperrung erkannt, 3 Kilometer vorher ... aber er leitet mich da trotzdem
 * durch ... Er sagt Straßensperrung, hau durch da." Closures were only kept away from when planning; one that shows up
 * on the way was only said. Now a closure on the route within [CLOSURE_AHEAD_M] is kept from as well: the routes from
 * here are planned without it and a free route is taken at once, even with no map visible.
 * Each closure taken once; one without a free route is looked at again after [CLOSURE_RETRY_MS].
 */
internal suspend fun NaviKeep.checkClosure(app: Context, session: NaviSession, speaker: NaviSpeaker, t: TripState.Navigating, r: uniffi.ferrostar.Route, driven: Double) {
    val c = closureAhead(driven) ?: return
    clearFaster()
    val key = "%.4f,%.4f".format(java.util.Locale.ROOT, c.incident.start.latitude, c.incident.start.longitude)
    val nowMs = android.os.SystemClock.uptimeMillis()
    val tried = closuresHandled[key]
    if (tried != null && (tried == Long.MAX_VALUE || nowMs - tried < CLOSURE_RETRY_MS)) return
    // the closed stretch as the route runs over it
    val all = r.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
    val closed = stretchOf(all, c)
    if (closed.size < 2) return
    val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
    val waypoints = t.remainingWaypoints.map { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) }
    if (waypoints.isEmpty()) return
    session.closures = NaviClosures.together(NaviClosures.excludePoints(listOf(closed)), session.closures)
    val alts = runCatching { session.routesFrom(here, waypoints, chargeStops.value.map { it.charger.at }) }.onFailure { android.util.Log.w("MateNavi", "around the closure: $it") }.getOrNull().orEmpty()
    currentCoroutineContext().ensureActive()
    val nowDriven = drivenNow(session, r) ?: return
    if (!NaviFaster.sameClosure(c, closureAhead(nowDriven)) || !net.prototux.aare.Settings(app).trafficShown) return
    // A cancelled or superseded request must not suppress a new lookup for two minutes.
    closuresHandled[key] = nowMs
    val free = alts.firstOrNull { a -> NaviClosures.onClosures(a.geometry.map { Position(longitude = it.lng, latitude = it.lat) }, listOf(closed)) == 0.0 }
    // into the kept log (24.11.2026: whether a way round a closure was offered could not be seen)
    net.prototux.aare.DiagLog.add("closure %.0f m ahead: %d routes from here, %s".format(java.util.Locale.ROOT, c.alongM - driven, alts.size,
        if (free != null) "one free of it - taking it" else "none free of it - looked at again in 2 min"), area = "NAVI")
    if (free == null) {
        // Navi I-097: said and shown all the same, once - before, a closure without a way round was kept silent
        if (tried == null) {
            closureNotice.value = NaviKeep.ClosureNotice(
                closureTitle(app, c.incident.road),
                listOfNotNull(NaviDetour.cause(listOf(c.incident.text)).ifEmpty { null }, app.getString(R.string.detour_none)).joinToString(" · "))
            speaker.warn(NaviTrafficSigns.spoken(app, c.incident, c.alongM - driven, 8) + ". " + app.getString(R.string.detour_none))
        }
        return
    }
    closuresHandled[key] = Long.MAX_VALUE
    val more = NaviWayTime.wholeS(free, learned = false) - NaviWayTime.leftS(t, learned = false)
    // Navi L-070: what is closed and what the way round costs, as a card over the map
    val moreMin = Math.round(more / 60).toInt()
    closureNotice.value = NaviKeep.ClosureNotice(
        closureTitle(app, c.incident.road),
        listOfNotNull(NaviDetour.cause(listOf(c.incident.text)).ifEmpty { null }, app.getString(R.string.detour_around),
            if (moreMin >= NaviDetour.MORE_MIN) app.getString(R.string.detour_more, moreMin) else null).joinToString(" · "))
    takeTrafficRoute(session, free, "the way round a closed road")
    speaker.warn(app.getString(R.string.traffic_closure_route_say))
}

/**
 * Navi L-088: a closed road further ahead ([NaviFarClosure]) - the way round is looked for as soon as the closure is
 * known. True when there was something to do about one: no look for a faster road in the same turn.
 */
internal suspend fun NaviKeep.checkFar(app: Context, session: NaviSession, speaker: NaviSpeaker, t: TripState.Navigating, r: uniffi.ferrostar.Route, driven: Double): Boolean {
    if (throughClosure) return false
    val nowMs = android.os.SystemClock.uptimeMillis(); val clock = System.currentTimeMillis()
    val reports = trafficAhead.value
    val c = NaviFarClosure.next(reports, driven, r.distance, farClosures, nowMs, clock) ?: return false
    val start = c.incident.start
    val before = NaviFarClosure.of(farClosures, start)
    val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
    val waypoints = t.remainingWaypoints.map { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) }
    if (waypoints.isEmpty()) return false
    val all = r.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
    val ours = NaviFaster.Seen(reports, NaviJams.jams(reports, flowAhead.value, driven) { m -> freeMs(r, m) })
    class Way(val route: uniffi.ferrostar.Route, val diff: NaviRouteDiff.Diff, val away: List<Position>, val moreS: Double)
    val ways = ArrayList<Way>(); val told = ArrayList<String>()
    var failed = false
    // free of every closure ahead; where there is no such way (one of them cannot be gone round), of this one
    val avoid = NaviFarClosure.toAvoid(reports, driven, r.distance, farClosures, clock)
    for (set in if (avoid.size > 1) listOf(avoid, listOf(c)) else listOf(listOf(c))) {
        val closed = set.map { stretchOf(all, it) }.filter { it.size >= 2 }
        val away = NaviClosures.excludePoints(closed)
        val alts = runCatching { session.routesFrom(here, waypoints, chargeStops.value.map { it.charger.at }, away) }
            .onFailure { failed = true; android.util.Log.w("MateNavi", "round the far closure: $it") }.getOrNull().orEmpty()
        currentCoroutineContext().ensureActive()
        if (drivenNow(session, r) == null) return true
        var free = 0
        for (a in alts) {
            val line = a.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
            val d = withContext(Dispatchers.Default) {
                if (NaviClosures.onClosures(line, closed) > 0.0) null else NaviRouteDiff.of(NaviRouteDiff.tail(all, driven), line)
            } ?: continue
            free++
            // its own traffic to where the roads meet again; not to be had: taken without, as with a closure close by
            val seen = runCatching { otherRoad(app, a, line, d) }.getOrNull()
            currentCoroutineContext().ensureActive()
            if (seen != null && NaviFaster.closedItself(seen.reports, d)) { told += "one closed itself"; continue }
            val (oursS, otherS) = NaviFaster.delays(ours, driven, d, seen)
            ways += Way(a, d, away, NaviWayTime.wholeS(a, learned = false) + otherS - NaviWayTime.leftS(t, learned = false) - oursS)
        }
        told += "${alts.size} route(s), $free free of ${closed.size} closure(s)"
        if (ways.isNotEmpty()) break
    }
    val nowDriven = drivenNow(session, r) ?: return true
    // one close by has come up meanwhile, the closure is gone, or the traffic is off: nothing of it
    if (closureAhead(nowDriven) != null || !net.prototux.aare.Settings(app).trafficShown || NaviFarClosure.toAvoid(trafficAhead.value, nowDriven, r.distance, farClosures, clock)
            .none { NaviFarClosure.of(listOf(NaviFarClosure.Known(start, NaviFarClosure.Stage.TOLD, 0)), it.incident.start) != null }) return true
    val way = ways.filter { !NaviFaster.passed(driven + it.diff.forkM, driven, nowDriven) }.minByOrNull { it.moreS }
    fun log(what: String) = net.prototux.aare.DiagLog.add("closed road %.0f km ahead (%s): %s; %s".format(java.util.Locale.ROOT, (c.alongM - driven) / 1000,
        c.incident.road.ifEmpty { "no number" }, told.joinToString(", "), what), area = "NAVI")
    val shownAt = android.os.SystemClock.uptimeMillis()
    if (way == null) {
        // no answer (no net, the route server busy): sooner again than where there is no way
        val again = if (failed) CLOSURE_RETRY_MS else NaviFarClosure.RETRY_MS
        NaviFarClosure.put(farClosures, NaviFarClosure.Known(start, NaviFarClosure.Stage.NO_WAY, shownAt - NaviFarClosure.RETRY_MS + again))
        log("no way round - looked at again in ${again / 60_000} min")
        return true
    }
    val forkM = way.diff.forkM; val moreMin = Math.round(way.moreS / 60).toInt()
    val now = NaviFarClosure.offerNow(forkM)
    NaviFarClosure.put(farClosures, NaviFarClosure.Known(start, if (now) NaviFarClosure.Stage.OFFERED else NaviFarClosure.Stage.TOLD, shownAt, c.alongM - driven - forkM))
    log("the way round parts %.0f km on and takes %d min longer - %s".format(java.util.Locale.ROOT, forkM / 1000, moreMin,
        if (now) "offered" else if (before?.stage == NaviFarClosure.Stage.TOLD) "told before, asked later" else "told, asked before the roads part"))
    // told once: looked at again with the roads still parting far ahead, it is not said a second time
    if (!now && before?.stage == NaviFarClosure.Stage.TOLD) return true
    fasterTakeAt.value = if (now) NaviFaster.deadline(shownAt) else 0L
    fasterShownUntil = shownAt + NaviFarClosure.SHOWN_MS
    faster.value = NaviFaster.Offer(r, way.route, 0, way.diff, madeAtM = driven, forkAtM = driven + forkM, moreM = way.route.distance - t.progress.distanceRemaining,
        round = NaviFarClosure.Round(start, c.alongM, c.incident.road, NaviDetour.cause(listOf(c.incident.text)), moreMin, way.away, byItself = now))
    val km = app.getString(R.string.traffic_in_km, Math.round((c.alongM - nowDriven) / 1000).toInt())
    speaker.warn(listOf(if (c.incident.road.isEmpty()) app.getString(R.string.traffic_far_say, km) else app.getString(R.string.traffic_far_say_road, c.incident.road, km),
        if (moreMin >= NaviDetour.MORE_MIN) app.getString(R.string.traffic_far_more_say, moreMin) else app.getString(R.string.traffic_far_same_say),
        if (now) app.getString(R.string.traffic_far_take_say, (FASTER_TAKE_MS / 1000).toInt()) else app.getString(R.string.traffic_far_later_say)).joinToString(" "))
    return true
}
