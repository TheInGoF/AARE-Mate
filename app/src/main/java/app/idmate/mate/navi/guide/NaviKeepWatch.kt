// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import android.content.Context
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargeAsk
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.route.NaviResume
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.vehicle.CarDataService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

// The guided trip watched while Mate runs: the car gone and back, the position, the charging stops reached (from NaviKeep, System L-126).

/**
 * The car disconnected. A trip being guided waits up to [AWAY_MS], silent, with its route and progress - the car back
 * in time ([carBack]), it goes on without asking Valhalla anew. Otherwise, or without a trip, the guidance stops (the
 * trip stays saved for "Fortsetzen") and the screen starts empty.
 */
internal fun NaviKeep.carGone() {
    // 25.11.2026 ("wenn die Verbindung von Android Auto abbricht, dann habe ich das Ziel ja scheinbar auch erreicht"):
    // the car stood or was in P near the end a moment ago - the trip is arrived; a drop while driving still waits
    val still = stillNearEnd?.takeIf { System.currentTimeMillis() - it.first < 5_000 }
    val m = made
    if (still != null && guiding.value && testDrive.value != true && m != null) {
        net.prototux.aare.DiagLog.add("arrived: the car went away standing (${still.second}) - the trip ends")
        m.first.arriveNow()
        awayJob?.cancel()
        awayJob = scope.launch { kotlinx.coroutines.delay(2000); stopNow() }
        return
    }
    if (guiding.value && testDrive.value != true && made != null) {
        away = true
        made?.third?.let { it.stop(); it.muted = true }
        awayJob?.cancel()
        awayJob = scope.launch {
            kotlinx.coroutines.delay(AWAY_MS)
            if (away) { android.util.Log.i("MateNavi", "car gone for 10 min: guidance stopped"); away = false; stopNow() }
        }
        android.util.Log.i("MateNavi", "car gone: the trip waits up to 10 min")
        net.prototux.aare.DiagLog.add("navi: car gone - the trip waits up to 10 min")
        return
    }
    stopNow()
}


/** The car connected again: a trip waiting since [carGone] goes on (its voice back). */
internal fun NaviKeep.carBack() {
    if (!away) return
    away = false
    awayJob?.cancel(); awayJob = null
    made?.third?.muted = false
    android.util.Log.i("MateNavi", "car back: the trip goes on")
    net.prototux.aare.DiagLog.add("navi: car back - the trip goes on without a new route")
}


internal fun NaviKeep.stopNow() {
    awayJob?.cancel(); awayJob = null; away = false; stillNearEnd = null
    made?.third?.muted = false
    made?.let { (session, _, speaker) -> session.stop(); speaker.stop() }
    guiding.value = false; routeJson.value = null; drawnLine.value = emptyList(); drawnFor = null; limits.value = null
    target.value = null; chargeStops.value = emptyList(); ownStops.value = emptyList(); testDrive.value = null; rolling = null
    clearFaster(); trafficAhead.value = emptyList(); flowAhead.value = emptyList(); closuresHandled.clear(); farClosures.clear(); fasterLeft.clear(); fasterSaid = null
    android.util.Log.i("MateNavi", "car gone: guidance stopped")
}


/**
 * Spoken instructions and the turns for the car, from the session's state whatever is on the screen; nothing once the
 * guidance ends.
 */
internal fun NaviKeep.watch(app: Context, session: NaviSession, speaker: NaviSpeaker) {
    watching?.cancel()
    // a new route after leaving the planned one is a warning (O193), said whatever is on the screen
    rerouteWatch?.cancel()
    rerouteWatch = scope.launch {
        var seen = session.reroutes
        var saidAt = 0L
        session.route.collect {
            // said once a minute at most: a new route every few seconds piled the words up, and the voice said them a
            // minute late (19.11.2026: "Thorsten immer noch eine Minute später neue Route gesagt")
            val now = android.os.SystemClock.elapsedRealtime()
            // System I-091 (22.11.2026: "dass er beim Starten in der Route und beim Neuberechnen in solchen Fällen, wo es
            // vorgesehen ist, nicht dann jedes Mal sagt, dass er neu berechnet"): only a new route after leaving the
            // planned one - a route put in on purpose resets the count (it was said then too), and the first minute
            // after a start or a planned change the car is often still beside the route (the car park, the charger)
            val more = session.reroutes > seen
            if (more && guiding.value && now - saidAt > NEW_ROUTE_SAY_MS && now - session.goneAt > QUIET_AFTER_GO_MS) {
                saidAt = now
                speaker.warn(app.getString(net.prototux.aare.R.string.mate_navi_warn_new_route))
            }
            seen = session.reroutes
        }
    }
    warnWatch?.cancel()
    warnWatch = scope.launch { warnings(app, session, speaker) }
    // Navi L-062: the charge target at a charging stop, whatever is on the screen (the dashboard shows it too)
    targetWatch?.cancel()
    targetWatch = scope.launch {
        var said: String? = null
        while (true) {
            val tg = if (stoppedAt.value != null && testDrive.value != true) runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { chargeTargetNow(app, session) } }.getOrNull() else null
            chargeTarget.value = tg
            tg?.let { val line = "charging: target %.0f %% (%.0f min), %.0f %% at the %s%s".format(java.util.Locale.ROOT, it.percent, it.minutes,
                it.arrivePercent, if (it.toCharger) "next charger" else "destination", it.kmh?.let { k -> " at $k km/h" } ?: "")
                // into the log when it moves by a percent or more
                val key = "${Math.round(it.percent)}/${it.ready}"
                if (key != said) { said = key; net.prototux.aare.DiagLog.add(line, area = "CHARGE")
                    // Navi I-082: kept with the trip - there at once when the car comes back on here
                    val stop = stoppedAt.value; val soc = CarDataService.car(app)?.socPercent
                    if (stop != null && soc != null) runCatching { NaviResume.saveTarget(app, stop.charger.at, stop.charger.kw, it, soc) } } }
            kotlinx.coroutines.delay(if (stoppedAt.value != null) TARGET_MS else 5_000)
        }
    }
    watching = scope.launch {
        var lastHeadUp: Pair<Int, Long>? = null
        var lastHeadUpMs = 0L
        // the announcements said, by their id: each once, and an older one never after a newer
        val said = LinkedHashSet<java.util.UUID>()
        var sentNothing = true
        var lastWaypoints: List<uniffi.ferrostar.Waypoint> = emptyList()
        var approaching: ChargePlanner.Stop? = null
        var closest = Double.MAX_VALUE
        session.state.collect { st ->
            // arrived, shown or not: nothing left to go on with (it was offered again after an arrival behind the
            // music and the car switched off)
            if (guiding.value && st.tripState is TripState.Complete) { NaviResume.clear(app); notePin(app); etaArrived(app); chargeOverrides.value = emptyList(); noCharge.value = emptyList(); tripRules.value = null }
            val t = if (guiding.value) st.tripState as? TripState.Navigating else null
            if (t != null) session.route.value?.let { r ->
                noteProgress(r, r.distance, t.progress.distanceRemaining)
                runCatching { noteEta(app, r, t, NaviWayTime.leftS(t), arrivalDelayS(r, r.distance - t.progress.distanceRemaining),
                    stillToCharge(t).sumOf { it.stayMinutes } * 60) }
            }
            // a waypoint passed: a planned charging stop reached is said and shown; driven 300 m on, it goes
            if (t != null) {
                val now = t.remainingWaypoints
                // Ferrostar passes a waypoint 100 m before it: the stop is noted then, said and shown once the car is there
                if (now.size < lastWaypoints.size) lastWaypoints.firstOrNull()?.let { w ->
                    val at = Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat)
                    // Navi I-081: the waypoint passed, as Mate asked for it - a planned charger or not, exactly
                    val passed = session.viasOf(session.route.value)?.let { v -> (lastWaypoints.size - 1).takeIf { it in 1..v.size }?.let { v.takeLast(it).first() } }
                    approaching = if (passed != null) passed.takeIf { it.charger }?.let { p -> chargeStops.value.minByOrNull { GeoMath.metres(it.charger.at, p.at) }
                            ?.takeIf { GeoMath.metres(it.charger.at, p.at) < NaviStops.STOP_MATCH_M } }
                        else chargeStops.value.firstOrNull { GeoMath.metres(it.charger.at, at) < NaviStops.STOP_MATCH_M }
                    closest = Double.MAX_VALUE
                }
                val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
                approaching?.let { stop ->
                    val d = GeoMath.metres(stop.charger.at, here)
                    // there: close by, or past the closest point of a charger a little off the road
                    val there = d <= THERE_M || (closest < NEAR_M && d > closest + 15)
                    closest = minOf(closest, d)
                    if (there) {
                        approaching = null
                        atCharger.value = stop
                        stoppedAt.value = stop
                        visited += stop.charger
                        if (testDrive.value != true) keepWayOn(app, session, stop)
                        // the charger planned, put first when a charge is noticed here (not in test drives); no visit yet -
                        // the car may drive on without charging (System I-143)
                        if (testDrive.value != true) ChargeAsk.plannedReached(app, stop.charger)
                        speaker.warn(app.getString(net.prototux.aare.R.string.mate_navi_at_charger_say, stop.leavePercent.toInt(), stop.chargeMinutes.toInt().coerceAtLeast(1)))
                        android.util.Log.i("MateNavi", "charging stop reached: %.0f -> %.0f %%, %.0f min".format(stop.arrivePercent, stop.leavePercent, stop.chargeMinutes))
                    } else if (d > LEAVE_M) approaching = null   // driven past
                }
                lastWaypoints = now
                atCharger.value?.let { s ->
                    if (GeoMath.metres(s.charger.at, here) > LEAVE_M) { atCharger.value = null; leftCharger.value = s; android.util.Log.i("MateNavi", "charging stop left") }
                }
                stoppedAt.value?.let { s ->
                    if (GeoMath.metres(s.charger.at, here) > LEAVE_M) {
                        stoppedAt.value = null; chargeTarget.value = null
                        // Navi I-082: what was kept for going on from this stop is done with
                        wayWatch?.cancel(); keptTarget.value = null; runCatching { NaviResume.clearKept(app) }
                        // its card closed before: the stop left all the same (Navi L-056 step 2 weighs the speeds ahead anew)
                        if (leftCharger.value !== s) leftCharger.value = s
                    }
                }
            } else { lastWaypoints = emptyList(); atCharger.value = null; stoppedAt.value = null; chargeTarget.value = null; approaching = null }
            // only when what the bar shows changes, not with every position
            val turn = t?.let { tt -> NaviManeuver.routingInfo(tt, withNext = false)?.currentStep?.maneuver?.let { m ->
                NaviKeep.NextTurn(m.type, m.roundaboutExitAngle, NaviManeuver.distance(tt.progress.distanceToNextManeuver)) } }
            val was = nextTurn.value
            if (turn?.type != was?.type || turn?.angle != was?.angle || turn?.distance?.displayDistance != was?.distance?.displayDistance ||
                turn?.distance?.displayUnit != was?.distance?.displayUnit) nextTurn.value = turn
            if (t == null) {
                if (!sentNothing) { NaviHeadUp.sink?.invoke(null); sentNothing = true; lastHeadUp = null }
                return@collect
            }
            // O230: the next steps' announcements computed ahead in Kokoro (when that voice is chosen)
            // The next announcements in order, not the whole rest of the route (18.11.2026: "Die App läuft aktuell
            // ziemlich unperformant"): a long trip has a few hundred, more than the voice keeps (NaviKokoro.KEEP) -
            // computing them all threw the nearest ones away again and began anew with every step, so the voice
            // computed without end on two cores beside the map. The next ones are ready long before they are due.
            val ahead = t.remainingSteps.asSequence().flatMap { st -> NaviKeep.spoken(st).asSequence().map { it.text } }.take(NaviKokoro.AHEAD).toList()
            if (ahead != preparedFor) { preparedFor = ahead; speaker.prepare(ahead) }
            // F4: each instruction once at its distance - early by the way the car goes while Mate's chain takes to
            // the car's speakers (21.11.2026: "vor berechnen und zum richtigen Zeitpunkt ausgeben"), so it is heard at
            // its distance, not one or two seconds (20 to 55 m) after it
            // nothing inside a roundabout (Navi I-100): its exit was said before it
            val inRound = t.remainingSteps.firstOrNull()?.let { NaviKeep.insideRoundabout(it) } == true
            val due = if (inRound) null else dueInstruction(t, leadSpeedMs(t, session)) ?: t.spokenInstruction
            due?.let { if (said.add(it.utteranceId)) { if (said.size > 500) said.remove(said.first()); speaker.say(it.utteranceId, it.text, t.remainingSteps.size, it.triggerDistanceBeforeManeuver) } }
            // step 8: once per 10 m and each new step
            // at most once a second (as Android Auto's own rate), a new step at once - every 10 m was three times a
            // second on the main thread in the faster test drive
            val key = t.remainingSteps.size to (t.progress.distanceToNextManeuver / 10).toLong()
            val nowMs = android.os.SystemClock.uptimeMillis()
            // standing still, the same again every 2 s: a new turn the car's displays hold back for a moment (NavStatusBridge,
            // against flicker) still gets there at a red light
            if ((key == lastHeadUp && nowMs - lastHeadUpMs < 2000) || (key.first == lastHeadUp?.first && nowMs - lastHeadUpMs < 1000)) return@collect
            lastHeadUp = key; lastHeadUpMs = nowMs
            val charging = stillToCharge(t).sumOf { it.stayMinutes } * 60 +
                (session.route.value?.let { r -> arrivalDelayS(r, r.distance - t.progress.distanceRemaining) } ?: 0.0)
            val trip = runCatching {
                NaviHeadUp.trip(t, target.value?.name.orEmpty(), charging, System.currentTimeMillis()) { app.getString(net.prototux.aare.R.string.mate_navi_exit, it) }
            }.onFailure { android.util.Log.w("MateNavi", "head-up: $it") }.getOrNull()
            NaviHeadUp.sink?.invoke(trip); sentNothing = false
        }
    }
}
