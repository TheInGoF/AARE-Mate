// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargeChain
import app.idmate.mate.navi.charge.ChargeCorridor
import app.idmate.mate.navi.charge.ChargeNetworks
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeRolling
import app.idmate.mate.navi.charge.ChargeRouting
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.charge.NaviChargeAsk
import app.idmate.mate.navi.charge.NaviChargeAskRules
import app.idmate.mate.navi.charge.NaviChargeWatch
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.route.planOne
import app.idmate.mate.navi.vehicle.CarDataService
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

// Navi L-077: the rolling planning asks instead of changing the route by itself - the question and its answers, the
// stops proposed taken on the driver's word, a charging stop driven past dropped (from NaviTripEffects, NaviGuideEffects).

/** A stop of a proposal this little ahead of the car (or behind it) is passed by the time the driver answers. */
private const val PROPOSAL_PASSED_M = 500.0
/** How often a planned stop is looked at for being driven past. */
private const val PASS_LOOK_MS = 5_000L
/** The car's range from the projection counts this long. */
private const val CAR_RANGE_MS = 5 * 60_000L

/** The car's own remaining range in km: its stick's, else what the car tells the projection; null: none fresh. */
internal fun NaviScreenState.carRangeKm(): Double? =
    app.idmate.mate.link.DashData.rangeKmFrom(context, "stick", app.idmate.mate.link.Telemetry.LIVE_HOLD_MS)
        ?: net.prototux.aare.car.CarData.state.value.fuel?.takeIf { System.currentTimeMillis() - it.atMillis < CAR_RANGE_MS }?.value?.rangeKm?.toDouble()

private fun clock(ms: Long) = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date(ms))

/**
 * Navi L-077: what a check [d] found ([kind]), asked instead of done - the card in the middle of the navigation with its
 * figures (from the plan over the stops as they are), said once as it comes, into the log. Not while the driver wants
 * quiet, nor again for a problem he said "Weiter so" to until the level expected there is
 * [NaviChargeAskRules.WORSE_PERCENT] points lower. [before]: the stops now (the move is undone already). Returns what
 * became of it, for the check's log line.
 */
internal fun NaviScreenState.askCharge(d: ChargeRolling.Decision, kind: NaviChargeAskRules.Kind, roll: ChargeRolling, before: List<Charger>,
                                       driven: Double, soc: Double): String {
    if (NaviChargeAsk.taking) return "not asked - the stops proposed before are being taken"
    val asIs = d.asIs ?: roll.lastAsIs ?: return "not asked - no plan as it is"
    val first = asIs.links.firstOrNull()
    val stop = first?.cand?.charger
    val arrive = first?.arrive ?: asIs.arrivePercent
    val toM = first?.cand?.alongM ?: roll.endM
    val least = if (stop != null) roll.rules.atCharger else roll.rules.atDestination
    val problem = NaviChargeAskRules.Problem(kind, NaviChargeAskRules.placeKey(stop?.at))
    val now = System.currentTimeMillis()
    val mem = NaviChargeAsk.memory
    if (mem.quiet(now)) return "not asked - quiet until ${clock(mem.quietUntilMs)} (the driver's choice)"
    val name = stop?.let { NaviTripPlan.chargerName(it) } ?: target?.name?.takeIf { it.isNotBlank() && it != context.getString(net.prototux.aare.R.string.places_on_map) }
        ?: context.getString(net.prototux.aare.R.string.mate_navi_ask_dest)
    val move = d.takeIf { it.kind == ChargeRolling.Kind.MOVE }
    val proposed = move?.chain?.firstOrNull()
    val q = NaviChargeAsk.Question(problem, name, stop != null, arrive, least, soc, roll.scale(driven, soc), carRangeKm(), (toM - driven) / 1000,
        d.saves, move, before, now, roll.spreadAt(driven, soc, toM), proposed?.let { NaviTripPlan.chargerName(it) },
        proposed?.let { (roll.alongM(it) - driven) / 1000 })
    val shown = NaviChargeAsk.shown.value
    // the same question on the screen: its figures and its proposal now, not asked once more
    if (shown != null && shown.problem == problem) { NaviChargeAsk.shown.value = q.copy(atMs = shown.atMs); return "the question shown stays, with the figures now" }
    // a stop or the destination out of reach goes before a better stop
    if (shown != null && shown.kind == NaviChargeAskRules.Kind.NOT_REACHED && kind == NaviChargeAskRules.Kind.BETTER) return "not asked - the question shown goes first"
    if (!mem.mayAsk(problem, arrive, now)) return "not asked - the driver keeps the route (asked again %.0f points lower)".format(java.util.Locale.ROOT, NaviChargeAskRules.WORSE_PERCENT)
    NaviChargeAsk.show(q, now)
    speaker.warn(when {
        kind == NaviChargeAskRules.Kind.BETTER && move != null && proposed == null -> context.getString(net.prototux.aare.R.string.mate_navi_ask_none_needed_say)
        kind == NaviChargeAskRules.Kind.BETTER -> context.getString(net.prototux.aare.R.string.mate_navi_ask_better_say)
        stop != null -> context.getString(net.prototux.aare.R.string.mate_navi_ask_short_say, ChargeNetworks.name(stop.network) ?: stop.operator)
        else -> context.getString(net.prototux.aare.R.string.mate_navi_ask_short_dest_say)
    })
    chargeLog("charging on the way: asked the driver - %s: %.1f %% ± %.1f on arrival at the %s (least %.0f %%), battery %.1f %%, the car takes x%.2f of the model, the car's range %s, %.1f km to go%s".format(
        java.util.Locale.ROOT, if (kind == NaviChargeAskRules.Kind.BETTER) "another stop would be better" else "probably not reached", arrive, q.spread,
        stop?.let { "next charging stop ${NaviTripPlan.chargerName(it)}" } ?: "destination", least, soc, q.scale,
        q.carRangeKm?.let { "%.0f km".format(java.util.Locale.ROOT, it) } ?: "unknown", q.kmTo,
        if (kind == NaviChargeAskRules.Kind.BETTER) ", saves %.0f min".format(java.util.Locale.ROOT, d.saves) else "") +
        (q.move?.let { m -> "; proposed: " + m.chain.joinToString { NaviTripPlan.chargerName(it) }.ifEmpty { "no stop" } } ?: "; no chain reaches - planned anew if asked"))
    return "asked"
}

/** Navi L-077: the driver's answer [a] to the question shown ([timeout]: none came, taken as "Weiter so"). */
internal fun NaviScreenState.answerCharge(a: NaviChargeAskRules.Answer, timeout: Boolean = false) {
    val q = NaviChargeAsk.shown.value ?: return
    NaviChargeAsk.shown.value = null
    val now = System.currentTimeMillis()
    NaviChargeAsk.memory.answer(a, q.problem, q.arrivePercent, now)
    // kept with the trip, so that a restart of Mate does not ask again at once
    saveTrip()
    when (a) {
        NaviChargeAskRules.Answer.KEEP -> chargeLog("charging on the way: answer %s - the route stays; asked again below %.0f %% on arrival there or for another problem".format(
            java.util.Locale.ROOT, if (timeout) "none in %d min on the screen, taken as \"keep going\"".format(java.util.Locale.ROOT, NaviChargeAskRules.SHOWN_MS / 60_000) else "\"keep going\"",
            q.arrivePercent - NaviChargeAskRules.WORSE_PERCENT))
        NaviChargeAskRules.Answer.QUIET -> chargeLog("charging on the way: answer \"15 min quiet\" - no question and no change of the route until ${clock(NaviChargeAsk.memory.quietUntilMs)}")
        NaviChargeAskRules.Answer.TAKE -> {
            val move = q.move
            if (move != null) {
                chargeLog("charging on the way: answer \"suggest alternative\" - the stops proposed are taken: " + move.chain.joinToString { NaviTripPlan.chargerName(it) }.ifEmpty { "no stop" })
                scope.launch { takeChargeMove(move, q.before, q.socPercent) }
            } else {
                chargeLog("charging on the way: answer \"suggest alternative\" - no chain of stops reaches, planned anew from here")
                target?.let { purpose = Purpose.NEW; choose(it) }
            }
        }
    }
}

/**
 * Navi L-077: the stops [d] proposed, taken on the driver's word ("Alternative vorschlagen") - the way the rolling
 * planning took them by itself before: the route over them asked once (Navi I-067: not far round the route unless the
 * stop ahead is out of reach, I-105), put in, shown and said. [before]: the stops when asked; [askedSoc] the level then
 * (a test drive's made-up level).
 */
internal suspend fun NaviScreenState.takeChargeMove(d: ChargeRolling.Decision, before: List<Charger>, askedSoc: Double) {
    val r = guided ?: return
    val t = session.state.value.tripState as? TripState.Navigating ?: return
    val car = CarDataService.car(context) ?: return
    val roll = NaviKeep.rolling ?: return
    NaviChargeAsk.taking = true
    try {
        // a new route since the question (left the route, a stop dropped): the plan goes on on it, as the check does
        if (NaviKeep.rollingRoute !== r) {
            val prev = NaviKeep.rollingDriven
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { roll.retrack(guidedTrack(r, car), prev) }
            NaviKeep.rollingRoute = r
        }
        val driven = r.distance - t.progress.distanceRemaining
        val soc = if (testDrive && CarDataService.debugSoc != null) askedSoc else car.socPercent
        // a stop of the proposal passed since the question: the proposal is out of date - planned anew from here
        val chain = d.chain.filter { roll.alongM(it) > driven + PROPOSAL_PASSED_M }
        if (chain.size < d.chain.size) {
            chargeLog("charging on the way: a stop proposed was passed meanwhile - planned anew from here")
            target?.let { purpose = Purpose.NEW; choose(it) }
            return
        }
        val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
        val end = t.remainingWaypoints.lastOrNull()?.let { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) } ?: return
        // the driver's own stops still ahead stay, the planned chargers are the new ones
        val ownAhead = ownStops.map { it.first }.filter { p -> t.remainingWaypoints.any { w ->
            GeoMath.metres(Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat), p) < OWN_SNAP_M } }
        val via = NaviStops.inOrder(raw(r), waypointsOver(ownAhead, chain.map { it.at }))
        val nr = runCatching { session.planOne(NaviSession.Kind.FAST, here, end, via, RouteOptions.of(net.prototux.aare.Settings(context)),
            chain.map { it.at }) }
            .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }.getOrNull()
        if (!guiding) return     // Navi I-090: ended while the route was asked for
        if (nr == null) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { roll.refuse(chain.filter { it !in before }) }
            chargeLog("charging on the way: the route over the new stops was refused, the stops stay as they were")
            notTaken(roll)
            return
        }
        // Navi I-067 (27.11.2026: "Er sagt ja sogar, ich soll über die A9 fahren. Nur irgendwann sagt er, da ist ein
        // Lader am Arsch der Welt, fahr doch da lang … er sollte die Standardroute nicht verwerfen"): a new stop is a
        // few minutes off the route, never a way over other roads - the route now and its stops stay, and those
        // chargers are not offered again on this trip
        val nowS = t.progress.durationRemaining
        val newS = nr.steps.sumOf { it.duration }
        val fresh = d.result?.links.orEmpty().filter { !it.cand.mandatory && it.cand.charger !in before }
        val allowedS = ChargeRouting.allowedExtraS(nowS, fresh.sumOf { it.cand.detourS }, fresh.size)
        // Navi I-105 (log of 06.12.2026: the stop ahead was out of reach, the charger before it thrown away for
        // 28 min against 27 allowed, the car came in with 6 %): a stop the car needs to get there at all is
        // taken, however far round - the limit holds for stops that only save time
        if (d.urgent && newS - nowS > allowedS) chargeLog("charging on the way: the route over the new stops %.0f min longer than the route now (allowed %.0f) - taken all the same, the stop ahead is out of reach"
            .format(java.util.Locale.ROOT, (newS - nowS) / 60, allowedS / 60))
        if (!d.urgent && newS - nowS > allowedS) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { roll.refuse(chain.filter { it !in before }) }
            chargeLog("charging on the way: the route over the new stops %.0f min longer than the route now (allowed %.0f) - the route and its stops stay"
                .format(java.util.Locale.ROOT, (newS - nowS) / 60, allowedS / 60))
            notTaken(roll)
            return
        }
        // I-189: off the screen's thread - a check planning holds the plan for a while, the map stood still meanwhile
        val nt = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            guidedTrack(nr, car).also { roll.retrack(it, driven, chain); roll.taken(before, soc, 0.0) }
        }
        NaviKeep.rollingRoute = nr; NaviKeep.rollingDriven = 0.0
        val timed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val rules = ChargePlanner.Rules.of(net.prototux.aare.Settings(context))
            val ownCh = ownAhead.mapNotNull { p -> ChargerIndex.get(context).near(p, OWN_CHARGER_M, 0).minByOrNull { GeoMath.metres(it.at, p) } }
            ChargeChain.solve(nt, ChargeCorridor.candidates(nt, { _, _, _ -> emptyList() }, rules, 0, chain + ownCh), car, soc, rules)
        }
        chargeStops = timed.stops()
        session.go(nr, simulate = testDrive)
        show(nr); drawRoute(nr); limits = null
        scope.launch { limits = NaviLimits.load(context, raw(nr), nr) }
        val next = timed.stops().firstOrNull()
        val text = next?.let { context.getString(net.prototux.aare.R.string.mate_navi_charge_moved, NaviTripPlan.chargerName(it.charger), Math.round(it.atM / 1000).toInt()) }
            ?: context.getString(net.prototux.aare.R.string.mate_navi_charge_none)
        // the driver asked for it: said whenever it comes (not only once the trip is under way, I-094)
        speaker.warn(next?.let { context.getString(net.prototux.aare.R.string.mate_navi_charge_moved_say, ChargeNetworks.name(it.charger.network) ?: it.charger.operator, Math.round(it.atM / 1000).toInt()) }
            ?: context.getString(net.prototux.aare.R.string.mate_navi_charge_none_say))
        chargeCheckLeft = null
        chargeCheck = NaviChargeWatch.Result(NaviChargeWatch.Verdict.MOVED, next?.arrivePercent ?: timed.arrivePercent, text)
        chargeLog("charging on the way: new route %.1f km over %s, 1 request".format(java.util.Locale.ROOT, nr.distance / 1000, timed.describe()))
    } finally {
        NaviChargeAsk.taking = false
    }
}

/** The stops proposed could not be taken: said and shown, the route stays. */
private fun NaviScreenState.notTaken(roll: ChargeRolling) {
    val text = context.getString(net.prototux.aare.R.string.mate_navi_ask_alt_none)
    speaker.warn(text)
    chargeCheckLeft = null
    chargeCheck = NaviChargeWatch.Result(NaviChargeWatch.Verdict.MOVED, roll.lastAsIs?.let { it.links.firstOrNull()?.arrive ?: it.arrivePercent } ?: 0.0, text)
}

/**
 * Navi L-077 (d) (06.12.2026: the car's own range said 10 km to spare at the next town, the planned charging stop was
 * passed on purpose, and the guidance said to turn round and drive back to it): a planned charging stop the car drove
 * past ([NaviChargeAskRules.PassWatch]) is dropped from the route by itself - no way back to it - and the next check
 * asks at once if the next stop or the destination is then probably out of reach. Not a stop taken out by the driver:
 * the plan on the way is not silenced for it (NaviKeep.noNewStops untouched).
 */
@Composable
internal fun NaviScreenState.PassedStops() {
    val watch = remember { NaviChargeAskRules.PassWatch() }
    val tried = remember { HashMap<String, Long>() }
    LaunchedEffect(guiding) {
        watch.clear(); tried.clear()
        // the guided route's line, made once per route (the watch tells a new route by it)
        var lineOf: uniffi.ferrostar.Route? = null; var line = emptyList<Position>()
        while (guiding) {
            kotlinx.coroutines.delay(PASS_LOOK_MS)
            val g = session.route.value ?: continue
            val t = session.state.value.tripState as? TripState.Navigating ?: continue
            val stops = chargeStops
            if (startedPending != null || stops.isEmpty()) continue
            if (lineOf !== g) { lineOf = g; line = raw(g) }
            val l = line
            val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
            val carM = g.distance - t.progress.distanceRemaining
            val waypoints = t.remainingWaypoints.map { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) }
            val skip = listOfNotNull(NaviKeep.atCharger.value?.charger, NaviKeep.stoppedAt.value?.charger)
            val passed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                // the planned stops still among the waypoints ahead, not reached, not the one the car stands at - each looked at
                stops.filter { st -> st.charger !in NaviKeep.visited && skip.none { it === st.charger } &&
                    waypoints.any { GeoMath.metres(it, st.charger.at) < NaviStops.STOP_MATCH_M } }
                    .filter { st ->
                        val key = NaviChargeAskRules.placeKey(st.charger.at)
                        watch.route(key, l, carM, here, st.charger.at)
                        watch.look(key, here, st.charger.at, NaviChargeAskRules.backThrough(l, here, st.charger.at))
                    }.firstOrNull()
            } ?: continue
            val key = NaviChargeAskRules.placeKey(passed.charger.at)
            val nowMs = android.os.SystemClock.elapsedRealtime()
            // once in a while only, should the route without it be refused (no net)
            if (tried[key]?.let { nowMs - it < STOP_GUARD_AGAIN_MS } == true) continue
            tried[key] = nowMs
            dropPassed(passed)
        }
    }
}

/**
 * Navi L-077 (d): the planned stop [st] driven past - out of the route (an own stop at it with it, once the route without
 * them is in), said, the plan looked at.
 */
internal fun NaviScreenState.dropPassed(st: ChargePlanner.Stop) {
    val c = st.charger
    val at = ownStops.filter { GeoMath.metres(it.first, c.at) < NaviTripPlan.OWN_AT_CHARGER_M }
    routeOver(chargeStops.filter { it.charger !== c }, "the planned stop ${NaviTripPlan.chargerName(c)} driven past" +
        (if (at.isNotEmpty()) " (an own stop at it)" else "") + " - dropped from the route, no way back to it; not a stop taken out by the driver",
        byDriver = false, without = at.toSet()) {
        // a question about that very stop is moot now
        if (NaviChargeAsk.shown.value?.problem?.at == NaviChargeAskRules.placeKey(c.at)) NaviChargeAsk.shown.value = null
        askAfterDrop = true
        speaker.warn(context.getString(net.prototux.aare.R.string.mate_navi_stop_passed_say, ChargeNetworks.name(c.network) ?: c.operator))
        saveTrip()
    }
}
