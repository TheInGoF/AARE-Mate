// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.util.Log
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Route
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.route.NaviDirection
import app.idmate.mate.navi.charge.ChargeChain
import app.idmate.mate.navi.charge.ChargeCorridor
import app.idmate.mate.navi.charge.ChargeMatrix
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeRouting
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.charge.NaviCharge
import app.idmate.mate.navi.charge.NaviPace
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.route.NaviResume
import app.idmate.mate.navi.route.NaviServer
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.search.Places
import app.idmate.mate.navi.search.Preview
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.navi.vehicle.CarDataService
import app.idmate.mate.navi.vehicle.ChargeBuffer
import app.idmate.mate.navi.vehicle.ChargeHeights
import app.idmate.mate.navi.vehicle.ChargeWeather
import app.idmate.mate.navi.vehicle.EnergyModel
import app.idmate.mate.navi.vehicle.NaviRain
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

// Planning a trip on Mate Navi's screen (from MateNaviScreen, System E-061): routes and their charging stops, the
// preview's changes, going on with a kept trip.

/**
 * [c] with its charging stops (O182): none needed - as it is; needed - planned again over the chargers and timed on
 * the new route; the alternative cannot be kept over chargers and is left out then.
 */
internal suspend fun NaviScreenState.charged(c: NaviSession.Choice, car: EnergyModel.Car, from: Position, to: Position, via: List<Position>, onlyOne: Boolean = false,
                    fixed: List<Charger> = emptyList()): NaviSession.Choice? {
    // the index, IDmate's rain, the heights and the weather side by side, each with a limit (19.11.2026: "Bei langen Routen
    // ... dauert das über 30 Sekunden bis zu einer Minute ... bei schlechter Verbindung"): without an answer in time
    // the plan goes on without it, as it does without the server's heights or the weather
    // started apart from this plan (the screen's scope): a call that does not answer in time is left to finish on its
    // own and does not hold the plan up (the heights it brings are kept for the next plan of the same route)
    // Navi I-071: the map's speed limits along the route, beside the heights and the weather (no waiting longer than for them)
    val limitsAsked = scope.async(kotlinx.coroutines.Dispatchers.IO) { runCatching { NaviLimits.load(context, raw(c.route), c.route) }.getOrNull() }
    val (index, heights, weather) = run {
        val idx = scope.async(kotlinx.coroutines.Dispatchers.IO) { runCatching { ChargerIndex.get(context) } }
        val rain = scope.async(kotlinx.coroutines.Dispatchers.IO) { runCatching { NaviRain.refresh(context) } }
        // Navi L-029 step A: the heights of the route, once per route from the map server (the climb of each piece)
        val h = scope.async(kotlinx.coroutines.Dispatchers.IO) { runCatching {
            ChargeHeights.forLine(NaviServer.client(context), NaviServer.valhalla(context), raw(c.route)) { chargeLog("charging: ${c.kind} heights $it") } }.getOrNull() }
        // L-029 step G: wind, temperature and rain on the way at the time the car gets there (Open-Meteo)
        val w = scope.async(kotlinx.coroutines.Dispatchers.IO) { runCatching { ChargeWeather.along(raw(c.route)) { chargeLog("charging: ${c.kind} $it") } }.getOrNull() }
        val hs = kotlinx.coroutines.withTimeoutOrNull(HEIGHTS_WAIT_MS) { h.await() }
            .also { if (it == null && !h.isCompleted) chargeLog("charging: ${c.kind} heights not in ${HEIGHTS_WAIT_MS / 1000} s - planned flat") }
        val ws = kotlinx.coroutines.withTimeoutOrNull(WEATHER_WAIT_MS) { w.await() }
            .also { if (it == null && !w.isCompleted) chargeLog("charging: ${c.kind} weather not in ${WEATHER_WAIT_MS / 1000} s - planned without it") }
        kotlinx.coroutines.withTimeoutOrNull(RAIN_WAIT_MS) { rain.await() }
        if (NaviRain.active) chargeLog("charging: rain taken in (IDmate's raster and learned extra per grade)")
        Triple(idx.await().getOrThrow(), hs, ws)
    }
    val weatherNote = weather?.describe() ?: "no weather (planned as before)"
    if (heights != null) NaviKeep.heights = heights
    NaviKeep.weather = weather
    val planLimits = kotlinx.coroutines.withTimeoutOrNull(LIMITS_WAIT_MS) { limitsAsked.await() }
    chargeLog("charging: ${c.kind} speeds: " + (if (planLimits != null) "the map's limits along the route" else "the route's own (limits not in time)") +
        ", open motorway at " + (NaviPace.cruise(context)?.let { "%.0f km/h (learned)".format(java.util.Locale.ROOT, it) } ?: "the route's speed (not learned yet)"))
    // Navi L-056: once the speeds are chosen, the plan counts with them (a fresh walker along the line for each track)
    var advised: ChargeSpeed.Advice? = null
    fun tr(r: uniffi.ferrostar.Route) = ChargePlanner.track(r, car, heights = heights, weather = weather,
        speed = advised?.let { a -> planLimits?.let { l -> ChargeSpeed.legs(a.kmh, a.endsM, l.walker()) } }
            ?: NaviPace.along(planLimits?.walker(), NaviPace.cruise(context), emptyList()))
    val settings = net.prototux.aare.Settings(context)
    // home with a wallbox: the car may arrive with the driver's value for home (O205), it charges there anyway
    val home = Places.isHomeWithWallbox(Places.load(context), to.latitude, to.longitude)
    val rules = ChargePlanner.Rules.of(settings).let { if (home) it.copy(atDestination = settings.chargeMinAtHome.toDouble()) else it }
    if (home) chargeLog("charging: destination is home with a wallbox, at least ${settings.chargeMinAtHome} % there")
    // no buffer on the least level (Navi O-013, 19.11.2026: "Der Puffer fällt ganz weg. Das Modell soll ja selbstrechnend
    // sein"): the least level of the phone app holds as it is; the model's error is what the drive measures (ChargeRolling)
    // a note, not a fault: the word "error" in it made it an ERROR in the log's list of problems, at every route (21.11.2026)
    chargeLog("charging: ${c.kind} no buffer on the least level; the model's error of past stretches, for the record: " + ChargeBuffer.of(context).describe(),
        net.prototux.aare.DiagLog.Level.INFO)
    // O225: a stop of the driver's at a charger is a charging stop - charged there, never left out
    // [fixed]: charging stops kept from the plan before (on the part of the route a move left as it was) - kept like these
    val atOwn = via.filter { p -> !NaviKeep.noChargeAt(p) }.mapNotNull { p -> index.near(p, OWN_CHARGER_M, 0).minByOrNull { GeoMath.metres(it.at, p) } }
    // Navi L-064: a charger the driver set a level for stays a stop of the plan (it lies by this route) and is routed over
    val targeted = NaviKeep.chargeOverrides.value.map { it.first }.filter { ch ->
        (atOwn + fixed).none { GeoMath.metres(it.at, ch.at) < 60 } && NaviStops.offLineM(raw(c.route), ch.at) < TARGETED_OFF_M }
    val ownChargers = atOwn + fixed + targeted
    if (ownChargers.isNotEmpty()) chargeLog("charging: ${ownChargers.size} own stop(s) at a charger" + if (targeted.isNotEmpty()) ", ${targeted.size} with a level set by the driver" else "")
    val options = RouteOptions.of(settings)
    // Navi L-029 step E: the chain on the device, one request for the route over its chargers, at most three in all
    val routing = ChargeRouting<uniffi.ferrostar.Route>(
        route = { chargers -> (chargers + targeted).distinct().let { all -> session.planOne(c.kind, from, to, NaviStops.inOrder(raw(c.route), waypointsOver(via, all.map { it.at })), options,
            all.map { it.at }, like = raw(c.route)) } },
        trackOf = ::tr,
        matrix = { cands, track -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            ChargeMatrix.fetch(NaviServer.client(context), NaviServer.valhalla(context), cands, track) } })
    // an alternative is not planned over chargers as well (it stays grey) - unless it is the only route left
    val overStops = !(c.kind == NaviSession.Kind.ALT && !onlyOne)
    // Navi L-056 ("wie schnell ich fahren sollte, damit dieser Stopp Sinn macht"): the trip weighed at 120 … 160 km/h on
    // the open road, each with its own stops, then each stretch from stop to stop on its own - with the map's limits
    // only (without them the open road is not known)
    if (planLimits != null && overStops) {
        val t0 = System.nanoTime()
        advised = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching {
            ChargeSpeed.advise(trackAt = { fn -> ChargePlanner.track(c.route, car, heights = heights, weather = weather, speed = fn) },
                limitFor = { planLimits.walker() },
                plan = { t -> ChargeChain.plan(t, car, car.socPercent, index::near, rules, mandatory = ownChargers) },
                solve = { t, ch -> ChargeChain.solve(t, ChargeCorridor.candidates(t, { _, _, _ -> emptyList() }, rules, 0, ownChargers,
                    ch.filter { it !in ownChargers }), car, car.socPercent, rules) },
                // Navi L-058, L-059: the driver's own travel speed for today, else the travel style's speeds
                speeds = TravelSpeed.speeds(context).first, tieMin = TravelSpeed.speeds(context).second)
        }.onFailure { chargeLog("charging: ${c.kind} speed advice failed: ${it.message}") }.getOrNull() }
        chargeLog("charging: ${c.kind} speed advice " + (advised?.describe() ?: "none (too little open road, or no plan at the speeds weighed)") +
            " (%.0f ms)".format(java.util.Locale.ROOT, (System.nanoTime() - t0) / 1e6), net.prototux.aare.DiagLog.Level.INFO)
    }
    // Navi L-061: what each travel style comes to on this route (its rules and speeds, worked out on the tablet - no
    // request to the map server), for the choice in the preview; beside the routing
    val styleEstimates = if (!overStops) null else scope.async(kotlinx.coroutines.Dispatchers.Default) {
        TravelSpeed.Style.entries.associateWith { st -> runCatching {
            val r = ChargePlanner.Rules.of(settings, st).let { if (home) it.copy(atDestination = settings.chargeMinAtHome.toDouble()) else it }
            val a = planLimits?.let { lim -> ChargeSpeed.advise(trackAt = { fn -> ChargePlanner.track(c.route, car, heights = heights, weather = weather, speed = fn) },
                limitFor = { lim.walker() },
                plan = { t -> ChargeChain.plan(t, car, car.socPercent, index::near, r, mandatory = ownChargers) },
                solve = { t, ch -> ChargeChain.solve(t, ChargeCorridor.candidates(t, { _, _, _ -> emptyList() }, r, 0, ownChargers,
                    ch.filter { it !in ownChargers }), car, car.socPercent, r) },
                speeds = st.speeds, tieMin = st.tieMin) }
            val res = a?.plan ?: ChargeChain.plan(tr(c.route), car, car.socPercent, index::near, r, mandatory = ownChargers)
            (res.tripMinutes + res.links.size * ChargePlanner.stopExtraMinutes) to res.links.size
        }.getOrNull() }.filterValues { it != null }.mapValues { it.value!! }
    }
    val out = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        routing.plan(c.route, car, car.socPercent, index::near, rules, ownChargers, overStops)
    }
    val plan = out.plan
    // one line per plan (L-029 Diagnose): candidates, chain, arrivals, buffer, weather, requests, time on the device
    chargeLog(ChargeRouting.logLine(c.kind.name, out.route.distance / 1000, car.socPercent, out.plan, out, rules, weatherNote))
    tr(out.route).parts?.let { chargeLog("charging: ${c.kind} energy: $it") }
    out.notes.forEach { chargeLog("charging: ${c.kind} $it") }
    if (out.first.field.isNotEmpty()) chargeLog("charging: ${c.kind} candidates - ${out.first.field}")
    // a plan that does not reach the destination with its stops: every stop into the log (P-044)
    if (plan.arrivePercent < rules.atDestination - 0.5 && plan.stops.isNotEmpty())
        chargeLog("charging: ${c.kind} falls short - charged up to ${rules.chargeUpTo.toInt()} %, preferred: ${rules.preferred.ifEmpty { setOf("none") }.joinToString()}")
    // the speeds on the route as planned over its chargers (each stretch ends at a stop of the plan)
    val speed = advised?.along(plan.stops.map { it.atM }, out.route.distance)
    val styles = styleEstimates?.await().orEmpty()
    if (styles.isNotEmpty()) chargeLog("charging: ${c.kind} travel styles - " + styles.entries.joinToString { (st, v) ->
        "%s %.0f min, %d stop(s)".format(java.util.Locale.ROOT, st.name.lowercase(), v.first, v.second) })
    if (plan.stops.isEmpty()) return NaviSession.Choice(c.kind, c.route, plan, speed, styles)
    if (!overStops) return null
    return NaviSession.Choice(c.kind, out.route, plan, speed, styles)
}

/**
 * The trip began before its charging plan was done: from where the car is now over the planned chargers ([c]'s stops,
 * with the own stops still ahead), timed from the level now; guidance and the plan on the way go on with that route.
 * Without stops in the plan the route stays as it is.
 */
/**
 * The trip began on a route shown before its closures were known (L-095); now they are ([choices] planned round them):
 * when the guided route runs over a closed road and a way round exists, the trip goes that way from where the car is.
 */
internal fun NaviScreenState.roundClosuresNow(choices: List<NaviSession.Choice>) {
    val closed = session.closureLines
    val guided = session.route.value ?: return
    val onIt = NaviTraffic.onClosures(raw(guided), closed)
    if (closed.isEmpty() || onIt == 0.0) {
        net.prototux.aare.DiagLog.add("route: closures looked at after the start - the guided route runs over none", area = "NAVI"); return
    }
    val here = carAt ?: return
    val t = session.state.value.tripState as? TripState.Navigating ?: return
    val waypoints = t.remainingWaypoints.map { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) }
    if (waypoints.isEmpty()) return
    scope.launch {
        val alts = runCatching { session.routesFrom(here, waypoints, chargeStops.map { it.charger.at }) }.getOrNull().orEmpty()
        val free = alts.firstOrNull { NaviTraffic.onClosures(raw(it), closed) == 0.0 }
        net.prototux.aare.DiagLog.add("route: the guided route runs %.0f m over a closed road (found after the start); %d route(s) from here, %s"
            .format(java.util.Locale.ROOT, onIt, alts.size, if (free != null) "taking one round it" else "none round it - stays"), area = "NAVI")
        if (free == null || !guiding) return@launch
        // the charging stops timed again on the new way (Navi I-068: the plan was not drawn along)
        val now = CarDataService.car(context)
        if (now != null && chargeStops.isNotEmpty()) chargeStops = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ChargePlanner.replay(guidedTrack(free, now), now, now.socPercent, chargeStops.map { it.charger }, ChargePlanner.Rules.of(net.prototux.aare.Settings(context)))
        }.stops
        session.direction = raw(free)   // Navi L-068: round the closed road is the road kept from now on
        session.go(free, simulate = testDrive)
        startRolling(free)
        show(free); drawRoute(free); limits = null
        scope.launch { limits = NaviLimits.load(context, raw(free), free) }
    }
}

internal fun NaviScreenState.switchToPlan(c: NaviSession.Choice, car: EnergyModel.Car, to: Position) {
    val stops = c.charging?.stops.orEmpty()
    // Navi L-056: the speeds of the plan, by its stops
    NaviKeep.speedLegs.value = c.speed?.let { ChargeSpeed.Legs.of(it, stops) }
    NaviKeep.speedStep.value = null
    NaviKeep.speedLegs.value?.let { chargeLog("charging: speeds per stretch ${it.describe()}") }
    if (stops.isEmpty()) { chargeStops = emptyList(); chargeLog("charging: plan done while driving - no stops needed, the route stays"); return }
    val here = carAt ?: return
    scope.launch {
        val own = ownStops.map { it.first }
        val r = runCatching { session.planOne(c.kind, here, to, NaviStops.inOrder(raw(c.route), waypointsOver(own, stops.map { it.charger.at })), RouteOptions.of(net.prototux.aare.Settings(context)),
            stops.map { it.charger.at }) }
            .onFailure { chargeLog("charging: plan done while driving, but the route over its stops failed: ${it.message ?: it} - the plan on the way takes over") }
            .getOrNull() ?: return@launch
        if (!guiding) return@launch
        val now = CarDataService.car(context) ?: car
        // Navi I-075 (27.11.2026: "an der Ladestation vorbei navigiert … was dann, wenn ich mit 5 % auf der Autobahn stehen
        // bleibe?"): the stops of this plan are needed - the route goes over them, however much longer than the route
        // without them (I-067 kept that route and only showed the stops beside it); the plan itself weighed the detours
        val nowS = (session.state.value.tripState as? TripState.Navigating)?.progress?.durationRemaining
        if (nowS != null) chargeLog("charging: plan done while driving - the route over its stops %+.0f min against the route now"
            .format(java.util.Locale.ROOT, (r.steps.sumOf { it.duration } - nowS) / 60))
        val plan = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ChargePlanner.replay(guidedTrack(r, now), now, now.socPercent, stops.map { it.charger }, ChargePlanner.Rules.of(net.prototux.aare.Settings(context)))
        }
        chargeStops = plan.stops
        session.go(r, simulate = testDrive)
        startRolling(r)
        drawRoute(r)
        limits = null
        scope.launch { limits = NaviLimits.load(context, raw(r), r) }
        chargeLog("charging: plan done while driving - now over " + plan.stops.joinToString { NaviTripPlan.chargerName(it.charger) } +
            ", %.0f %% at the destination".format(plan.arrivePercent))
    }
}

/**
 * The charging plan of the route [kind] is done ([out]; null: an alternative that would need stops, dropped as before):
 * the route's option in the preview gets it - the chosen one shown anew, without moving the picture. A trip started on
 * that route before the plan was there goes on over the planned chargers from where the car is now ([switchToPlan]).
 */
internal fun NaviScreenState.chargePlanned(kind: NaviSession.Kind, out: NaviSession.Choice?, car: EnergyModel.Car, name: String,
                  own: List<Pair<Position, String>>, destination: String, to: Position) {
    if (startedPending == kind && guiding) {
        startedPending = null
        if (out != null) switchToPlan(out, car, to)
    }
    if (panel !is NaviStep.Preview) return
    val i = routeOptions.indexOfFirst { it.kind == kind }
    if (i < 0) return
    val wasChosen = i == chosen
    if (out == null) {
        routeOptions = routeOptions.filterIndexed { k, _ -> k != i }
        if (routeOptions.isEmpty()) return
        pick(if (wasChosen) 0 else if (chosen > i) chosen - 1 else chosen)
        return
    }
    val was = routeOptions[i].route
    routeOptions = routeOptions.toMutableList().also { it[i] = optionOf(out, car, name, own, destination) }
    // the route through the chargers is another one: its traffic asked anew
    if (routeOptions[i].route !== was) askDelay(routeOptions[i])
    if (wasChosen) pick(i) else pick(chosen)
}

/**
 * The traffic's delay on the route [o] asked and kept for its kind ([NaviScreenState.routeDelays]); asked again when the
 * route of that kind is replaced (its charging stops planned, a stop changed - Navi I-101: the minutes of the route
 * before stayed, or none came). An answer for a destination planned before is not taken.
 */
internal fun NaviScreenState.askDelay(o: RouteOption) {
    if (!trafficShown || offlineMap != null) return
    val gen = delayGen
    scope.launch {
        if (app.idmate.mate.navi.traffic.TomTomBudget.exhausted(context)) return@launch
        val line = raw(o.route)
        val inc = runCatching { NaviTraffic.incidentsAlong(context, line) }.getOrNull() ?: return@launch
        val flow = runCatching { NaviTraffic.flowAlong(context, line) }.getOrNull().orEmpty()
        val delayS = NaviTraffic.routeDelayS(inc, flow) { m -> freeMs(o.route, m) }
        // only for the route still shown for its kind
        if (delayGen != gen || routeOptions.none { it.route === o.route }) return@launch
        routeDelays[o.kind] = Math.round(delayS / 60).toInt()
        net.prototux.aare.DiagLog.add("route %s: %.0f min of traffic now (%d report(s), %d slow stretch(es) on the first km)".format(java.util.Locale.ROOT,
            o.kind, delayS / 60, inc.size, flow.size), area = "NAVI")
    }
}

/** From this many minutes of jam on the chosen route it is said at the start (Navi L-069). */
internal const val JAM_SAY_MIN = 5

internal fun NaviScreenState.choose(place: Places.Place, resumeOwn: List<Pair<Position, String>>? = null,
                                    /** Navi L-069 (b): the driver's choice to stay on the route through a closed road */
                                    through: Boolean = false) {
    throughClosure = through
    if (!through) detourKept = null
    detourAgain = null
    // Navi I-086: an own stop being replaced (held in the trip plan) - the place picked takes its place
    val replacing = replacingStop; replacingStop = null
    panel = NaviStep.Preview(place); preview = null; planned = null; planError = null; routeOptions = emptyList(); routeDelays.clear(); delayGen++
    detourNote = if (through) detourKept?.let { "$it · " + context.getString(net.prototux.aare.R.string.detour_through) } else null
    detourSay = null; NaviKeep.closureNotice.value = null
    // from where the car is now; a stop goes before the destination that is guided to
    val from = if (testDrive) (if (guiding) carAt ?: testFrom() else testFrom()) else carAt ?: run {
        // no position yet (no GPS fix from the car nor the phone): said, not planned from somewhere
        planError = context.getString(net.prototux.aare.R.string.mate_navi_no_position); null
    }
    if (from == null) { Log.i(TAG, "route: no position yet"); return }
    val stop = purpose == Purpose.STOP && target != null
    val to = if (stop) target!! else place
    // a stop joins the driver's own stops still ahead (O222: several stops - a new one replaced the last before)
    // an own stop counts as ahead while a waypoint within OWN_SNAP_M is left - Valhalla puts a stop off the road onto
    // the nearest one, so its waypoint can lie a few hundred metres off (17.11.: the first stop got lost)
    val ownAhead = if (stop) ownStops.filter { (p, _) -> (session.state.value.tripState as? TripState.Navigating)?.remainingWaypoints?.any { w ->
        GeoMath.metres(Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat), p) < OWN_SNAP_M } == true } else emptyList()
    val newOwn = resumeOwn ?: if (stop && replacing != null && ownAhead.any { GeoMath.metres(it.first, replacing) < 1.0 }) {
        val picked = Position(longitude = place.lon, latitude = place.lat) to place.name
        Log.i(TAG, "stop replaced: ${ownAhead.size} own stop(s) ahead")
        ownAhead.map { if (GeoMath.metres(it.first, replacing) < 1.0) picked else it }
    } else if (stop) {
        // the new stop where it lies along the guided route (17.11.: added last, the trip grew to 522 km)
        val all = ownAhead + (Position(longitude = place.lon, latitude = place.lat) to place.name)
        session.route.value?.let { g -> val order = NaviStops.inOrder(raw(g), all.map { it.first }); order.map { p -> all.first { it.first == p } } } ?: all
    } else emptyList()
    val via = newOwn.map { it.first }
    if (stop) Log.i(TAG, "stop added: ${ownStops.size} own before, ${ownAhead.size} still ahead, ${newOwn.size} now; waypoints left " +
        ((session.state.value.tripState as? TripState.Navigating)?.remainingWaypoints?.size ?: -1))
    pending = to
    pendingOwn = newOwn
    holdStart = false
    planFrom = Triple(from, Position(longitude = to.lon, latitude = to.lat), via)
    scope.launch {
        val askedAt = android.os.SystemClock.elapsedRealtime()
        val choices = runCatching {
            session.planChoices(from, Position(longitude = to.lon, latitude = to.lat), via, RouteOptions.of(net.prototux.aare.Settings(context)),
                // F2: around the closed roads (with the traffic shown and the net)
                closuresAlong = if (trafficShown && offlineMap == null && !through) ({ line -> NaviTraffic.closuresAlong(context, line) }) else null,
                // System L-095 (22.11.2026: "dass ich die Route sage und er dann locker 30 Sekunden braucht … dass er die
                // Route so schnell wie möglich anzeigt, damit man losfahren kann. Und dass man sieht, es tut sich was"):
                // Valhalla's routes on the map and in the panel at once; the closures and then the charging stops follow
                onFirst = { first -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    if (panel !is NaviStep.Preview || routeOptions.isNotEmpty()) return@withContext
                    val car0 = CarDataService.car(context)
                    val name0 = if (stop) "${place.name} → ${to.name}" else place.name
                    routeOptions = first.map { c -> optionOf(c, car0, name0, newOwn, to.name, pendingCharge = car0 != null) }
                    pick(0)
                    closuresPending = true
                    net.prototux.aare.DiagLog.add("route: shown after %.1f s, closures and charging stops still to come".format(java.util.Locale.ROOT,
                        (android.os.SystemClock.elapsedRealtime() - askedAt) / 1000.0), area = "NAVI")
                    val all0 = routeOptions.flatMap { raw(it.route) }
                    if (all0.isNotEmpty()) scope.launch { runCatching { camera.animateTo(org.maplibre.spatialk.geojson.BoundingBox(all0.minOf { it.longitude }, all0.minOf { it.latitude },
                        all0.maxOf { it.longitude }, all0.maxOf { it.latitude }), 0.0, 0.0, PaddingValues(start = 640.dp, top = 80.dp, end = 80.dp, bottom = 160.dp)) } }
                } })
        }.onFailure { e ->
                closuresPending = false
                Log.w(TAG, "route: $e")
                // said in words instead of planning for ever: token refused, server out of reach, or no way there;
                // routes already shown stay without it (the preview shows the error above them now, Navi I-052f)
                if (routeOptions.isEmpty()) planError = context.getString(when {
                    NaviServer.rejected.value -> net.prototux.aare.R.string.mate_navi_token_rejected
                    e is java.io.IOException || e.cause is java.io.IOException -> net.prototux.aare.R.string.mate_navi_route_offline
                    else -> net.prototux.aare.R.string.mate_navi_route_none
                })
            }.getOrNull() ?: return@launch
        closedLines = session.closureLines
        closuresPending = false
        session.detour?.let { d ->
            val more = d.moreMin >= app.idmate.mate.navi.route.NaviDetour.MORE_MIN
            detourNote = listOfNotNull(
                (if (d.road.isEmpty()) context.getString(net.prototux.aare.R.string.detour_closed) else context.getString(net.prototux.aare.R.string.detour_closed_road, d.road)) +
                    (if (d.cause.isEmpty()) "" else " (${d.cause})"),
                context.getString(net.prototux.aare.R.string.detour_around), if (more) context.getString(net.prototux.aare.R.string.detour_more, d.moreMin) else null).joinToString(" · ")
            val say = listOfNotNull(if (d.road.isEmpty()) context.getString(net.prototux.aare.R.string.detour_say) else context.getString(net.prototux.aare.R.string.detour_say_road, d.road),
                context.getString(net.prototux.aare.R.string.detour_say_around), if (more) context.getString(net.prototux.aare.R.string.detour_say_more, d.moreMin) else null).joinToString(" ")
            // (b): the closure's own words kept for the note of a route chosen through it; said again after a charging stop
            detourKept = (if (d.road.isEmpty()) context.getString(net.prototux.aare.R.string.detour_closed) else context.getString(net.prototux.aare.R.string.detour_closed_road, d.road)) +
                (if (d.cause.isEmpty()) "" else " (${d.cause})")
            detourAgain = say
            // Navi L-070: and as a card over the map
            NaviKeep.closureNotice.value = NaviKeep.ClosureNotice(
                if (d.road.isEmpty()) context.getString(net.prototux.aare.R.string.detour_popup_title) else context.getString(net.prototux.aare.R.string.detour_popup_title_road, d.road),
                listOfNotNull(d.cause.ifEmpty { null }, context.getString(net.prototux.aare.R.string.detour_around),
                    if (more) context.getString(net.prototux.aare.R.string.detour_more, d.moreMin) else null).joinToString(" · "))
            // the trip already runs (started before the closures were known): said now, else with the start
            if (panel !is NaviStep.Preview && guiding) speaker.warn(say) else detourSay = say
        }
        val car = CarDataService.car(context)
        val name = if (stop) "${place.name} → ${to.name}" else place.name
        val toPos = Position(longitude = to.lon, latitude = to.lat)
        // closed while planning: nothing to show any more - but a trip started before the closures were known goes round
        // them when its route runs over one (it was kept as it was and led into the closed road)
        if (panel !is NaviStep.Preview) {
            val round = startedBeforeClosures && guiding
            startedBeforeClosures = false
            // Navi I-068 ("Die Ladeplanung hat er in dem Moment auch nicht nachgezogen"): a trip started before its
            // charging plan was done still gets it - planned on the route round the closures, then from where the car is
            // over its stops (with the closures); before, the plan was dropped here and never came
            val pendingKind = startedPending
            if (pendingKind != null && guiding && car != null) {
                startedPending = null
                // Navi L-068/I-095: planned on the route being driven - the choice most like it, not just one of the same kind
                // (the final list may hold another road under that kind, or lack the kind)
                val drivenLine = session.route.value?.let { raw(it) }
                val c = (if (drivenLine == null) null else choices.maxByOrNull { NaviDirection.share(drivenLine, raw(it.route)) }
                    ?.takeIf { NaviDirection.share(drivenLine, raw(it.route)) >= 0.7 })
                    ?: choices.firstOrNull { it.kind == pendingKind } ?: choices.first()
                val out = runCatching { charged(c, car, from, toPos, via, onlyOne = true) }
                    .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; chargeLog("charging: plan failed for ${c.kind}, without charging stops: ${e.message ?: e}") }
                    .getOrNull()
                if (guiding && out?.charging?.stops?.isNotEmpty() == true) { switchToPlan(out, car, toPos); return@launch }
                chargeLog("charging: plan done while driving (after the closures) - no stops needed")
            }
            if (round) roundClosuresNow(choices)
            return@launch
        }
        // the routes at once (19.11.2026: "damit die Oberfläche schneller erscheint, damit man schneller losfahren kann"):
        // shown and startable as they come; the charging stops are planned behind them and fill in each route as its
        // plan is done (O182)
        val gen = ++planGen
        val shownFirst = routeOptions.isNotEmpty()
        val keep = chosen
        routeOptions = choices.map { c -> optionOf(c, car, name, newOwn, to.name, pendingCharge = car != null) }
        // the routes shown first stay chosen where the driver picked one; the closures may have changed them
        pick(if (shownFirst) keep.coerceIn(0, routeOptions.size - 1) else 0)
        net.prototux.aare.DiagLog.add("route: routes final after %.1f s (closures looked at)".format(java.util.Locale.ROOT,
            (android.os.SystemClock.elapsedRealtime() - askedAt) / 1000.0), area = "NAVI")
        // Navi L-068 (a) (04.12.2026: "Er soll die Route berechnen, er soll danach die Route berechnen mit Stau, diese beiden
        // Alternativrouten quasi vergleichen, damit ich wählen kann, welche von diesen Routen ist jetzt die schnellere"):
        // each route with the traffic's delay on it now - the reports along the whole way, the flow on the first km - as
        // the arrival counts it while driving; shown in the choice and counted into its time
        routeOptions.forEach { askDelay(it) }
        Log.i(TAG, "routes to choose: " + routeOptions.joinToString { "%s %.1f km %.0f min".format(it.kind, it.preview.km, it.preview.minutes) } +
            (if (car != null) " - charging stops planned behind them" else ""))
        // all routes in the picture beside the panel
        val all = routeOptions.flatMap { raw(it.route) }
        val b = org.maplibre.spatialk.geojson.BoundingBox(all.minOf { it.longitude }, all.minOf { it.latitude }, all.maxOf { it.longitude }, all.maxOf { it.latitude })
        scope.launch { camera.animateTo(b, 0.0, 0.0, PaddingValues(start = 640.dp, top = 80.dp, end = 80.dp, bottom = 160.dp)) }
        if (car == null) { chargeLog("charging: no car profile or no battery level - no charging planned"); return@launch }
        val began = android.os.SystemClock.elapsedRealtime()
        // with the car's profile each route is planned over chargers where the battery would not reach (O182), all side by
        // side; each on its own (Navi I-003): a failure in one took the charging stops of all of them away
        val done = kotlinx.coroutines.coroutineScope { choices.map { c -> async {
            val out = runCatching { charged(c, car, from, toPos, via, onlyOne = choices.size == 1) }
                .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; Log.w(TAG, "charging plan failed for ${c.kind}", e); chargeLog("charging: plan failed for ${c.kind}, without charging stops: ${e.message ?: e}") }
                .getOrElse { c }
            if (planGen == gen) chargePlanned(c.kind, out, car, name, newOwn, to.name, toPos)
            out
        } }.map { it.await() } }
        chargeLog("charging: from %.0f %% (%s), stops %s, planned in %.1f s".format(car.socPercent, if (CarDataService.debugSoc != null) "test" else "IDmate",
            done.joinToString { it?.charging?.stops?.size?.toString() ?: "-" }, (android.os.SystemClock.elapsedRealtime() - began) / 1000.0))
    }
}

/**
 * The chosen route planned over [chargers] (in any order; put along the route here) instead of its stops - another
 * charger for a stop (F3), a stop taken out or in again (L-035): planned again over the own stops and these chargers,
 * timed anew, the preview's figures and list updated in place. [removed] what the driver took out, kept to take in again.
 */
internal fun NaviScreenState.setChargers(chargers0: List<Charger>, removed: List<Charger>, what: String) {
    val o = routeOptions.getOrNull(chosen) ?: return
    planGen++          // a plan still in the works would undo the driver's change
    val (from, to, via) = planFrom ?: return
    val car = CarDataService.car(context) ?: return
    holdStart = true
    val line = raw(o.route)
    val chargers = NaviStops.inOrder(line, chargers0.map { it.at }).map { p -> chargers0.first { it.at == p } }
    scope.launch {
        val r = runCatching { session.planOne(o.kind, from, to, NaviStops.inOrder(line, waypointsOver(via, chargers.map { it.at })), RouteOptions.of(net.prototux.aare.Settings(context)), like = line) }
            .onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "charging: $what: $e")
                // said, and the countdown goes on with the plan as it was (Navi I-052f)
                planError = context.getString(net.prototux.aare.R.string.mate_navi_stops_change_failed); holdStart = false
            }.getOrNull() ?: return@launch
        val rules = ChargePlanner.Rules.of(net.prototux.aare.Settings(context))
        val plan = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ChargePlanner.replay(ChargePlanner.track(r, car, heights = NaviKeep.heights, weather = NaviKeep.weather), car, car.socPercent, chargers, rules)
        }
        val wh = NaviCharge.energyWh(r.steps, null, car)
        val prev = o.preview
        val speed = prev.speed?.along(plan.stops.map { it.atM }, r.distance)
        val updated = RouteOption(o.kind, r, Preview(prev.name, r.distance / 1000, NaviWayTime.wholeS(r) / 60.0 + plan.stayMinutes,
            wh / 1000, plan.arrivePercent, plan.arrivePercent < rules.atDestination, plan.stops,
            NaviTripPlan.legSpeeds(planRows(r, pendingOwn, plan.stops, pending?.name.orEmpty(), plan.arrivePercent, session.viasOf(r), car), speed?.kmh), removed, speed = speed,
            styles = prev.styles))
        if (panel !is NaviStep.Preview) return@launch
        planError = null
        routeOptions = routeOptions.toMutableList().also { it[chosen] = updated }
        askDelay(updated)
        pick(chosen)
        chargeLog("charging: $what: " + plan.stops.joinToString { "%s %d kW %.0f%%->%.0f%% %.0f min".format(it.charger.network ?: "other", it.charger.kw, it.arrivePercent, it.leavePercent, it.chargeMinutes) }
            .ifEmpty { "no stops" } + ", %.0f %% at the destination".format(plan.arrivePercent))
    }
}

internal fun NaviScreenState.replaceStop(old: Charger, charger: Charger) {
    val o = routeOptions.getOrNull(chosen) ?: return
    setChargers(o.preview.stops.map { if (it.charger === old) charger else it.charger }, o.preview.removed,
        "stop over ${charger.network ?: "other"} ${charger.kw} kW instead")
}
internal fun NaviScreenState.removeStop(c: Charger) {
    val o = routeOptions.getOrNull(chosen) ?: return
    // Navi I-089: a charging stop that is one of the driver's own stops goes with it - planned anew without the stop
    val at = pendingOwn.filter { GeoMath.metres(it.first, c.at) < NaviTripPlan.OWN_AT_CHARGER_M }
    if (at.isNotEmpty()) { pending?.let { dest -> chargeLog("charging: own stop at the charger taken out by the driver"); choose(dest, pendingOwn - at.toSet()) }; return }
    setChargers(o.preview.stops.map { it.charger }.filter { it !== c }, o.preview.removed + c, "stop taken out by the driver")
}
internal fun NaviScreenState.restoreStop(c: Charger) {
    val o = routeOptions.getOrNull(chosen) ?: return
    setChargers(o.preview.stops.map { it.charger } + c, o.preview.removed.filter { it !== c }, "stop taken in again by the driver")
}
internal fun NaviScreenState.removeAllStops() {
    val o = routeOptions.getOrNull(chosen) ?: return
    // Navi I-089: the driver's own stops at chargers stay as stops, without charging
    pendingOwn.filter { (p, _) -> o.preview.stops.any { GeoMath.metres(it.charger.at, p) < NaviTripPlan.OWN_AT_CHARGER_M } }.forEach { (p, _) -> NaviKeep.noChargeHere(p) }
    setChargers(emptyList(), o.preview.removed + o.preview.stops.map { it.charger }, "all stops taken out by the driver")
}

/**
 * Own stops and destination in a new order from the preview's list ([order], the destination last; L-035, 19.11.2026:
 * "dass dann das Zwischenziel zum Endziel wird ... dass er bei solchen Änderungen quasi nicht immer die komplette Route
 * neu berechnen muss ... wenn ich am Ende der Route etwas verschiebe, dann ändert sich ja die erste Ladestation nicht").
 * The route up to the last place that stayed where it was is the same: its charging stops are kept as they are, the
 * chosen route is planned once over them and the stops in the new order, and charging stops are planned only where
 * the rest needs them. The other routes of the preview (eco, alternative) were for the old order and go.
 */
internal fun NaviScreenState.reorderStops(order: List<Pair<Position, String>>) {
    val o = routeOptions.getOrNull(chosen) ?: return
    val (from, _, _) = planFrom ?: return
    if (order.isEmpty()) return
    val rows = o.preview.plan
    val places = rows.filter { (it.kind == NaviTripPlan.Kind.OWN || it.kind == NaviTripPlan.Kind.DESTINATION) && it.at != null }
    val k = order.indices.firstOrNull { places.getOrNull(it)?.at != order[it].first } ?: return
    // the route as it was up to the place before the first one moved: its waypoints (own stops and chargers) kept
    val keepTo = if (k == 0) -1 else rows.indexOf(places[k - 1])
    // an own stop without its place is left out (rows elsewhere check "at != null" too; it.at!! below took Mate down)
    val keptRows = rows.take(keepTo + 1).filter { (it.kind == NaviTripPlan.Kind.OWN && it.at != null) || (it.kind == NaviTripPlan.Kind.CHARGE && it.charger != null) }
    val kept = keptRows.mapNotNull { it.charger }
    val newDest = order.last(); val newOwn = order.dropLast(1)
    val to = Places.Place("map", "", newDest.second, "", newDest.first.latitude, newDest.first.longitude)
    val car = CarDataService.car(context)
    Log.i(TAG, "stops reordered in the preview: ${order.size} place(s), the first ${k} as before, ${kept.size} charging stop(s) kept")
    if (car == null) { purpose = Purpose.NEW; choose(to, newOwn); return }
    pending = to; pendingOwn = newOwn; holdStart = true; planGen++
    planFrom = Triple(from, newDest.first, newOwn.map { it.first })
    val via = keptRows.mapNotNull { it.charger?.at ?: it.at } + newOwn.drop(keptRows.count { it.kind == NaviTripPlan.Kind.OWN }).map { it.first }
    preview = null
    scope.launch {
        val r = runCatching { session.planOne(o.kind, from, newDest.first, via, RouteOptions.of(net.prototux.aare.Settings(context))) }
            .onFailure { e -> Log.w(TAG, "route: reorder: $e"); planError = context.getString(net.prototux.aare.R.string.mate_navi_route_none) }
            .getOrNull() ?: return@launch
        val c = runCatching { charged(NaviSession.Choice(o.kind, r), car, from, newDest.first, newOwn.map { it.first }, onlyOne = true, fixed = kept) }
            .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; chargeLog("charging: plan failed after the reorder: ${e.message ?: e}") }
            .getOrNull() ?: NaviSession.Choice(o.kind, r)
        if (panel !is NaviStep.Preview) return@launch
        routeOptions = listOf(optionOf(c, car, newDest.second, newOwn, newDest.second))
        pick(0)
        chargeLog("charging: reordered, ${kept.size} stop(s) kept from before, now " +
            (c.charging?.stops?.joinToString { NaviTripPlan.chargerName(it.charger) }?.ifEmpty { null } ?: "no stops"))
    }
}
/** The device's own plan again (L-035 "Ladestopps neu berechnen"): the trip planned afresh with the own stops as they are. */
internal fun NaviScreenState.recalcStops(order: List<Pair<Position, String>> = pendingOwn) {
    val to = pending ?: return
    chargeLog("charging: planned anew by the driver (${order.size} own stop(s))")
    purpose = Purpose.NEW; choose(to, order)
}

/**
 * Navi L-055 (27.11.2026: "wenn die Route einfach fortgeführt werden kann und er nicht eine neue Route und Berechnung
 * berechnet, sondern einfach weiß: okay, es geht weiter … Problem ist natürlich jetzt unser App-Update"): the trip kept
 * goes on as it was - over the same charging stops still ahead (the one the car stands at is done), one request for the
 * way from here, the stops timed from the level now; no preview, no new charging plan. Without the way: as before.
 */
internal fun NaviScreenState.continueTrip(r: NaviResume.Saved) {
    val from = carAt ?: return
    val to = Position(longitude = r.place.lon, latitude = r.place.lat)
    val kind = r.kind?.let { k -> runCatching { NaviSession.Kind.valueOf(k) }.getOrNull() } ?: NaviSession.Kind.FAST
    val stops = r.stopsAhead(from)
    scope.launch {
        val via = NaviStops.inOrder(r.line.ifEmpty { listOf(from, to) }, waypointsOver(r.own.map { it.first }, stops.map { it.charger.at }))
        // Navi I-082: the way on kept at this charging stop - there at once, no request (the server's answer can wait
        // at a charger with poor reception); asked anew only when the car stands elsewhere or the plan changed
        val way = NaviResume.loadWay(context)?.takeIf { it.usableAt(from) && it.over(stops) }
        val kept = way?.let { w -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { session.routeOf(w.bytes, w.vias) } }
        if (kept != null) net.prototux.aare.DiagLog.add("navigation: going on over the way kept at the charging stop (%d min old) - no request".format(
            java.util.Locale.ROOT, (System.currentTimeMillis() - way.atMillis) / 60_000), area = "NAVI")
        val route = kept ?: runCatching { session.planOne(kind, from, to, via, RouteOptions.of(net.prototux.aare.Settings(context)), stops.map { it.charger.at },
            like = r.line.takeIf { it.size > 2 }) }
            .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }.getOrNull()
        if (guiding) return@launch
        if (route == null) {
            net.prototux.aare.DiagLog.add("navigation: going on over the kept stops failed - planned anew from here", area = "NAVI")
            purpose = Purpose.NEW; choose(r.place, r.own); return@launch
        }
        val car = CarDataService.car(context)
        val plan = if (car != null && stops.isNotEmpty()) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ChargePlanner.replay(guidedTrack(route, car), car, car.socPercent, stops.map { it.charger }, ChargePlanner.Rules.of(net.prototux.aare.Settings(context)))
        } else null
        pending = r.place; pendingOwn = r.own; tripKind = kind
        resumedSpeeds = r.speeds
        planned = route
        routeOptions = emptyList()
        preview = optionOf(NaviSession.Choice(kind, route, plan), car, r.place.name, r.own, r.place.name).preview
        // Navi I-073 ("die Abbiegehinweise kommen, aber die Routenmarkierung fehlt"): the line on the map as a preview
        // would have drawn it (pick) - going on skips the preview
        show(route)
        net.prototux.aare.DiagLog.add("navigation: the trip goes on as it was - %d charging stop(s) kept (%d done), %d own stop(s), %.1f km; one request, no new plan".format(
            java.util.Locale.ROOT, stops.size, r.stops.size - stops.size, r.own.size, route.distance / 1000), area = "NAVI")
        start()
        // Navi I-082: the car stands at a charging stop of the trip (it came back on there) - the stop counts as reached,
        // so the charge target is worked out live on the way on and the way is kept again while it stands
        r.stops.filter { s -> stops.none { it === s } }.minByOrNull { GeoMath.metres(it.charger.at, from) }
            ?.takeIf { GeoMath.metres(it.charger.at, from) <= NaviResume.AT_STOP_M }?.let { s ->
                NaviKeep.visited += s.charger
                NaviKeep.stoppedAt.value = s; NaviKeep.atCharger.value = s
                NaviKeep.keptTarget.value?.let { (tg, _) -> NaviKeep.keptTarget.value = tg to s }
            }
    }
}
