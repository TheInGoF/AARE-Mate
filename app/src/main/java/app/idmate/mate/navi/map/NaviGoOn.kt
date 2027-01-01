// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.route.NaviResume
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.route.planOne
import app.idmate.mate.navi.route.routeOf
import app.idmate.mate.navi.vehicle.CarDataService
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position

// Going on with a trip (from NaviPlanning): one kept over a stop or a restart of Mate, or one planned in IDmate.

/** [r] planned anew from where the car is, into the preview: its destination and own stops, by what it was planned with. */
internal fun NaviScreenState.planAnew(r: NaviResume.Saved) {
    purpose = Purpose.NEW
    planRules = r.rules
    choose(r.place, r.own)
    resumeWith(r, over = false)
}

/**
 * Navi L-055 (27.11.2026: "wenn die Route einfach fortgeführt werden kann und er nicht eine neue Route und Berechnung
 * berechnet, sondern einfach weiß: okay, es geht weiter … Problem ist natürlich jetzt unser App-Update"): the trip kept
 * goes on as it was - over the same charging stops still ahead (the one the car stands at is done), one request for the
 * way from here, the stops timed from the level now; no preview, no new charging plan. Without the way: as before.
 * Navi L-082: a trip from IDmate goes on with what it was planned with there ([NaviResume.Saved.rules]).
 */
internal fun NaviScreenState.continueTrip(r: NaviResume.Saved) {
    val from = carAt ?: return
    val to = Position(longitude = r.place.lon, latitude = r.place.lat)
    val kind = r.kind?.let { k -> runCatching { NaviSession.Kind.valueOf(k) }.getOrNull() } ?: NaviSession.Kind.FAST
    val stops = r.stopsAhead(from)
    val epoch = ++planEpoch
    scope.launch {
        val via = NaviStops.inOrder(r.line.ifEmpty { listOf(from, to) }, waypointsOver(r.own.map { it.first }, stops.map { it.charger.at }))
        // Navi I-082: the way on kept at this charging stop - there at once, no request (the server's answer can wait
        // at a charger with poor reception); asked anew only when the car stands elsewhere or the plan changed
        val way = NaviResume.loadWay(context)?.takeIf { it.usableAt(from) && it.over(stops) }
        val kept = way?.let { w -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { session.routeOf(w.bytes, w.vias) } }
        if (kept != null) net.prototux.aare.DiagLog.add("navigation: going on over the way kept at the charging stop (%d min old) - no request".format(
            java.util.Locale.ROOT, (System.currentTimeMillis() - way.atMillis) / 60_000), area = "NAVI")
        val settings = net.prototux.aare.Settings(context)
        val route = kept ?: runCatching { session.planOne(kind, from, to, via, RouteOptions.of(settings, r.rules), stops.map { it.charger.at },
            like = r.line.takeIf { it.size > 2 }, close = true) }
            .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }.getOrNull()
        if (guiding || planEpoch != epoch) return@launch
        if (route == null) {
            net.prototux.aare.DiagLog.add("navigation: going on over the kept stops failed - planned anew from here", area = "NAVI")
            planAnew(r); return@launch
        }
        val car = CarDataService.car(context)
        val plan = if (car != null && stops.isNotEmpty()) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ChargePlanner.replay(guidedTrack(route, car), car, car.socPercent, stops.map { it.charger }, ChargePlanner.Rules.of(settings, own = r.rules))
        } else null
        if (guiding || planEpoch != epoch) return@launch
        pending = r.place; pendingOwn = r.own; tripKind = kind
        // Navi L-056, L-077: the speeds, the destination's least level, what the car took and the answers go on with the trip
        resumeWith(r, over = true); planRules = r.rules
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
