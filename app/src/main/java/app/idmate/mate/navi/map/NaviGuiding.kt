// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Route
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargeChain
import app.idmate.mate.navi.charge.ChargeCorridor
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.takeFasterNow
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.planOne
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.route.optionsReplanNeeded
import app.idmate.mate.navi.route.Preview
import app.idmate.mate.navi.vehicle.CarDataService
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

// Changes to the trip on the way (from MateNaviScreen, System E-061): stops taken out or moved, levels and travel
// speeds set by the driver, a faster route taken.

/**
 * A charging stop taken out during the trip, [c] null: all (19.11.2026: "Im Reiseplan der Navi-App möchte ich
 * Ladestationen entfernen, damit ich auch ohne festgelegte Ladestops reisen kann ... nur bei einzelnen Schichten, wo es
 * mir wirklich um die Restkilometerreichweite geht"). The route from here over the own stops and the chargers left; the
 * plan on the way adds or moves no stop for the rest of this trip - the tile shows what the battery holds.
 */
/**
 * The route from here over [keep] (and the own stops ahead but [without]: they go from the trip once the new route is
 * in), the stops taken out on the way ([why] for the log). [byDriver] false (Navi L-077: a stop driven past, dropped by
 * Mate): the plan on the way is not silenced; [then] once the new route is in.
 */
internal fun NaviScreenState.routeOver(keep: List<ChargePlanner.Stop>, why: String, byDriver: Boolean = true,
                                       without: Set<Pair<Position, String>> = emptySet(), then: (() -> Unit)? = null) {
    val r = guided ?: return
    val t = session.state.value.tripState as? TripState.Navigating ?: return
    if (byDriver) NaviKeep.noNewStops = true
    chargeLog("charging: $why")
    val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
    val end = t.remainingWaypoints.lastOrNull()?.let { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) } ?: return
    val ownAhead = (ownStops - without).map { it.first }.filter { p -> t.remainingWaypoints.any { w ->
        GeoMath.metres(Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat), p) < OWN_SNAP_M } }
    // only the stops still among the waypoints ahead (one passed is not driven back to)
    val keepAhead = keep.filter { s -> s.charger !in NaviKeep.visited && t.remainingWaypoints.any { w ->
        GeoMath.metres(Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat), s.charger.at) < NaviStops.STOP_MATCH_M } }
    val via = NaviStops.inOrder(raw(r), waypointsOver(ownAhead, keepAhead.map { it.charger.at }))
    scope.launch {
        val nr = runCatching { session.planOne(NaviSession.Kind.FAST, here, end, via, RouteOptions.of(net.prototux.aare.Settings(context)), keepAhead.map { it.charger.at }) }
            .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }.getOrNull()
        if (nr == null) { chargeLog("charging: the route without the stop was refused - it stays as it was"); if (byDriver) NaviKeep.noNewStops = false; return@launch }
        if (!guiding) return@launch     // Navi I-090: ended while the route was asked for
        chargeStops = keep
        // the own stops left out go now that the route without them is in (refused: the route and the list stay as they were)
        if (without.isNotEmpty()) ownStops = ownStops - without
        session.go(nr, simulate = testDrive)
        drawRoute(nr); limits = null
        scope.launch { limits = NaviLimits.load(context, raw(nr), nr) }
        startRolling(nr)
        chargeCheck = null; chargeCheckLeft = null
        chargeLog("charging: new route %.1f km without the stop(s) taken out".format(java.util.Locale.ROOT, nr.distance / 1000))
        then?.invoke()
    }
}

internal fun NaviScreenState.dropCharging(c: Charger?) {
    val keep = if (c == null) emptyList() else chargeStops.filter { it.charger !== c }
    // Navi I-089 ("dann lade halt nicht mehr bei IONITY - jetzt behält er IONITY aber als Zwischenziel drin"): a charging
    // stop that is one of the driver's own stops goes with it; all stops out: the own stops stay, without charging
    // (the own stop goes once the route without it is in, Navi L-077)
    val at = if (c == null) emptyList() else ownStops.filter { GeoMath.metres(it.first, c.at) < NaviTripPlan.OWN_AT_CHARGER_M }
    if (at.isNotEmpty()) chargeLog("charging: the own stop at it goes with it (${at.size})")
    if (c == null) ownStops.filter { (p, _) -> chargeStops.any { GeoMath.metres(it.charger.at, p) < NaviTripPlan.OWN_AT_CHARGER_M } }
        .forEach { (p, _) -> NaviKeep.noChargeHere(p) }
    routeOver(keep, (if (c == null) "all stops taken out by the driver" else "stop taken out by the driver: " + NaviTripPlan.chargerName(c)) +
        " - on with ${keep.size} stop(s), no new ones on the way", without = at.toSet())
}

/**
 * Navi L-064 (29.11.2026: "hier würde ich gerne bis 80 % laden oder weiter … für meine Montagewoche vorratsladen"): the
 * level to leave a charging stop with, set once for this trip ([percent] null: as planned). The stops ahead get their
 * levels anew from here with it; one no longer needed after it (nothing left to charge) is taken out of the route.
 */
internal fun NaviScreenState.setStopLevel(ch: Charger, percent: Double?) {
    NaviKeep.setChargeTarget(ch, percent)
    chargeLog("charging: level at ${NaviTripPlan.chargerName(ch)} set by the driver: " + (percent?.let { "%.0f %%".format(java.util.Locale.ROOT, it) } ?: "as planned"))
    val g = guided ?: return
    val t = session.state.value.tripState as? TripState.Navigating ?: return
    val car = CarDataService.car(context) ?: return
    val driven = g.distance - t.progress.distanceRemaining
    val here = NaviKeep.stoppedAt.value
    val ahead = chargeStops.filter { it.atM > driven + 200 && it !== here }.sortedBy { it.atM }
    if (ahead.isEmpty()) return    // the stop the car stands at: its charge target follows by itself (chargeTargetNow)
    scope.launch {
        val rules = ChargePlanner.Rules.of(net.prototux.aare.Settings(context))
        val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching {
            val tr = guidedTrack(g, car)
            val from = tr.metres.indexOfFirst { it >= driven }.coerceAtLeast(0)
            ChargeChain.solve(tr, ChargeCorridor.candidates(tr, { _, _, _ -> emptyList() }, rules, from, ahead.map { it.charger }), car, car.socPercent, rules, from)
        }.onFailure { chargeLog("charging: the levels ahead could not be worked out anew: ${it.message}") }.getOrNull() } ?: return@launch
        if (!guiding || session.route.value !== g) return@launch
        val anew = res.stops()
        val behind = chargeStops.filter { s -> anew.none { it.charger === s.charger } && ahead.none { it === s } }
        val atOwn = ownStops.mapNotNull { (p, _) -> ChargerIndex.get(context).near(p, OWN_CHARGER_M, 0).minByOrNull { GeoMath.metres(it.at, p) } }
        val needless = anew.filter { s -> s.leavePercent - s.arrivePercent < 0.5 && NaviKeep.chargeTargetFor(s.charger) == null &&
            atOwn.none { GeoMath.metres(it.at, s.charger.at) < 60 } }
        chargeLog("charging: levels ahead anew - " + anew.joinToString { "%s %.0f->%.0f %%".format(java.util.Locale.ROOT, NaviTripPlan.chargerName(it.charger), it.arrivePercent, it.leavePercent) } +
            if (needless.isNotEmpty()) "; ${needless.size} stop(s) no longer needed" else "")
        val all = (behind + anew).sortedBy { it.atM }
        if (needless.isEmpty()) {
            chargeStops = all
            // the route partly driven stays: its plan on the way starts where the car is now (Navi L-077)
            val drivenNow = (session.state.value.tripState as? TripState.Navigating)?.let { g.distance - it.progress.distanceRemaining } ?: driven
            startRolling(g, fromM = drivenNow); saveTrip()
        } else routeOver(all.filter { s -> needless.none { it === s } }, "${needless.size} stop(s) no longer needed after the level set by the driver")
    }
}

/**
 * System L-092: other chargers for one stop of the running trip - the chosen networks near it (25 km before to 10 km
 * after), still reachable: the level on arrival there, counted from the car's level now and what the way to the stop
 * takes per km, at least the driver's least level at a charger ([ChargePlanner.Rules.atCharger]); none behind the car.
 */
internal fun NaviScreenState.guidedOptions(ch: Charger): List<NaviTripPlan.Option> {
    val r = guided ?: return emptyList()
    val t = session.state.value.tripState as? TripState.Navigating ?: return emptyList()
    val car = CarDataService.car(context) ?: return emptyList()
    val stop = chargeStops.firstOrNull { it.charger === ch } ?: return emptyList()
    val driven = r.distance - t.progress.distanceRemaining
    val atM = NaviKeep.rolling?.takeIf { NaviKeep.rollingRoute === r }?.alongM(ch) ?: stop.atM
    val here = ChargePlanner.Stop(ch, atM, stop.arrivePercent, stop.leavePercent, stop.chargeMinutes)
    val perKm = ((car.socPercent - stop.arrivePercent) / ((atM - driven) / 1000).coerceAtLeast(1.0)).coerceIn(0.05, 0.6)
    val rules = ChargePlanner.Rules.of(net.prototux.aare.Settings(context))
    return ChargePlanner.alternatives(guidedTrack(r, car), here, chargeStops.map { it.charger }, ChargerIndex.get(context)::near, rules, max = 60)
        .filter { atM + it.shiftM > driven + 1_000 }
        .map { a -> NaviTripPlan.Option(a.charger, a.shiftM, stop.arrivePercent - a.shiftM / 1000 * perKm) }
        .filter { (it.arrivePercent ?: 100.0) >= rules.atCharger }
}

/** System L-092: one stop of the running trip at another charger - the other stops stay, the route goes over the new one. */
internal fun NaviScreenState.swapGuided(old: Charger, charger: Charger) {
    val r = guided ?: return
    val t = session.state.value.tripState as? TripState.Navigating ?: return
    val keep = chargeStops.map { s -> if (s.charger === old) ChargePlanner.Stop(charger, s.atM, s.arrivePercent, s.leavePercent, s.chargeMinutes, s.overLimit) else s }
    chargeLog("charging: stop moved by the driver: ${NaviTripPlan.chargerName(old)} -> ${NaviTripPlan.chargerName(charger)} - the other stops stay")
    val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
    val end = t.remainingWaypoints.lastOrNull()?.let { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) } ?: return
    val ownAhead = ownStops.map { it.first }.filter { p -> t.remainingWaypoints.any { w ->
        GeoMath.metres(Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat), p) < OWN_SNAP_M } }
    val via = NaviStops.inOrder(raw(r), waypointsOver(ownAhead, keep.map { it.charger.at }))
    scope.launch {
        val nr = runCatching { session.planOne(NaviSession.Kind.FAST, here, end, via, RouteOptions.of(net.prototux.aare.Settings(context)), keep.map { it.charger.at }) }
            .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }.getOrNull()
        if (nr == null) { chargeLog("charging: the route over the other charger was refused - it stays as it was"); return@launch }
        if (!guiding) return@launch     // Navi I-090: ended while the route was asked for
        chargeStops = keep
        session.go(nr, simulate = testDrive)
        drawRoute(nr); limits = null
        scope.launch { limits = NaviLimits.load(context, raw(nr), nr) }
        startRolling(nr)
        chargeCheck = null; chargeCheckLeft = null
        chargeLog("charging: new route %.1f km over %s".format(java.util.Locale.ROOT, nr.distance / 1000, NaviTripPlan.chargerName(charger)))
    }
}

// Navi L-056 step 2 ("ich bin in Potsdam … den nächsten Abschnitt kannst du ein bisschen schneller fahren, weil du nur
// 10 Minuten laden musst … nicht immer gleich neu berechnen"): driven away from a charging stop, and only then - the
// stretches still ahead weighed anew from the level now, the stops kept; said when the next stretch's speed changed
/**
 * The speeds of the stretches still ahead weighed anew from the level now, the stops kept ([skip]: the stop just left);
 * said when the next stretch's speed changed. Navi L-056 step 2, and L-058 when Automatik is chosen again.
 */
internal suspend fun NaviScreenState.reweighAhead(skip: Charger?, why: String) {
    val legs = NaviKeep.speedLegs.value ?: TravelSpeed.legs(130, chargeStops)
    val g = guided ?: return
    if (testDrive) return
    val t = session.state.value.tripState as? TripState.Navigating ?: return
    val car = CarDataService.car(context) ?: return
    val lim = NaviKeep.limits.value?.takeIf { it.of(g) }
        ?: run { chargeLog("charging: $why - speeds ahead kept (the map's limits not there)"); return }
    val driven = g.distance - t.progress.distanceRemaining
    val ahead = chargeStops.filter { it.atM > driven + 500 && (skip == null || GeoMath.metres(it.charger.at, skip.at) > 150) }.sortedBy { it.atM }
    val before = legs.of(ahead)
    val rules = ChargePlanner.Rules.of(net.prototux.aare.Settings(context))
    val t0 = System.nanoTime()
    val got = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching {
        val trackAt = { fn: ((Double, Position, Double) -> Double)? -> ChargePlanner.track(g, car, heights = NaviKeep.heights, weather = NaviKeep.weather, speed = fn) }
        val from = trackAt(null).metres.indexOfFirst { it >= driven }.coerceAtLeast(0)
        val (speeds, tie) = TravelSpeed.speeds(context)
        ChargeSpeed.perStretch(trackAt, { lim.walker() }, { tr -> ChargeChain.solve(tr, ChargeCorridor.candidates(tr, { _, _, _ -> emptyList() }, rules, from,
            ahead.map { it.charger }), car, car.socPercent, rules, from) }, ahead.map { it.atM } + g.distance,
            before.map { v -> v.coerceIn(speeds.first(), speeds.last()) }, speeds = speeds, tieMin = tie)
    }.onFailure { chargeLog("charging: $why - speeds ahead not weighed anew: ${it.message}") }.getOrNull() } ?: return
    val (kmh, plan) = got
    if (!guiding || session.route.value !== g) return
    NaviKeep.speedLegs.value = ChargeSpeed.Legs(legs.toCharger.filter { (p, _) -> ahead.none { GeoMath.metres(it.charger.at, p) < 150 } } +
        ahead.mapIndexed { i, st -> st.charger.at to kmh[i] }, kmh.last())
    NaviKeep.speedStep.value = null
    chargeLog("charging: $why at %.0f %% - speeds ahead %s km/h (were %s), %.0f min to the destination (%.0f ms)".format(java.util.Locale.ROOT,
        car.socPercent, kmh.joinToString("/"), before.joinToString("/"), plan.tripMinutes, (System.nanoTime() - t0) / 1e6))
    saveTrip()
    if (kmh.first() != before.first()) speaker.warn(context.getString(
        if (ahead.isEmpty()) net.prototux.aare.R.string.mate_navi_speed_end_say else net.prototux.aare.R.string.mate_navi_speed_next_say, kmh.first()))
}

/** Navi L-027: the sign at the place asked about is [kmh]; shown from there on at once. */
internal fun NaviScreenState.pickSign(kmh: Int) {
    val p = signPlace ?: return
    signPlace = null
    app.idmate.mate.navi.guide.SignFixes.choose(context, p, kmh)
    limits = limits?.corrected(app.idmate.mate.navi.guide.SignFixes.list(context))
    // no position in the log
    net.prototux.aare.DiagLog.add("speed limit: the driver says $kmh where the map says ${p.onMap} (-1 none, 0 unknown)", area = "NAVI")
}

internal fun NaviScreenState.pickSpeed(v: Int?) {
    TravelSpeed.set(context, v)
    changeTrip { it.withoutPace() }  // Navi L-082: the driver's own choice goes before the one a trip from IDmate brought
    styleNow = TravelSpeed.style(context, trip = rulesShown)
    speedChooser = false
    chargeLog("charging: travel speed for today " + (v?.let { "$it km/h" } ?: "automatic (the quickest arrival)") + " - chosen by the driver")
    if (panel is NaviStep.Preview) refreshPreviewPace()
    else if (guiding) {
        if (v != null) { NaviKeep.speedLegs.value = TravelSpeed.legs(v, chargeStops); NaviKeep.speedStep.value = null; saveTrip() }
        else scope.launch { reweighAhead(null, "automatic travel speed again") }
    }
}

internal fun NaviScreenState.pickStyle(st: TravelSpeed.Style) {
    TravelSpeed.setStyle(context, st)
    changeTrip { it.withoutPace() }
    styleNow = st
    speedChooser = false
    chargeLog("charging: travel style for today ${st.name.lowercase()} (${st.speeds.joinToString("/")} km/h) - chosen by the driver")
    if (panel is NaviStep.Preview) refreshPreviewPace()
    else if (guiding) {
        if (st.speeds.size == 1) { NaviKeep.speedLegs.value = TravelSpeed.legs(st.speeds.first(), chargeStops); NaviKeep.speedStep.value = null; saveTrip() }
        else scope.launch { reweighAhead(null, "travel style ${st.name.lowercase()}") }
    }
}

internal fun NaviScreenState.takeFaster(o: app.idmate.mate.navi.guide.NaviFaster.Offer, why: String) {
    val r = o.route
    closeFasterLook()
    // the session's part with the keeper (Navi L-080: it takes an offer by itself too, shown or not)
    if (!NaviKeep.takeFasterNow(session, o, why)) return
    drawRoute(r); limits = null
    scope.launch { limits = NaviLimits.load(context, raw(r), r) }
}

/**
 * System L-147 V2 / Navi I-111 (06.12.2026, review of the operation: the route options changed while guiding led nowhere -
 * "die laufende Route wird nicht neu berechnet"): route options the driver changed while guiding take effect at once. Only
 * when one really changed against [before]: the guided route is planned anew from here - the same destination, the own
 * stops ahead, the charging stops kept as they are (timed again on the new way) - not along the road chosen before (that
 * may be the motorway now avoided); the new route is the road kept from then on (Navi L-068). The driver's own action, so
 * no silent replan in the background (Navi L-077). "Route neu berechnet" shows for a moment ([replannedAt]). The session
 * takes the options in any case, so its new routes after leaving the guided one keep to them. Returns whether it plans.
 */
internal fun NaviScreenState.replanForOptions(before: RouteOptions): Boolean {
    val now = RouteOptions.of(net.prototux.aare.Settings(context))
    session.routeOptions = now
    if (!optionsReplanNeeded(before, now, guiding)) return false
    val r = guided ?: return false
    val t = session.state.value.tripState as? TripState.Navigating ?: return false
    val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
    val end = t.remainingWaypoints.lastOrNull()?.let { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) } ?: return false
    fun ahead(p: Position, m: Double) = t.remainingWaypoints.any { w -> GeoMath.metres(Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat), p) < m }
    val ownAhead = ownStops.map { it.first }.filter { ahead(it, OWN_SNAP_M) }
    val keep = chargeStops.filter { s -> s.charger !in NaviKeep.visited && ahead(s.charger.at, NaviStops.STOP_MATCH_M) }
    val via = NaviStops.inOrder(raw(r), waypointsOver(ownAhead, keep.map { it.charger.at }))
    val kind = session.roadKind
    net.prototux.aare.DiagLog.add("route: route options changed by the driver while guiding (avoiding ${before.describe()} -> ${now.describe()}) - " +
        "planned anew from here, ${ownAhead.size} own stop(s) and ${keep.size} charging stop(s) kept", area = "NAVI")
    scope.launch {
        val nr = runCatching { session.planOne(kind, here, end, via, now, keep.map { it.charger.at }, like = null) }
            .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e
                net.prototux.aare.DiagLog.add("route: planning anew with the new route options failed (${e.message ?: e}) - the route stays as it was", area = "NAVI") }
            .getOrNull() ?: return@launch
        // ended, or another route put in meanwhile (a new trip, a stop changed, a new route after leaving it - asked with
        // the new options too): this one is not taken
        if (!guiding || session.route.value !== r) {
            net.prototux.aare.DiagLog.add("route: planned anew with the new route options, but the trip changed meanwhile - left out", area = "NAVI"); return@launch }
        val car = CarDataService.car(context)
        chargeStops = if (car != null && keep.isNotEmpty()) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ChargePlanner.replay(guidedTrack(nr, car), car, car.socPercent, keep.map { it.charger }, ChargePlanner.Rules.of(net.prototux.aare.Settings(context)))
        }.stops else keep
        session.direction = raw(nr)
        session.go(nr, simulate = testDrive)
        drawRoute(nr); limits = null
        scope.launch { limits = NaviLimits.load(context, raw(nr), nr) }
        startRolling(nr)
        chargeCheck = null; chargeCheckLeft = null
        saveTrip()
        replannedAt = android.os.SystemClock.uptimeMillis()
        net.prototux.aare.DiagLog.add("route: planned anew with the new route options - %.1f km (was %.1f km to go), %d charging stop(s)".format(java.util.Locale.ROOT,
            nr.distance / 1000, t.progress.distanceRemaining / 1000, chargeStops.size), area = "NAVI")
    }
    return true
}
