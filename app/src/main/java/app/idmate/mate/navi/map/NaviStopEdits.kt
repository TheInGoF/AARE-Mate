// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.util.Log
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Route
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.NaviCharge
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.planOne
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.search.Places
import app.idmate.mate.navi.route.Preview
import app.idmate.mate.navi.vehicle.CarDataService
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position

// Editing the charging stops of the planned trip on Mate Navi's screen (from NaviPlanning): another charger for a
// stop, stops taken out or in again, the own stops in another order, the device's plan anew.

/**
 * The chosen route planned over [chargers] (in any order; put along the route here) instead of its stops - another
 * charger for a stop (F3), a stop taken out or in again (L-035): planned again over the own stops and these chargers,
 * timed anew, the preview's figures and list updated in place. [removed] what the driver took out, kept to take in again.
 */
internal fun NaviScreenState.setChargers(chargers0: List<Charger>, removed: List<Charger>, what: String) {
    val o = routeOptions.getOrNull(chosen) ?: return
    val (from, to, via) = planFrom ?: return
    val car = CarDataService.car(context) ?: return
    val gen = plans.edit(o.kind)  // a plan still in the works would undo the driver's change
    holdStart = true
    val line = raw(o.route)
    val chargers = NaviStops.inOrder(line, chargers0.map { it.at }).map { p -> chargers0.first { it.at == p } }
    val epoch = planEpoch
    val own = planRules
    scope.launch {
        val r = runCatching { session.planOne(o.kind, from, to, NaviStops.inOrder(line, waypointsOver(via, chargers.map { it.at })), RouteOptions.of(net.prototux.aare.Settings(context), own),
            chargers = chargers.map { it.at }, like = line) }
            .onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (panel !is NaviStep.Preview || planEpoch != epoch || !plans.current(o.kind, gen)) return@onFailure
                Log.w(TAG, "charging: $what: $e")
                // said, and the countdown goes on with the plan as it was (Navi I-052f)
                planError = context.getString(net.prototux.aare.R.string.mate_navi_stops_change_failed); holdStart = false
            }.getOrNull() ?: return@launch
        val rules = ChargePlanner.Rules.of(net.prototux.aare.Settings(context), own = own)
        val plan = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ChargePlanner.replay(ChargePlanner.track(r, car, heights = NaviKeep.heights, weather = NaviKeep.weather), car, car.socPercent, chargers, rules)
        }
        val wh = NaviCharge.energyWh(r.steps, null, car)
        val prev = o.preview
        val speed = prev.speed?.along(plan.stops.map { it.atM }, r.distance)
        val updated = RouteOption(o.kind, r, Preview(prev.name, r.distance / 1000, NaviWayTime.wholeS(r) / 60.0 + plan.stayMinutes,
            wh / 1000, plan.arrivePercent, plan.arrivePercent < rules.atDestination, plan.stops,
            NaviTripPlan.legSpeeds(planRows(r, pendingOwn, plan.stops, pending?.name.orEmpty(), plan.arrivePercent, session.viasOf(r), car), speed?.kmh), removed, speed = speed,
            // Navi L-079: below what the driver wants at the destination the level is framed
            styles = prev.styles, low = plan.arrivePercent < (arriveRelax[o.kind]?.wanted ?: NaviCharge.reservePercent(context, own))))
        if (panel !is NaviStep.Preview || planEpoch != epoch || !plans.current(o.kind, gen)) return@launch
        planError = null
        val index = routeOptions.indexOfFirst { it.kind == o.kind }
        if (index < 0) return@launch
        routeOptions = routeOptions.toMutableList().also { it[index] = updated }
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

internal data class ReorderedStops(val unchanged: Int, val fixed: List<Charger>, val via: List<Position>)

internal fun reorderedStops(rows: List<NaviTripPlan.Row>, order: List<Pair<Position, String>>): ReorderedStops? {
    if (order.isEmpty()) return null
    val places = rows.filter { it.place(withCharge = false, destination = true) != null }
    // Moving a charger makes all the chargers explicit stops. The order already includes them.
    val newOwn = order.dropLast(1)
    if (order.size > places.size) return ReorderedStops(0, emptyList(), newOwn.map { it.first })
    val k = order.indices.firstOrNull { places[it].place(false, destination = true)?.first != order[it].first } ?: return null
    val keptRows = if (k == 0) emptyList() else rows.take(rows.indexOf(places[k - 1]) + 1)
    // An own stop at a charger is already mandatory and must keep the original pin.
    val kept = keptRows.filter { it.ownStop == null }.mapNotNull { it.charger }
    val via = keptRows.mapNotNull { it.ownStop?.first ?: it.charger?.at } + newOwn.drop(k).map { it.first }
    return ReorderedStops(k, kept, via)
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
    val (k, kept, via) = reorderedStops(o.preview.plan, order) ?: return
    val newDest = order.last(); val newOwn = order.dropLast(1)
    val to = Places.Place("map", "", newDest.second, "", newDest.first.latitude, newDest.first.longitude)
    val car = CarDataService.car(context)
    // Navi L-082: still the trip from IDmate, whichever of its stops is the last now
    planRules = planRules?.copy(to = to)
    val own = planRules
    Log.i(TAG, "stops reordered in the preview: ${order.size} place(s), the first ${k} as before, ${kept.size} charging stop(s) kept")
    if (car == null) { purpose = Purpose.NEW; choose(to, newOwn); return }
    resetPreviewRoads()
    arriveRelax.clear()
    if (o.preview.plan.lastOrNull()?.at != newDest.first) arriveFull = false
    throughClosure = false; detourAgain = null; NaviKeep.closureNotice.value = null
    pending = to; pendingOwn = newOwn; holdStart = true; plans.begin()
    // Options and map picks return to the panel's destination. It may now be a former stop.
    purpose = Purpose.NEW; panel = NaviStep.Preview(to); sidePick = null
    traffic.clear(); planError = null; planned = null
    detourNote = null; detourKept = null; detourSay = null
    planFrom = Triple(from, newDest.first, newOwn.map { it.first })
    preview = null
    val epoch = ++planEpoch
    scope.launch {
        val r = runCatching { session.planOne(o.kind, from, newDest.first, via, RouteOptions.of(net.prototux.aare.Settings(context), own),
            chargers = kept.map { it.at }) }
            .onFailure { e -> Log.w(TAG, "route: reorder: $e"); if (planEpoch == epoch) planError = context.getString(net.prototux.aare.R.string.mate_navi_route_none) }
            .getOrNull() ?: return@launch
        if (panel !is NaviStep.Preview || planEpoch != epoch) return@launch
        val c = runCatching { charged(NaviSession.Choice(o.kind, r), car, from, newDest.first, newOwn.map { it.first }, onlyOne = true, fixed = kept) }
            .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; chargeLog("charging: plan failed after the reorder: ${e.message ?: e}") }
            .getOrNull() ?: NaviSession.Choice(o.kind, r)
        if (panel !is NaviStep.Preview || planEpoch != epoch) return@launch
        previewRoads = listOf(NaviSession.Choice(o.kind, r))
        routeOptions = listOf(optionOf(c, car, newDest.second, newOwn, newDest.second))
        askDelay(routeOptions.single())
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
