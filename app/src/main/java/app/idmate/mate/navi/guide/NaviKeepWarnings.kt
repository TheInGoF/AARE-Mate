// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import android.content.Context
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.map.freeMs
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.traffic.NaviClosures
import app.idmate.mate.navi.traffic.NaviJams
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.navi.traffic.NaviTrafficSigns
import app.idmate.mate.navi.traffic.TomTomBudget
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

// The warnings and announcements along the guided route (from NaviKeep, System L-126).

/**
 * Once a second while guiding, whatever is on the screen: the optional tone over the speed limit (O194) - it was only
 * heard with the map in front. Read from the settings at each new route. (The speed camera warning was taken out again
 * on 20.11.2026, before the repository went public.)
 */
internal suspend fun NaviKeep.warnings(app: Context, session: NaviSession, speaker: NaviSpeaker): Unit = coroutineScope {
    var trafficJob: Job? = null
    var fasterJob: Job? = null
    var closureJob: Job? = null
    var forRoute: uniffi.ferrostar.Route? = null
    var trafficAt = 0L
    var trafficFullAt = 0L
    var routeAt = 0L
    fun clearTraffic() {
        trafficJob?.cancel()
        fasterJob?.cancel()
        closureJob?.cancel()
        trafficAt = 0L
        trafficFullAt = 0L
        fasterCheckedAt = 0L
        clearFaster()
        trafficAhead.value = emptyList()
        flowAhead.value = emptyList()
    }
    val saidTraffic = HashSet<String>()
    var lastClosedSaid = ""
    var alert: NaviSpeedAlert? = null
    var tone = NaviSpeedAlert.tone(""); var volume = 1f
    var standing = 0
    while (true) {
        kotlinx.coroutines.delay(1000)
        val t = session.state.value.tripState as? TripState.Navigating
        val r = session.route.value
        if (!guiding.value || t == null || r == null) {
            forRoute = null; stillNearEnd = null; saidTraffic.clear()
            clearTraffic()
            if (!guiding.value) { session.knownJams = emptyList(); closuresHandled.clear(); farClosures.clear(); fasterLeft.clear(); fasterSaid = null }
            continue
        }
        if (r !== forRoute) {
            // Distances in both lists belong to the previous route, even while the next request is pending.
            forRoute = r
            routeAt = android.os.SystemClock.uptimeMillis()
            clearTraffic()
            val st = net.prototux.aare.Settings(app)
            alert = if (st.speedWarn) NaviSpeedAlert(st.speedWarnOver, st.speedWarnTimes) else null
            tone = NaviSpeedAlert.tone(st.speedWarnTone); volume = st.speedWarnVolume / 100f
        }
        val driven = r.distance - t.progress.distanceRemaining
        val kmh = speedMs(t, session)?.let { it * 3.6 }
        // 18.11.2026 ("nur noch oben links die Anzeige 10 Meter Ziel erreicht, aber ich habe weder das Pop-up gesehen
        // und die Route wurde nicht beendet ... es wäre schon hilfreich, wenn ich im Umkreis zum Stehen komme und er
        // dann sagt, okay, ich habe mein Ziel erreicht"): standing for [ARRIVE_STAND_S] seconds near the route's end
        // is the arrival - a parking place is rarely the route's last metre
        val end = r.geometry.lastOrNull()
        val here = t.userLocation.coordinates
        val crow = end?.let { GeoMath.metres(Position(longitude = here.lng, latitude = here.lat), Position(longitude = it.lng, latitude = it.lat)) }
        // the car in P, said within the last half minute
        val parked = net.prototux.aare.car.CarData.state.value.gear?.let { it.value == 101 && System.currentTimeMillis() - it.atMillis < 30_000 } == true
        // a planned charging stop or an own stop close by: P there is a break, not the arrival
        val hereP = Position(longitude = here.lng, latitude = here.lat)
        val atStop = atCharger.value != null || chargeStops.value.any { GeoMath.metres(it.charger.at, hereP) < STOP_NEAR_M } ||
            ownStops.value.any { GeoMath.metres(it.first, hereP) < STOP_NEAR_M }
        // for a car gone right now (carGone): standing or in P near the end counts as arrived
        stillNearEnd = if (!atStop && kmh != null && (kmh < 3.0 || parked) && t.progress.distanceRemaining <= ARRIVE_P_WAY_M)
            System.currentTimeMillis() to "%.0f m of the way left%s".format(t.progress.distanceRemaining, if (parked) ", in P" else "") else null
        val need = standNeededS(kmh, t.progress.distanceRemaining, crow, parked && !atStop)
        if (need != null) standing++ else standing = 0
        if (need != null && standing >= need) {
            standing = 0
            net.prototux.aare.DiagLog.add("arrived: the car stands %.0f m from the route's end (%.0f m of the way left)%s - the trip ends".format(crow ?: 0.0, t.progress.distanceRemaining, if (parked) ", in P" else ""))
            session.arriveNow()
            continue
        }
        // F2 step 2: the incidents ahead, asked again every few minutes (with the traffic on and a map server)
        val nowMs = android.os.SystemClock.uptimeMillis()
        val trafficOn = net.prototux.aare.Settings(app).trafficShown && !TomTomBudget.exhausted(app, TomTomBudget.Kind.MESSAGES)
        if (!trafficOn) {
            // traffic off or the day's budget spent: what was found before is not kept on (said, in the arrival, on the line)
            clearTraffic()
        // Navi I-091: a short trip through town saw TomTom two or three times in all - near the end of the way it is asked
        // more often (few tiles there, the day's budget holds)
        } else if (trafficAt == 0L || nowMs - trafficAt > (if (t.progress.distanceRemaining < TRAFFIC_NEAR_M) TRAFFIC_NEAR_MS else TRAFFIC_MS)) {
            trafficAt = nowMs
            // the whole rest of the trip each time (Navi L-088, 02.01.2027: "Dann erhöhen wir die Abfrage einfach auf die
            // komplette Streckenlänge"); once the day's calls are nearly spent only the next [TRAFFIC_AHEAD_M], and the
            // whole every [TRAFFIC_FULL_MS] as before (17.11.2026)
            val full = !TomTomBudget.tight(app) || trafficFullAt == 0L || nowMs - trafficFullAt > TRAFFIC_FULL_MS
            if (full) trafficFullAt = nowMs
            val all = r.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
            var m = 0.0; var start = 0
            for (k in 1 until all.size) { m += GeoMath.metres(all[k - 1], all[k]); if (m <= driven) start = k }
            val line = ArrayList<Position>(); var ahead = 0.0
            for (k in start until all.size) { if (k > start) ahead += GeoMath.metres(all[k - 1], all[k]); line += all[k]; if (!full && ahead > TRAFFIC_AHEAD_M) break }
            val nearEnd = driven + TRAFFIC_AHEAD_M
            trafficJob?.cancel()
            trafficJob = launch {
                fun current(): Boolean {
                    ensureActive()
                    return guiding.value && session.route.value === r && net.prototux.aare.Settings(app).trafficShown
                }
                val gaps = ArrayList<ClosedFloatingPointRange<Double>>()
                val found = runCatching { NaviTraffic.incidentsAlong(app, line, gaps = gaps) }.onFailure { android.util.Log.w("MateNavi", "incidents: $it") }.getOrNull()
                if (found != null && current()) {
                    // placed along the part asked: shifted to the whole route's measure
                    // what is about a ramp the route drives past is no matter for it (NaviTraffic.besideRamps)
                    // Navi I-097: with the roads the flow tiles mark closed on the next km, and each closure told apart -
                    // the works' own (driven through) or closed
                    val closedFlow = runCatching { NaviClosures.closedFlowAlong(app, line, FLOW_AHEAD_M) }.onFailure { android.util.Log.w("MateNavi", "closed flow: $it") }.getOrNull().orEmpty()
                    if (!current()) return@launch
                    val placed = NaviClosures.markClosed(NaviTraffic.besideRamps(NaviClosures.withClosedFlow(found, closedFlow).map { it.shifted(startM(all, start)) }, rampsAt(r)))
                    val closedNow = placed.filter { it.closed }.joinToString { "%.1f km".format(java.util.Locale.ROOT, (it.alongM - driven) / 1000) }
                    if (closedNow != lastClosedSaid) { lastClosedSaid = closedNow
                        net.prototux.aare.DiagLog.add("closed road on the route ahead: ${closedNow.ifEmpty { "none" }} (${closedFlow.size} from the flow tiles)", area = "NAVI") }
                    // a near look keeps what the last whole look found further on; a stretch without an answer what was known of it
                    val off = startM(all, start)
                    val kept = trafficAhead.value.filter { k -> (!full && k.alongM > nearEnd) || gaps.any { k.alongM - off in it } }
                    trafficAhead.value = if (kept.isEmpty()) placed else (placed + kept).distinct().sortedBy { it.alongM }
                    // the jams with their direction, kept for the trip: a new route after leaving this one is chosen
                    // round them (I-080) - also once the car has left this route and its incidents are asked no more
                    keepJams(session, all, placed)
                    android.util.Log.i("MateNavi", "incidents on the route: ${found.size}, delay ahead %.0f s".format(incidentDelayS(driven)))
                    // Navi I-070: what TomTom gave, by kind, into the diagnosis log when it changes (roadworks missing on the
                    // strip could not be told from the log: only closures were in it, once each)
                    val kinds = placed.groupingBy { it.incident.kind }.eachCount().toSortedMap().entries.joinToString { (k, n) -> "${NaviTrafficSigns.word(app, k)} $n" }
                    val said = "%s%s%s".format(if (full) "whole route" else "next km", if (kinds.isEmpty()) ": none" else ": $kinds", if (gaps.isEmpty()) "" else "; ${gaps.size} stretch(es) without an answer")
                    if (said != lastTrafficSaid) { lastTrafficSaid = said; net.prototux.aare.DiagLog.add("traffic on the route ($said)", area = "NAVI") }
                }
                // the flow on the next 30 km: the route coloured as the roads (17.11.2026)
                val flow = runCatching { NaviJams.flowAlong(app, line, FLOW_AHEAD_M) }.onFailure { android.util.Log.w("MateNavi", "flow: $it") }.getOrNull()
                if (flow != null && current()) {
                    val off = startM(all, start)
                    val along = flow.map { it.copy(fromM = it.fromM + off, toM = it.toM + off) }
                    flowAhead.value = along
                    // Navi I-092: what the flow says, into the diagnosis log when it changes - the steps for slow / jam /
                    // standing and what a jam costs are to be set from real drives (said, stood and flow side by side)
                    val said = NaviJams.flowSaid(along) { at -> freeMs(r, at) } + NaviJams.roadsSeen.let { if (it.isEmpty()) "" else "; slow roads near: $it" }
                    if (said != lastFlowSaid) { lastFlowSaid = said; net.prototux.aare.DiagLog.add("traffic flow on the next km ($said)", area = "NAVI") }
                }
            }
        }
        // Keep the warning tick responsive. A closure preempts both the lookup and a pending timer.
        if (trafficOn && !session.offRoute.value) {
            if (closureAhead(driven) != null) {
                fasterJob?.cancel()
                clearFaster()
                if (closureJob?.isActive != true) closureJob = launch { checkClosure(app, session, speaker, t, r, driven) }
            } else if (fasterJob?.isActive != true) {
                // Navi L-088: a closed road far ahead before a faster one - never both at once; an offer shown goes on first
                val calm = nowMs - routeAt >= NaviFarClosure.CALM_MS
                fasterJob = launch { if (faster.value != null || !calm || !checkFar(app, session, speaker, t, r, driven)) checkFaster(app, session, speaker, t, r, driven) }
            }
        } else if (session.offRoute.value) {
            fasterJob?.cancel()
            clearFaster()
        }
        // the next one within [TRAFFIC_SAY_M] said once, as Google: "Stau in 3 Kilometern, etwa 6 Minuten Verzögerung"
        trafficAhead.value.firstOrNull { it.alongM > driven && it.alongM - driven < TRAFFIC_SAY_M && NaviTraffic.onOurWay(it) }?.let { a ->
            val key = "%.4f,%.4f".format(java.util.Locale.ROOT, a.incident.start.latitude, a.incident.start.longitude)
            if (saidTraffic.add(key)) {
                // said as the sign shows it: a lane narrowed for works is "Baustelle" (I-070)
                val text = NaviTrafficSigns.spoken(app, a.incident, a.alongM - driven, NaviTraffic.shownKind(a))
                speaker.warn(text)
                android.util.Log.i("MateNavi", "incident warning: $text")
            }
        }
        alert?.let { a ->
            // Navi I-069 ("Auf der Autobahn sollte er, wenn er nicht weiß, dass es unbegrenzt ist, einfach ruhig sein"): only
            // the limits of the route driven on, and not while off it - else no limit is known and nothing is said
            val l = limits.value?.takeIf { it.of(r) && !session.offRoute.value }?.along(driven)
            if (a.update(kmh, l) && speaker.mode != NaviSpeaker.Mode.MUTE) {
                NaviSpeedAlert.play(tone, volume, a.times)
                net.prototux.aare.DiagLog.add("speed warning: %.0f km/h where the map says %d, %.1f km along the route".format(java.util.Locale.ROOT,
                    kmh ?: 0.0, l ?: 0, driven / 1000), area = "NAVI")
            }
        }
    }
}
