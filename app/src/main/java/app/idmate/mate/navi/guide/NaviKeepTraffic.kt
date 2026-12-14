// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import app.idmate.mate.navi.map.freeMs
import app.idmate.mate.navi.map.NaviDebug
import app.idmate.mate.navi.route.NaviDetour
import app.idmate.mate.navi.route.NaviRouteDiff
import android.content.Context
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.traffic.NaviClosures
import app.idmate.mate.navi.traffic.NaviJams
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.navi.traffic.NaviTrafficSigns
import app.idmate.mate.navi.traffic.TomTomBudget
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

// Traffic on the guided route: a faster way round a jam, a closure ahead, the jams kept for the line (from NaviKeep, System L-126).

/**
 * F2 (O218: "er soll auch bei Staus prüfen was schneller ist"): with [MIN_DELAY_S] or more of delay ahead, the routes
 * from here to the same waypoints are planned and each gets its own incidents' delay (the next 50 km); one at least
 * [MIN_SAVING_S] faster is offered - said and shown, as Google does. Checked at most every [FASTER_MS], and only with a
 * jam ahead (the day's TomTom budget).
 *
 * Navi I-115 (14.12.2026: "schlägt er mir … ständig neue Routen vor. Also sagt hier zwölf Minuten schneller, dann hat er
 * gerade neu berechnet, dann sagt er auf einmal sieben Minuten schneller"): only another road counts (the map server's
 * first answer is the road the car is on); the guided road's jams count as far as the other road was looked at and on
 * the stretch it goes round ([NaviFaster.counted]) - a jam far ahead on the common road made every answer "faster"; a
 * road the driver left is not offered again every five minutes; the same road offered again soon is not said again.
 * Navi L-080: the offer is taken by itself after [FASTER_TAKE_MS], and gone once the car has passed its fork.
 */
internal suspend fun NaviKeep.checkFaster(app: Context, session: NaviSession, speaker: NaviSpeaker, t: TripState.Navigating, r: uniffi.ferrostar.Route, driven: Double) {
    val nowMs = android.os.SystemClock.uptimeMillis()
    faster.value?.takeIf { !aroundClosure.value }?.let { o ->
        if (NaviFaster.passed(o, driven)) {
            faster.value = null; fasterTakeAt.value = 0L
            net.prototux.aare.DiagLog.add("faster route: the car passed where the roads part - the offer is gone", area = "NAVI")
        } else if (fasterTakeAt.value in 1..nowMs) {
            takeFasterNow(session, o, "faster route (by itself after %d s without an answer)".format(FASTER_TAKE_MS / 1000))
            speaker.warn(app.getString(net.prototux.aare.R.string.traffic_faster_taken_say))
        }
    }
    if (faster.value != null || nowMs - fasterCheckedAt < FASTER_MS) return
    // Navi I-097 (04.12.2026, round a closed motorway: "Jetzt sagt er, ich soll mich schön in den Stau stellen, der bis zum
    // Horizont die Bundesstraße mit LKWs verstopft … unser Navi sagt, alles frei, fahr ruhig geradeaus"): another road was
    // asked for only on TomTom's reports - a jam of diverted traffic has none for a long while, the flow shows it at once.
    // Now the reports or the flow's slow stretches (what the arrival counts), whichever says more.
    val reported = incidentDelayS(driven)
    val delay = maxOf(reported, trafficDelayS(r, driven))
    if (delay < MIN_DELAY_S) return
    fasterCheckedAt = nowMs
    val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
    val waypoints = t.remainingWaypoints.map { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) }
    if (waypoints.isEmpty()) return
    android.util.Log.i("MateNavi", "faster route: asking from %.5f,%.5f to %s".format(java.util.Locale.ROOT, here.latitude, here.longitude,
        waypoints.joinToString(";") { "%.5f,%.5f".format(java.util.Locale.ROOT, it.latitude, it.longitude) }))
    val alts = runCatching { session.routesFrom(here, waypoints, chargeStops.value.map { it.charger.at }) }.onFailure { android.util.Log.w("MateNavi", "faster route: $it") }.getOrNull().orEmpty()
    // our road from the car on, and the jams known on it (reports and flow, each place once)
    val all = r.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
    val jams = NaviJams.jams(trafficAhead.value, flowAhead.value, driven) { m -> freeMs(r, m) }
    class Other(val route: uniffi.ferrostar.Route, val diff: NaviRouteDiff.Diff, val savedS: Double, val countedS: Double)
    val others = ArrayList<Other>(); val told = ArrayList<String>()
    for (a in alts) {
        val line = a.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
        val d = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { NaviRouteDiff.of(NaviRouteDiff.tail(all, driven), line) }
        if (d == null) { told += "the road the car is on"; continue }
        val near = ArrayList<Position>(); var m = 0.0
        for (k in line.indices) { if (k > 0) m += GeoMath.metres(line[k - 1], line[k]); near += line[k]; if (m > TRAFFIC_AHEAD_M) break }
        // each other road with its own reports and its own flow, counted as the guided road's (I-097: by the reports alone
        // a road full of diverted traffic looked free)
        val own = if (TomTomBudget.exhausted(app)) 0.0 else {
            val inc = runCatching { NaviTraffic.incidentsAlong(app, near) }.getOrNull().orEmpty()
            val flow = runCatching { NaviJams.flowAlong(app, near) }.getOrNull().orEmpty()
            maxOf(inc.sumOf { (it.incident.delayS ?: 0).toDouble() },
                NaviJams.delayAheadS(NaviJams.jams(inc, flow, 0.0) { m -> freeMs(a, m) }, 0.0))
        }
        val counted = NaviFaster.delayS(trafficAhead.value, jams, driven, NaviFaster.counted(driven, d, TRAFFIC_AHEAD_M)) + (NaviDebug.fakeDelayS ?: 0)
        val saved = t.progress.durationRemaining + counted - (a.steps.sumOf { it.duration } + own)
        others += Other(a, d, saved, counted)
        told += "another road %.1f km on (%.1f km for our %.1f km): our delay there %.0f min, its own %.0f min, saves %.0f min".format(java.util.Locale.ROOT,
            d.forkM / 1000, (d.otherJoinM - d.otherForkM) / 1000, (d.joinM - d.forkM) / 1000, counted / 60, own / 60, saved / 60)
    }
    val worth = others.filter { it.savedS >= MIN_SAVING_S }.sortedByDescending { it.savedS }
    val pick = worth.firstOrNull { !NaviFaster.leftBefore(fasterLeft, it.diff, Math.round(it.savedS / 60).toInt()) }
    net.prototux.aare.DiagLog.add("faster route: now %.0f min with %.0f min delay (%.0f reported); %d route(s) from here: %s%s".format(java.util.Locale.ROOT,
        (t.progress.durationRemaining + delay) / 60, delay / 60, reported / 60, alts.size, told.joinToString("; ").ifEmpty { "none" },
        when { pick != null -> " - offered"; worth.isNotEmpty() -> " - left by the driver before, not offered again"; else -> "" }), area = "NAVI")
    if (pick == null) return
    val minutes = Math.round(pick.savedS / 60).toInt()
    aroundClosure.value = false
    faster.value = NaviFaster.Offer(pick.route, minutes, pick.diff, madeAtM = driven, forkAtM = driven + pick.diff.forkM,
        delayMin = Math.round(pick.countedS / 60).toInt(), moreM = pick.route.distance - t.progress.distanceRemaining)
    fasterTakeAt.value = nowMs + FASTER_TAKE_MS
    // the same road offered again soon (a new route in between) is shown, not said again
    val again = fasterSaid?.let { (mid, at) -> NaviFaster.sameRoad(pick.diff, mid) && nowMs - at < NaviFaster.SAID_AGAIN_MS } == true
    if (!again) speaker.warn(app.getString(net.prototux.aare.R.string.traffic_faster_say, minutes, (FASTER_TAKE_MS / 1000).toInt()))
    fasterSaid = pick.diff.mid to nowMs
}

/**
 * Navi L-080: the offer [o] taken - by the driver, by itself when its time is up, or round a closed road. The session
 * goes on on its route; the screen draws it when it sees the session's new route (shown or not). The road left behind
 * is remembered: it is not offered back at once (taken by itself, the route must not go back and forth).
 */
internal fun NaviKeep.takeFasterNow(session: NaviSession, o: NaviFaster.Offer, why: String) {
    faster.value = null; aroundClosure.value = false; fasterTakeAt.value = 0L
    o.diff?.let { d -> fasterLeft += NaviFaster.Left(d.oursMid, o.minutes); while (fasterLeft.size > NaviFaster.LEFT_KEPT) fasterLeft.removeAt(0) }
    // Navi L-068: the driver's own choice (or the way round a closed road) is the road kept from now on
    session.direction = o.route.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
    session.go(o.route, simulate = session.simulating)
    net.prototux.aare.DiagLog.add("route: %s taken: %.1f km".format(java.util.Locale.ROOT, why, o.route.distance / 1000), area = "NAVI")
}

/**
 * Navi L-078 ("verwerfen"): the driver put the offer away. Its road is not offered again on this trip unless it saves
 * [NaviFaster.MORE_MIN] min more than now (Navi I-115: it came back every five minutes, said aloud each time).
 */
internal fun NaviKeep.leaveFaster() {
    val o = faster.value ?: return
    faster.value = null; aroundClosure.value = false; fasterTakeAt.value = 0L
    o.diff?.let { d -> fasterLeft += NaviFaster.Left(d.mid, o.minutes); while (fasterLeft.size > NaviFaster.LEFT_KEPT) fasterLeft.removeAt(0) }
    net.prototux.aare.DiagLog.add("faster route: put away by the driver (%d min faster) - this road is not offered again unless it saves %d min more".format(
        java.util.Locale.ROOT, o.minutes, NaviFaster.MORE_MIN), area = "NAVI")
}


/**
 * 17.11.2026 (drive): "Er hat eine Straßensperrung erkannt, 3 Kilometer vorher ... aber er leitet mich da trotzdem
 * durch ... Er sagt Straßensperrung, hau durch da." Closures were only kept away from when planning; one that shows up
 * on the way was only said. Now a closure on the route within [CLOSURE_AHEAD_M] is kept from as well: the routes from
 * here are planned without it and one free of it is offered at once ("Route um die Sperrung", "Wechseln"), said too.
 * Each closure offered once; one without a free route is looked at again after [CLOSURE_RETRY_MS].
 */
internal suspend fun NaviKeep.checkClosure(app: Context, session: NaviSession, speaker: NaviSpeaker, t: TripState.Navigating, r: uniffi.ferrostar.Route, driven: Double) {
    if (faster.value != null || throughClosure) return
    // only what is closed (Navi I-097, E-035): the motorway works' own closed carriageway is driven through
    val c = trafficAhead.value.firstOrNull { it.closed && it.alongM > driven && it.alongM - driven < CLOSURE_AHEAD_M } ?: return
    val key = "%.4f,%.4f".format(java.util.Locale.ROOT, c.incident.start.latitude, c.incident.start.longitude)
    val nowMs = android.os.SystemClock.uptimeMillis()
    val tried = closuresHandled[key]
    if (tried != null && (tried == Long.MAX_VALUE || nowMs - tried < CLOSURE_RETRY_MS)) return
    closuresHandled[key] = nowMs
    // the closed stretch as the route runs over it
    val all = r.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
    val closed = ArrayList<Position>(); var m = 0.0
    for (k in all.indices) { if (k > 0) m += GeoMath.metres(all[k - 1], all[k]); if (m >= c.alongM - 20 && m <= maxOf(c.endM, c.alongM + 50) + 20) closed += all[k] }
    if (closed.size < 2) return
    val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
    val waypoints = t.remainingWaypoints.map { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) }
    if (waypoints.isEmpty()) return
    session.closures = (session.closures + NaviClosures.excludePoints(listOf(closed))).distinct()
    val alts = runCatching { session.routesFrom(here, waypoints, chargeStops.value.map { it.charger.at }) }.onFailure { android.util.Log.w("MateNavi", "around the closure: $it") }.getOrNull().orEmpty()
    val free = alts.firstOrNull { a -> NaviClosures.onClosures(a.geometry.map { Position(longitude = it.lng, latitude = it.lat) }, listOf(closed)) == 0.0 }
    // into the kept log (24.11.2026: whether a way round a closure was offered could not be seen)
    net.prototux.aare.DiagLog.add("closure %.0f m ahead: %d routes from here, %s".format(java.util.Locale.ROOT, c.alongM - driven, alts.size,
        if (free != null) "one free of it - offered" else "none free of it - looked at again in 2 min"), area = "NAVI")
    if (free == null) {
        // Navi I-097: said and shown all the same, once - before, a closure without a way round was kept silent
        if (tried == null) {
            closureNotice.value = NaviKeep.ClosureNotice(
                if (c.incident.road.isEmpty()) app.getString(net.prototux.aare.R.string.detour_popup_title) else app.getString(net.prototux.aare.R.string.detour_popup_title_road, c.incident.road),
                listOfNotNull(NaviDetour.cause(listOf(c.incident.text)).ifEmpty { null }, app.getString(net.prototux.aare.R.string.detour_none)).joinToString(" · "))
            speaker.warn(NaviTrafficSigns.spoken(app, c.incident, c.alongM - driven, 8) + ". " + app.getString(net.prototux.aare.R.string.detour_none))
        }
        return
    }
    closuresHandled[key] = Long.MAX_VALUE
    val more = free.steps.sumOf { it.duration } - t.progress.durationRemaining
    aroundClosure.value = true
    // Navi L-070: what is closed and what the way round costs, as a card over the map
    val moreMin = Math.round(more / 60).toInt()
    closureNotice.value = NaviKeep.ClosureNotice(
        if (c.incident.road.isEmpty()) app.getString(net.prototux.aare.R.string.detour_popup_title) else app.getString(net.prototux.aare.R.string.detour_popup_title_road, c.incident.road),
        listOfNotNull(NaviDetour.cause(listOf(c.incident.text)).ifEmpty { null }, app.getString(net.prototux.aare.R.string.detour_around),
            if (moreMin >= NaviDetour.MORE_MIN) app.getString(net.prototux.aare.R.string.detour_more, moreMin) else null).joinToString(" · "))
    faster.value = NaviFaster.Offer(free, moreMin); fasterTakeAt.value = 0L
    speaker.warn(app.getString(net.prototux.aare.R.string.traffic_closure_route_say))
}

/** Jams of [placed] (delay of a minute or more, along the route) into the session's known jams, newest kept. */
internal fun NaviKeep.keepJams(session: NaviSession, all: List<Position>, placed: List<NaviTraffic.Ahead>) {
    val now = android.os.SystemClock.elapsedRealtime()
    val fresh = placed.filter { it.along && (it.incident.delayS ?: 0) >= JAM_MIN_S }.map { a ->
        NaviTraffic.KnownJam(a.incident.start, pointAlong(all, a.alongM + 60.0), a.incident.delayS ?: 0, now)
    }
    if (fresh.isEmpty()) return
    val key = { j: NaviTraffic.KnownJam -> "%.4f,%.4f".format(java.util.Locale.ROOT, j.start.latitude, j.start.longitude) }
    session.knownJams = (fresh + session.knownJams).distinctBy(key).take(JAM_MAX)
    android.util.Log.i("MateNavi", "known jams: ${session.knownJams.size} (${fresh.size} from this look)")
}


/** The point [m] metres along [line] (its end beyond). */
internal fun NaviKeep.pointAlong(line: List<Position>, m: Double): Position {
    var acc = 0.0
    for (k in 1 until line.size) {
        val d = GeoMath.metres(line[k - 1], line[k])
        if (acc + d >= m) { val f = if (d > 0) (m - acc) / d else 0.0
            return Position(longitude = line[k - 1].longitude + f * (line[k].longitude - line[k - 1].longitude),
                latitude = line[k - 1].latitude + f * (line[k].latitude - line[k - 1].latitude)) }
        acc += d
    }
    return line.last()
}
