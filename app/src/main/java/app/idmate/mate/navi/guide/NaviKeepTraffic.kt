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
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.traffic.NaviClosures
import app.idmate.mate.navi.traffic.NaviJams
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.navi.traffic.NaviTrafficSigns
import app.idmate.mate.navi.traffic.TomTomBudget
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

internal fun NaviKeep.clearFaster() {
    faster.value = null
    fasterTakeAt.value = 0L
}

private fun NaviKeep.drivenNow(session: NaviSession, source: uniffi.ferrostar.Route): Double? {
    if (!guiding.value || session.route.value !== source || session.offRoute.value) return null
    val current = session.state.value.tripState as? TripState.Navigating ?: return null
    return source.distance - current.progress.distanceRemaining
}

internal fun NaviKeep.closureAhead(driven: Double) = NaviFaster.closureAhead(trafficAhead.value, driven, throughClosure)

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
    faster.value?.let { o ->
        if (NaviFaster.passed(o, driven)) {
            clearFaster()
            net.prototux.aare.DiagLog.add("faster route: the car passed where the roads part - the offer is gone", area = "NAVI")
        } else if (fasterTakeAt.value in 1..nowMs) {
            if (takeFasterNow(session, o, "faster route (by itself after ${FASTER_TAKE_MS / 1000} s without an answer)")) {
                speaker.warn(app.getString(net.prototux.aare.R.string.traffic_faster_taken_say))
            }
        }
        return
    }
    if (fasterCheckedAt != 0L && nowMs - fasterCheckedAt < FASTER_MS) return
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
    currentCoroutineContext().ensureActive()
    if (drivenNow(session, r) == null) return
    val driveS = NaviWayTime.leftS(t, learned = false)
    val reports = trafficAhead.value
    val flows = flowAhead.value
    // our road from the car on, and the jams known on it (reports and flow, each place once)
    val all = r.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
    val jams = NaviJams.jams(reports, flows, driven) { m -> freeMs(r, m) }
    class Other(val route: uniffi.ferrostar.Route, val diff: NaviRouteDiff.Diff, val savedS: Double, val countedS: Double, val ownS: Double)
    val others = ArrayList<Other>(); val told = ArrayList<String>()
    for (a in alts) {
        val line = a.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
        val d = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { NaviRouteDiff.of(NaviRouteDiff.tail(all, driven), line) }
        if (d == null) { told += "the road the car is on"; continue }
        val near = ArrayList<Position>(); var m = 0.0
        for (k in line.indices) { if (k > 0) m += GeoMath.metres(line[k - 1], line[k]); near += line[k]; if (m > TRAFFIC_AHEAD_M) break }
        // each other road with its own reports and its own flow, counted as the guided road's (I-097: by the reports alone
        // a road full of diverted traffic looked free)
        if (TomTomBudget.exhausted(app)) return
        val own = try {
            val inc = NaviTraffic.incidentsAlong(app, near, requireComplete = true)
            val flow = NaviJams.flowAlong(app, near, requireComplete = true)
            val otherJams = NaviJams.jams(inc, flow, 0.0) { m -> freeMs(a, m) }
            NaviFaster.delayS(inc, otherJams, 0.0, listOf(0.0..TRAFFIC_AHEAD_M))
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            told += "another road: traffic unknown (${e.javaClass.simpleName}), skipped"
            continue
        }
        val counted = NaviFaster.delayS(reports, jams, driven, NaviFaster.counted(driven, d, TRAFFIC_AHEAD_M)) + (NaviDebug.fakeDelayS ?: 0)
        val saved = NaviFaster.savedS(driveS, counted, a.steps, own)
        others += Other(a, d, saved, counted, own)
        told += "another road %.1f km on (%.1f km for our %.1f km): our delay there %.0f min, its own %.0f min, saves %.0f min".format(java.util.Locale.ROOT,
            d.forkM / 1000, (d.otherJoinM - d.otherForkM) / 1000, (d.joinM - d.forkM) / 1000, counted / 60, own / 60, saved / 60)
    }
    currentCoroutineContext().ensureActive()
    val nowDriven = drivenNow(session, r) ?: return
    if (closureAhead(nowDriven) != null || TomTomBudget.exhausted(app) || !net.prototux.aare.Settings(app).trafficShown) return
    val worth = others.filter { it.countedS >= MIN_DELAY_S && NaviFaster.worth(it.savedS, it.countedS, it.ownS, session.roadKind != NaviSession.Kind.FAST) && !NaviFaster.passed(driven + it.diff.forkM, driven, nowDriven) }.sortedByDescending { it.savedS }
    val pick = worth.firstOrNull { !NaviFaster.leftBefore(fasterLeft, it.diff, Math.round(it.savedS / 60).toInt()) }
    net.prototux.aare.DiagLog.add("faster route: now %.0f min with %.0f min delay (%.0f reported); %d route(s) from here: %s%s".format(java.util.Locale.ROOT,
        (driveS + delay) / 60, delay / 60, reported / 60, alts.size, told.joinToString("; ").ifEmpty { "none" },
        when { pick != null -> " - offered"; worth.isNotEmpty() -> " - left by the driver before, not offered again"; else -> "" }), area = "NAVI")
    if (pick == null) return
    val minutes = Math.round(pick.savedS / 60).toInt()
    val shownAt = android.os.SystemClock.uptimeMillis()
    fasterTakeAt.value = NaviFaster.deadline(shownAt)
    faster.value = NaviFaster.Offer(r, pick.route, minutes, pick.diff, madeAtM = driven, forkAtM = driven + pick.diff.forkM,
        delayMin = Math.round(pick.countedS / 60).toInt(), moreM = pick.route.distance - t.progress.distanceRemaining)
    // the same road offered again soon (a new route in between) is shown, not said again
    val again = fasterSaid?.let { (mid, at) -> NaviFaster.sameRoad(pick.diff, mid) && shownAt - at < NaviFaster.SAID_AGAIN_MS } == true
    if (!again) speaker.warn(app.getString(net.prototux.aare.R.string.traffic_faster_say, minutes, (FASTER_TAKE_MS / 1000).toInt()))
    fasterSaid = pick.diff.mid to shownAt
}

/** The button and the timeout both check the live route and position, even between two warning ticks. */
internal fun NaviKeep.takeFasterNow(session: NaviSession, o: NaviFaster.Offer, why: String): Boolean {
    if (faster.value !== o) return false
    val driven = drivenNow(session, o.source)
    clearFaster()
    if (driven == null || NaviFaster.passed(o, driven) || closureAhead(driven) != null) return false
    o.diff?.let { d -> fasterLeft += NaviFaster.Left(d.oursMid, o.minutes); while (fasterLeft.size > NaviFaster.LEFT_KEPT) fasterLeft.removeAt(0) }
    takeTrafficRoute(session, o.route, why)
    return true
}

/** The map follows session.route, including a change made while another panel is open. */
private fun NaviKeep.takeTrafficRoute(session: NaviSession, route: uniffi.ferrostar.Route, why: String) {
    session.direction = route.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
    session.roadKind = NaviSession.Kind.FAST
    session.go(route, simulate = session.simulating)
    net.prototux.aare.DiagLog.add("route: %s taken: %.1f km".format(java.util.Locale.ROOT, why, route.distance / 1000), area = "NAVI")
}

/**
 * Navi L-078 ("verwerfen"): the driver put the offer away. Its road is not offered again on this trip unless it saves
 * [NaviFaster.MORE_MIN] min more than now (Navi I-115: it came back every five minutes, said aloud each time).
 */
internal fun NaviKeep.leaveFaster(o: NaviFaster.Offer) {
    if (faster.value !== o) return
    clearFaster()
    o.diff?.let { d -> fasterLeft += NaviFaster.Left(d.mid, o.minutes); while (fasterLeft.size > NaviFaster.LEFT_KEPT) fasterLeft.removeAt(0) }
    net.prototux.aare.DiagLog.add("faster route: put away by the driver (%d min faster) - this road is not offered again unless it saves %d min more".format(
        java.util.Locale.ROOT, o.minutes, NaviFaster.MORE_MIN), area = "NAVI")
}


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
    val closed = NaviRouteDiff.sub(all, (c.alongM - 20).coerceAtLeast(0.0), maxOf(c.endM, c.alongM + 50) + 20)
    if (closed.size < 2) return
    val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
    val waypoints = t.remainingWaypoints.map { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) }
    if (waypoints.isEmpty()) return
    session.closures = (session.closures + NaviClosures.excludePoints(listOf(closed))).distinct()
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
                if (c.incident.road.isEmpty()) app.getString(net.prototux.aare.R.string.detour_popup_title) else app.getString(net.prototux.aare.R.string.detour_popup_title_road, c.incident.road),
                listOfNotNull(NaviDetour.cause(listOf(c.incident.text)).ifEmpty { null }, app.getString(net.prototux.aare.R.string.detour_none)).joinToString(" · "))
            speaker.warn(NaviTrafficSigns.spoken(app, c.incident, c.alongM - driven, 8) + ". " + app.getString(net.prototux.aare.R.string.detour_none))
        }
        return
    }
    closuresHandled[key] = Long.MAX_VALUE
    val more = NaviWayTime.wholeS(free, learned = false) - NaviWayTime.leftS(t, learned = false)
    // Navi L-070: what is closed and what the way round costs, as a card over the map
    val moreMin = Math.round(more / 60).toInt()
    closureNotice.value = NaviKeep.ClosureNotice(
        if (c.incident.road.isEmpty()) app.getString(net.prototux.aare.R.string.detour_popup_title) else app.getString(net.prototux.aare.R.string.detour_popup_title_road, c.incident.road),
        listOfNotNull(NaviDetour.cause(listOf(c.incident.text)).ifEmpty { null }, app.getString(net.prototux.aare.R.string.detour_around),
            if (moreMin >= NaviDetour.MORE_MIN) app.getString(net.prototux.aare.R.string.detour_more, moreMin) else null).joinToString(" · "))
    takeTrafficRoute(session, free, "the way round a closed road")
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
