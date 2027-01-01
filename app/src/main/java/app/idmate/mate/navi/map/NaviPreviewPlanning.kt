// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.os.SystemClock
import android.util.Log
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.Preview
import app.idmate.mate.navi.vehicle.CarDataService
import app.idmate.mate.navi.vehicle.EnergyModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position

/** A new preview replaces every plan. A manual edit supersedes only calculations for that road. */
internal class PreviewPlans {
    class Ticket
    private var batch = Ticket()
    private val edited = mutableMapOf<NaviSession.Kind, Ticket>()

    fun begin(): Ticket {
        edited.clear()
        batch = Ticket()
        return batch
    }

    fun edit(kind: NaviSession.Kind) = Ticket().also { edited[kind] = it }
    fun current(kind: NaviSession.Kind, ticket: Ticket) = (edited[kind] ?: batch) === ticket
}

/** A road can change under the same name when stops change. Keep no delay until that road has answered. */
internal class PreviewTraffic<R : Any> {
    private val roads = mutableMapOf<NaviSession.Kind, R>()
    val minutes = androidx.compose.runtime.mutableStateMapOf<NaviSession.Kind, Int>()

    fun clear() { roads.clear(); minutes.clear() }

    fun request(kind: NaviSession.Kind, route: R): Boolean {
        if (roads[kind] === route) return false
        roads[kind] = route
        minutes.remove(kind)
        return true
    }

    fun received(kind: NaviSession.Kind, route: R, delay: Int): Boolean {
        if (roads[kind] !== route) return false
        minutes[kind] = delay
        return true
    }
}

/** The charging style changes the stops on the selected road, not which road the driver picked. */
internal fun selectedRoad(kinds: List<NaviSession.Kind>, picked: NaviSession.Kind?) =
    kinds.indexOfFirst { it == picked }.coerceAtLeast(0)

/** Use the local estimate immediately. No stops, energy or arrival level from the previous style. */
internal fun Preview.estimating(style: TravelSpeed.Style?, estimates: Map<TravelSpeed.Style, Pair<Double, Int>>): Preview {
    val estimate = estimates[style] ?: return this
    return Preview(name, km, estimate.first, null, null, false, pending = true, styles = estimates)
}

internal fun NaviScreenState.showRoads(roads: List<NaviSession.Choice>, car: EnergyModel.Car?, name: String,
                                       own: List<Pair<Position, String>>, destination: String, changingStyle: Boolean = false) {
    val previous = routeOptions
    // Navi L-081: the fastest alone, shown first on a long trip, was nobody's choice - the first of the list is chosen then
    val selected = previous.getOrNull(chosen)?.kind.takeIf { roadPicked || changingStyle }
    val style = styleNow.takeIf { changingStyle && TravelSpeed.today(context, trip = planRules) == null }
    routeOptions = roads.map { c ->
        val road = optionOf(c, car, name, own, destination, pendingCharge = car != null)
        val old = previous.firstOrNull { it.kind == c.kind }
        if (style == null || old == null || car == null) road
        else RouteOption(c.kind, c.route, road.preview.estimating(style, old.preview.styles))
    }
    routeOptions.forEach { askDelay(it) }
    pick(selectedRoad(roads.map { it.kind }, selected))
}

/** A preview may also be open over a running trip. Keep the map framing, own stops and closure decisions. */
internal fun NaviScreenState.refreshPreviewPace() {
    holdStart = true
    // If only the first roads are showing, their pending closure check will start the plan with the new style.
    if (closuresPending) return
    val dest = pending ?: return
    val (from, to, via) = planFrom ?: return
    val roads = previewRoads
    if (roads.isEmpty()) {
        recalcStops()
        holdStart = true
        return
    }
    val car = CarDataService.car(context) ?: return
    val name = preview?.name ?: dest.name
    previewCharging?.cancel()
    arriveRelax.clear()
    planError = null
    showRoads(roads, car, name, pendingOwn, dest.name, changingStyle = true)
    planPreviewCharges(roads, car, name, pendingOwn, dest.name, from, to, via)
}

/** Replacing a style cancels its pending plans. Starting before they finish still adopts the chosen plan. */
internal fun NaviScreenState.planPreviewCharges(choices: List<NaviSession.Choice>, car: EnergyModel.Car, name: String,
                                                own: List<Pair<Position, String>>, destination: String,
                                                from: Position, to: Position, via: List<Position>) {
    val gen = plans.begin()
    val epoch = planEpoch
    previewCharging = scope.launch {
        val began = SystemClock.elapsedRealtime()
        val done = choices.map { c -> async {
            val out = try {
                charged(c, car, from, to, via, onlyOne = choices.size == 1)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "charging plan failed for ${c.kind}", e)
                chargeLog("charging: plan failed for ${c.kind}, without charging stops: ${e.message ?: e}")
                c
            }
            if (plans.current(c.kind, gen) && planEpoch == epoch) chargePlanned(c.kind, out, car, name, own, destination, to)
            out?.charging?.stops?.size
        } }.awaitAll()
        chargeLog("charging: from %.0f %% (%s), stops %s, planned in %.1f s".format(car.socPercent,
            if (CarDataService.debugSoc != null) "test" else "IDmate", done.joinToString { it?.toString() ?: "-" },
            (SystemClock.elapsedRealtime() - began) / 1000.0))
    }
}
