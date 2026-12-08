// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import android.content.Context
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.route.NaviResume
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.wayOn
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.vehicle.CarDataService
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

// At a charging stop: the way on kept, the charge target worked out live; the arrival time noted (from NaviKeep, System L-126).

/**
 * Navi I-082 (29.11.2026: "ob man vielleicht alle paar Minuten ein Backup machen sollte von der aktuellen
 * Reiseplanung"): while the car stands at the charging stop [stop], the way on from here - over the waypoints still
 * ahead, each as Mate asked for it (I-081) - is asked for and kept with the trip, again every [WAY_EVERY_MS] (the
 * traffic and the closures change); the trip goes on from it at once when the car comes back on here.
 */
internal fun NaviKeep.keepWayOn(app: Context, session: NaviSession, stop: ChargePlanner.Stop) {
    wayWatch?.cancel()
    wayWatch = scope.launch {
        kotlinx.coroutines.delay(WAY_FIRST_MS)
        while (stoppedAt.value === stop && guiding.value) {
            runCatching {
                val t = session.state.value.tripState as? TripState.Navigating ?: return@runCatching
                val r = session.route.value ?: return@runCatching
                val ahead = t.remainingWaypoints
                val vias = session.viasOf(r)?.takeLast((ahead.size - 1).coerceAtLeast(0))?.takeIf { it.size == ahead.size - 1 } ?: return@runCatching
                val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
                val to = target.value?.let { Position(longitude = it.lon, latitude = it.lat) }
                    ?: ahead.last().coordinate.let { Position(longitude = it.lng, latitude = it.lat) }
                val kind = NaviResume.load(app)?.kind?.let { k -> runCatching { NaviSession.Kind.valueOf(k) }.getOrNull() } ?: NaviSession.Kind.FAST
                val (way, bytes) = session.wayOn(kind, here, to, vias.map { it.at }, vias.filter { it.charger }.map { it.at })
                if (stoppedAt.value !== stop) return@runCatching
                NaviResume.saveWay(app, here, kind.name, vias, bytes)
                net.prototux.aare.DiagLog.add("navigation: the way on from this charging stop kept (%.1f km, %d stop(s)) - going on after the stop needs no request".format(
                    java.util.Locale.ROOT, way.distance / 1000, vias.size), area = "NAVI")
            }.onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e
                net.prototux.aare.DiagLog.add("navigation: keeping the way on from the charging stop failed: ${e.message ?: e}", area = "NAVI") }
            kotlinx.coroutines.delay(WAY_EVERY_MS)
        }
    }
}

/** The charge target now, null away from a charging stop or without the plan's reckoning on this route. */
internal fun NaviKeep.chargeTargetNow(app: Context, session: NaviSession): NaviKeep.ChargeTarget? {
    val stop = stoppedAt.value ?: return null
    val t = session.state.value.tripState as? TripState.Navigating ?: return null
    val roll = rolling ?: return null
    val r = rollingRoute?.takeIf { it === session.route.value } ?: return null
    val car = CarDataService.car(app) ?: return null
    val driven = r.distance - t.progress.distanceRemaining
    val next = stillToCharge(t).firstOrNull { GeoMath.metres(it.charger.at, stop.charger.at) > 150 }
    val toM = next?.let { roll.alongM(it.charger) } ?: roll.endM
    if (toM <= driven) return null
    val rules = ChargePlanner.Rules.of(net.prototux.aare.Settings(app))
    val least = if (next != null) rules.atCharger else rules.atDestination
    val used = car.socPercent - roll.levelAt(driven, car.socPercent, toM)
    val name = next?.let { NaviTripPlan.chargerName(it.charger) } ?: target.value?.name
    return targetFrom(car.socPercent, used, least, rules.chargeUpTo, next != null, name, speedLegs.value?.before(next?.charger?.at),
        atLeast = rules.targetAt(stop.charger)) { goal -> ChargePlanner.chargeMinutes(car.socPercent, goal, stop.charger.kw, car) }
}


/**
 * One step of the guidance: the arrival said now, followed for the log ([eta]). [routeS] is the way's time as Mate says
 * it (NaviWayTime, Navi I-091); beside it the drive is measured against the route service's own time, for what the next
 * arrival is said with.
 */
internal fun NaviKeep.noteEta(app: android.content.Context, route: Any, t: TripState.Navigating, routeS: Double, trafficS: Double, chargeS: Double) {
    val now = System.currentTimeMillis()
    val said = now + ((routeS + trafficS + chargeS) * 1000).toLong()
    val e = eta ?: NaviKeep.Eta(now, said, routeS, trafficS, chargeS).also {
        eta = it
        NaviWayTime.load(app)
        net.prototux.aare.DiagLog.add("eta: arrival ${clock(said)} at the start - way ${min(routeS)} min (the route service's ${min(t.progress.durationRemaining)} " +
            "with %.0f %% more on town roads), traffic +${min(trafficS)} min, ".format(java.util.Locale.ROOT, NaviWayTime.surcharge * 100) +
            "charging +${min(chargeS)} min, %.1f km".format(java.util.Locale.ROOT, t.progress.distanceRemaining / 1000), area = "NAVI")
    }
    // standing: under 2 m on in a step of a second or more; the route service's time for the way: what its remaining time fell by
    val dt = (now - e.lastTickMs) / 1000.0
    if (!e.lastRemainingM.isNaN() && dt > 0.5) {
        val stands = e.lastRemainingM - t.progress.distanceRemaining < 2.0 * dt
        if (!stands && !e.moved) {
            e.moved = true
            // Navi I-113 (log 08.12.2026: planned 06:38, stood 64 min, "late by 68 min"): the drive starts now, its arrival is said anew
            if (etaStartsAnew(e.standingS)) {
                net.prototux.aare.DiagLog.add("eta: stood ${min(e.standingS)} min at the start before driving off - the arrival is said anew from here", area = "NAVI")
                eta = null
                noteEta(app, route, t, routeS, trafficS, chargeS)
                return
            }
        }
        if (stands) e.standingS += dt
        val fell = e.lastDurationS - t.progress.durationRemaining
        // on a new route the time left jumps: that step tells nothing
        val sameRoute = route === e.lastRoute
        if (sameRoute && fell > 0 && fell < 600) e.valhallaS += fell
        // Navi I-091, I-094: clock against the service's time on the town's roads only, step by step
        e.drive.tick(dt, if (sameRoute) fell else null, t.remainingSteps.firstOrNull()?.let { NaviWayTime.weight(it) } ?: 0.0, stands)
    }
    e.lastRoute = route; e.mostTrafficS = maxOf(e.mostTrafficS, trafficS)
    e.lastTickMs = now; e.lastRemainingM = t.progress.distanceRemaining; e.lastDurationS = t.progress.durationRemaining
    val shift = (said - e.lastSaidMs) / 60_000.0
    if ((now - e.lastLogMs >= ETA_LOOK_MS && kotlin.math.abs(shift) >= 1.0) || now - e.lastLogMs >= ETA_EVERY_MS) {
        val sinceStart = (said - e.saidMs) / 60_000.0
        net.prototux.aare.DiagLog.add("eta: arrival ${clock(said)} (%+.0f min since the start's ${clock(e.saidMs)}), %.1f km left, way ${min(routeS)} min, ".format(
            java.util.Locale.ROOT, sinceStart, t.progress.distanceRemaining / 1000) + "traffic +${min(trafficS)} min, charging +${min(chargeS)} min, stood ${min(e.standingS)} min so far",
            if (e.moved && etaWarns(sinceStart, e.warnedShift)) net.prototux.aare.DiagLog.Level.WARN else null, "NAVI")
        if (e.moved && etaWarns(sinceStart, e.warnedShift)) e.warnedShift = sinceStart
        e.lastLogMs = now; e.lastSaidMs = said
    }
}


/**
 * System I-181 (log 06.12.2026: 55 of the 95 problems were the same late arrival, every two minutes): a line about the
 * arrival is a warning when it is 3 minutes or more off the start's time and 3 minutes or more off what the last warning
 * said - the rest are plain lines.
 */
internal fun etaWarns(sinceStart: Double, warned: Double): Boolean =
    kotlin.math.abs(sinceStart) >= 3 && kotlin.math.abs(sinceStart - warned) >= 3

/**
 * Navi I-113: a car that stood this long at the start before it first made way waited (the route planned at home, then
 * breakfast) - its drive starts when it drives off, and the arrival said at planning is no measure for it.
 */
internal fun etaStartsAnew(stoodAtStartS: Double): Boolean = stoodAtStartS >= app.idmate.mate.navi.route.NaviWayTime.PAUSE_S

/**
 * The trip arrived: the arrival against what was said at the start - and, Navi I-091, what the drive showed of the town's
 * roads taken into the surcharge the next arrival is said with (not from a trip with charging stops, nor from a day
 * with a jam on the way: those tell of the stop and the jam).
 */
internal fun NaviKeep.etaArrived(app: android.content.Context) {
    val e = eta ?: return
    if (e.done) return
    e.done = true
    val now = System.currentTimeMillis()
    val late = (now - e.saidMs) / 60_000.0
    val drove = (now - e.startMs) / 1000.0
    val before = NaviWayTime.surcharge
    val seen = if (e.chargeS > 0 || e.mostTrafficS >= NaviKeep.JAM_DAY_S) null
        else runCatching { NaviWayTime.learn(app, e.drive.slowClockS, e.drive.serviceS, e.drive.slowServiceS) }.getOrNull()
    val learned = when {
        seen != null -> "this drive showed %+.0f %% on town roads - %.1f %% now (%.1f before)".format(java.util.Locale.ROOT, seen * 100, NaviWayTime.surcharge * 100, before * 100)
        e.chargeS > 0 -> "a trip with charging stops: the town surcharge stays %.1f %%".format(java.util.Locale.ROOT, before * 100)
        e.mostTrafficS >= NaviKeep.JAM_DAY_S -> "a jam on the way: the town surcharge stays %.1f %%".format(java.util.Locale.ROOT, before * 100)
        else -> "too short to tell: the town surcharge stays %.1f %%".format(java.util.Locale.ROOT, before * 100)
    }
    net.prototux.aare.DiagLog.add("eta: arrived ${clock(now)}, said ${clock(e.saidMs)} at the start - %s %.0f min; ".format(java.util.Locale.ROOT,
        if (late >= 0) "late by" else "early by", kotlin.math.abs(late)) +
        "drove ${min(drove)} min, the route service's time for the way ${min(e.valhallaS)} min; on town roads ${min(e.drive.slowClockS)} min on the clock " +
        "against the service's ${min(e.drive.slowServiceS)} " +
        "(way said ${min(e.routeS)} at the start), traffic said +${min(e.trafficS)} min (at most +${min(e.mostTrafficS)}), charging +${min(e.chargeS)} min, " +
        "stood ${min(e.standingS)} min; $learned",
        if (late >= 3) net.prototux.aare.DiagLog.Level.WARN else null, "NAVI")
}
