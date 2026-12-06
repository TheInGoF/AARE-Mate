// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.util.Log
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Route
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargeChain
import app.idmate.mate.navi.charge.ChargeCorridor
import app.idmate.mate.navi.charge.ChargeNetworks
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeRolling
import app.idmate.mate.navi.charge.ChargeRouting
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.charge.NaviChargeWatch
import app.idmate.mate.navi.charge.NaviChargers
import app.idmate.mate.navi.charge.NaviPace
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.guide.NaviRest
import app.idmate.mate.navi.route.IdmatePlan
import app.idmate.mate.navi.route.NaviRequests
import app.idmate.mate.navi.route.NaviResume
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.planOne
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.search.Places
import app.idmate.mate.navi.search.PlacesToIdmate
import app.idmate.mate.navi.vehicle.CarDataService
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

/** What the screen keeps doing about the trip while shown: offers to go on, keeps the trip, draws new routes, finds the chargers along, checks the charging plan on the way, takes destinations handed over (from MateNaviScreen, System E-061). */
@Composable
internal fun NaviScreenState.TripEffects(guided: uniffi.ferrostar.Route?, chargeRoute: uniffi.ferrostar.Route?, chargeAt: List<Position>, planningMap: Boolean) {
    LaunchedEffect(testDrive) {
        // Navi I-090: not while a trip is guided - what is kept then is that very trip (it was offered again after "beenden")
        resume = if (testDrive || guiding) null else NaviResume.load(context)
        resume?.let { Log.i(TAG, "resume offered: ${it.own.size} own stop(s), saved ${(System.currentTimeMillis() - it.atMillis) / 60_000} min ago") }
    }
    // Navi L-057 (IDMate L-017): a trip planned in IDmate's route tab and sent to the car - offered like a trip to go on
    // with, looked for at the start and every minute while nothing is guided
    LaunchedEffect(testDrive, NaviKeep.guiding.value) {
        if (testDrive) { fromIdmate = null; return@LaunchedEffect }
        // Navi L-065: the places for IDmate's planner, when they changed since or were sent a day ago
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PlacesToIdmate.send(context) }
        while (!NaviKeep.guiding.value) {
            val p = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { IdmatePlan.fetch(context) }
            if (p?.id != fromIdmate?.id) {
                fromIdmate = p
                p?.let { net.prototux.aare.DiagLog.add("navigation: a trip from IDmate's planner waits - ${it.stops} charging stop(s)", area = "NAVI") }
            }
            kotlinx.coroutines.delay(60_000)
        }
    }
    // "Letzte Ziele": pins without a name get their address from the map server's search while the list is open (O172)
    LaunchedEffect(panel) {
        if (panel != NaviStep.Recent) return@LaunchedEffect
        recentPins = NaviPins.loadPins(context)
        if (NaviPins.fillNames(context, context.getString(net.prototux.aare.R.string.places_on_map))) recentPins = NaviPins.loadPins(context)
    }
    LaunchedEffect(session) { session.simulated.warpFactor = SIM_WARP.toUInt() }
    LaunchedEffect(testDrive) {
        // a test drive: the map waits at the simulation's start, no real position shown (the picture tool checks this line)
        if (testDrive) Log.i(TAG, "position source: simulated (waiting at the test start)")
        else {
            live.reset(); Log.i(TAG, "position source: live (waiting for a fix)")
            // the map opens where the car was last, not at the test start in Berlin, until the first fix comes
            if (!guiding) runCatching { live.lastLocation() }.getOrNull()?.let { l ->
                camera.position = camera.position.copy(target = Position(longitude = l.longitude, latitude = l.latitude))
            }
        }
    }
    // the trip goes on by itself after a stop (19.11.2026: "dass nach einem Ladestopp die Route weiterläuft, inklusive
    // Wegstrecke, Linie"): a trip lost with the connection within [AUTO_RESUME_MS] is planned anew from here as soon as
    // the car's position is known - the preview's countdown starts it; the way driven and the time count on
    LaunchedEffect(resume, carAt != null, guiding) {
        val held = resume ?: return@LaunchedEffect
        if (testDrive || guiding || carAt == null) return@LaunchedEffect
        // Navi I-090 (02.12.2026: "je mehr Zwischenziele ich habe, desto öfters muss ich die stoppen"): only the trip as it
        // is kept on the device now - ended by the driver it is gone (the screen's own copy took it up again, over its old
        // stops, once per copy); a newer one (saved since) replaces the copy
        val r = NaviResume.current(context, held)
        if (r !== held) { resume = r; return@LaunchedEffect }
        if (r == null || NaviKeep.autoResumed == r.atMillis) return@LaunchedEffect
        if (System.currentTimeMillis() - r.atMillis > AUTO_RESUME_MS) return@LaunchedEffect
        NaviKeep.autoResumed = r.atMillis
        NaviKeep.continuing = true
        // Navi L-055: kept with its line (from 2.5.19 on) - on as it was, over the same stops; else planned anew from here
        if (r.line.size >= 2) { continueTrip(r); return@LaunchedEffect }
        net.prototux.aare.DiagLog.add("navigation: the trip goes on after the stop (saved ${(System.currentTimeMillis() - r.atMillis) / 60_000} min ago, ${r.own.size} own stop(s)) - planned anew from here", area = "NAVI")
        purpose = Purpose.NEW
        choose(r.place, r.own)
    }
    // Navi I-086: back to the map or the plan without a place picked - no stop is being replaced any more
    LaunchedEffect(panel) { if (panel == NaviStep.None || panel == NaviStep.Plan) replacingStop = null }
    // The first announcements of the route chosen in the preview are computed while it is looked at (18.11.2026, the
    // drive's log: "voice: the device's voice was not ready in 6 s, the phone's said ..." four times right after a
    // start - the voice had to be loaded first, so the phone's voice began the trip). Not while another trip is guided:
    // its own announcements are in the works then.
    LaunchedEffect(planned, guiding) {
        val r = planned ?: return@LaunchedEffect
        if (guiding) return@LaunchedEffect
        speaker.prepare(r.steps.asSequence().flatMap { st -> NaviKeep.spoken(st).asSequence().map { it.text } }.take(8).toList())
    }
    // the voice is NaviKeep's and lives on with the trip: not released here (it shut the speech down for the guidance
    // behind other areas, 16.11.2026); only quiet when nothing is guided
    DisposableEffect(speaker) { onDispose { if (!NaviKeep.guiding.value) speaker.stop() } }
    // the trip kept up to date for going on (L-055): a new route, stops moved, an own stop reached
    LaunchedEffect(guided, chargeStops, guiding) { if (guiding) saveTrip() }
    // Navi I-082 ("ob man vielleicht alle paar Minuten ein Backup machen sollte von der aktuellen Reiseplanung"): the trip
    // as it is kept every [BACKUP_MS] too - the own stops ahead, the speeds, the line and the time it was last seen
    LaunchedEffect(guiding) { while (guiding) { kotlinx.coroutines.delay(BACKUP_MS); saveTrip() } }
    // Navi I-082 ("mit wie viel Prozent ich dort abfahren sollte"): back on at the charging stop - the charge target kept
    // there at once, the minutes from the level now; till the trip is guided again and works it out live
    LaunchedEffect(resume, carAt != null, guiding) {
        if (guiding || testDrive) return@LaunchedEffect
        val r = resume ?: run { NaviKeep.keptTarget.value = null; return@LaunchedEffect }
        while (!guiding) {
            val here = carAt
            val kept = NaviResume.loadTarget(context)?.takeIf { here != null && GeoMath.metres(it.at, here) <= NaviResume.AT_STOP_M }
            val car = CarDataService.car(context)
            NaviKeep.keptTarget.value = kept?.let { k ->
                k.now(car?.socPercent) { from, to -> if (car != null) ChargePlanner.chargeMinutes(from, to, k.kw, car) else 0.0 } to
                    r.stops.minByOrNull { GeoMath.metres(it.charger.at, k.at) }?.takeIf { GeoMath.metres(it.charger.at, k.at) < 1.0 } }
            kotlinx.coroutines.delay(KEPT_TARGET_MS)
        }
    }
    // F1: a new route after leaving the old one - drawn, its limits loaded, the car glides on along it
    // Navi I-083 (29.11.2026: "er zeigt an, dass ich in 350 Metern rechts abbiegen muss, aber die Routenlinie auf der Map
    // geht einfach die Autobahn weiter geradeaus"): drawn whenever the guided route is not the one drawn - Ferrostar's count
    // of new routes starts at 0 again with each route Mate puts in (charging plan, faster route, new speeds), so the first
    // new routes after one were taken for seen and the turns followed a route the map did not show
    LaunchedEffect(session) {
        session.route.collect { r ->
            if (r == null || !guiding || r === NaviKeep.drawnFor) return@collect
            net.prototux.aare.DiagLog.add("route line: drawn anew for the guided route (%.1f km, new route %d)".format(java.util.Locale.ROOT, r.distance / 1000, session.reroutes), area = "NAVI")
            // the warning "new route" is said from NaviKeep, shown or not
            show(r)
            drawRoute(r)
            limits = null
            launch { limits = NaviLimits.load(context, raw(r), r) }
        }
    }
    // F5: chargers along the route shown - in the preview the chosen route and its stops, while guiding the guided one
    // System L-099 (23.11.2026: "ich wollte ja einen Reiseplaner alle gefilterten Ladestationen angezeigt bekommen, die in
    // meinem Netzwerk existieren … eventuell einen größeren Umweg in Kauf nehme … Mit Icon"): while planning (preview or
    // trip plan open) every charger of the driver's filter in a wide strip, otherwise the near strong ones as before
    LaunchedEffect(chargeRoute, chargeAt, planningMap) {
        val r = chargeRoute ?: run { chargerJson = null; chargerOthers = emptyList(); restJson = null; return@LaunchedEffect }
        val rules = ChargePlanner.Rules.of(net.prototux.aare.Settings(context))
        val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            if (planningMap) NaviChargers.along(raw(r), chargeAt, ChargerIndex.get(context)::near, NaviChargers.PLAN_M, rules.minKw,
                { c -> !rules.outside(c) }, NaviChargers.PLAN_MAX)
            else NaviChargers.along(raw(r), chargeAt, ChargerIndex.get(context)::near)
        }
        chargerJson = NaviChargers.geoJson(found.stops) to NaviChargers.geoJson(found.others.map { it.at })
        // networks chosen (e.g. only Tesla and IONITY): all of theirs, not only those along the route
        chargerOthers = if (planningMap && rules.preferred.isNotEmpty()) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            NaviChargers.ofNetworks(ChargerIndex.get(context).all(rules.minKw) { !rules.outside(it) }, chargeAt)
        } else found.others
        Log.i(TAG, "chargers on the map: ${found.stops.size} stops, ${found.others.size} others")
        val rest = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { NaviRest.along(context, raw(r)) }
        restJson = NaviChargers.geoJson(rest.filter { it.services }.map { it.at }) to NaviChargers.geoJson(rest.filter { !it.services }.map { it.at })
        Log.i(TAG, "rest stops on the map: ${rest.count { it.services }} service areas, ${rest.count { !it.services }} rest areas")
    }
    // Navi L-029 step F: the plan kept up to date with the real level (ChargeRolling); the stops change only when it is
    // worth it, then the route over the new ones is asked once, said and shown. A test drive with a set level has its
    // level made from the model (charged at the stops as planned), so that nothing moves for the level standing still.
    LaunchedEffect(guided, guiding) {
        chargeCheck = null; chargeCheckLeft = null
        val r = guided ?: return@LaunchedEffect
        if (!guiding) return@LaunchedEffect
        var simSoc: Double? = null; var simM = 0.0
        var paceMark = 0.0 to 0L
        var quietSaid = false
        while (true) {
            kotlinx.coroutines.delay(CHARGE_CHECK_MS)
            val car = CarDataService.car(context) ?: continue
            val t = session.state.value.tripState as? TripState.Navigating ?: continue
            val roll = NaviKeep.rolling ?: continue
            val driven = r.distance - t.progress.distanceRemaining
            // a route of its own on the way (left the route, a faster one taken): the plan goes on on it
            if (NaviKeep.rollingRoute !== r) {
                val prev = NaviKeep.rollingDriven
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { roll.retrack(guidedTrack(r, car), prev) }
                NaviKeep.rollingRoute = r; simM = 0.0
            }
            NaviKeep.rollingDriven = driven
            val soc = if (testDrive && CarDataService.debugSoc != null) {
                var lv = (simSoc ?: car.socPercent) - roll.modelUsed(simM, driven)
                chargeStops.filter { it.atM > simM && it.atM <= driven }.maxOfOrNull { it.leavePercent }?.let { lv = maxOf(lv, it) }
                simM = driven; simSoc = lv; lv
            } else car.socPercent
            val before = roll.chain
            // I-071: the speed really driven goes in with the time (not in a test drive: its clock runs faster), and on open
            // motorway without a limit it teaches the driver's own speed
            val nowMs = System.currentTimeMillis()
            if (!testDrive) {
                val (pm, pms) = paceMark
                if (pms > 0 && driven - pm >= 1_000 && nowMs > pms) {
                    val kmh = (driven - pm) / ((nowMs - pms) / 1000.0) * 3.6
                    if (limits?.takeIf { it.of(r) }?.along(driven) == NaviLimits.UNLIMITED) NaviPace.note(context, kmh, (driven - pm) / 1000)
                }
                paceMark = driven to nowMs
            }
            val d = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { roll.check(driven, soc, atMs = if (testDrive) null else nowMs) } ?: continue
            // the driver took stops out for this trip: none added or moved, no card asking for one - and said once in the
            // log, not at every check (Navi I-106: a warning every 2.5 min for the rest of the trip)
            if (NaviKeep.noNewStops && d.kind != ChargeRolling.Kind.KEEP) {
                if (d.kind == ChargeRolling.Kind.MOVE) roll.undo(before)
                // Navi I-110 (log 06.12.2026: at 9 % with the next charger out of reach this was all, the car came in at
                // 0 %): no stop is added, but a stop out of reach is shown - the card with "Neu planen"
                val low = d.kind == ChargeRolling.Kind.LOW || d.urgent
                if (low) chargeCheck = NaviChargeWatch.Result(NaviChargeWatch.Verdict.TOO_LOW,
                    roll.lastAsIs?.let { it.links.firstOrNull()?.arrive ?: it.arrivePercent } ?: 0.0)
                if (!quietSaid || low) chargeLog("charging on the way: left as it is - the driver took the stops out for this trip (${d.why})" +
                    (if (low) "; the next stop is out of reach - the card to plan anew shown" else "; not said again"))
                quietSaid = true
                continue
            }
            if (d.kind != ChargeRolling.Kind.KEEP || d.why.contains("waiting")) chargeLog("charging on the way: ${d.kind}, ${d.why}")
            // System I-094 (23.11.2026: "er braucht aber nicht beim Navi starten … sagen, dass der Ladestopp sich ändert"): right
            // after a route set on purpose (the start, the plan put in, a stop changed) the plan has only just been made -
            // no moving of stops in its first two minutes (the log of 22.11. had a move every 30 s right after the start)
            val sinceGo = android.os.SystemClock.elapsedRealtime() - session.goneAt
            if (d.kind == ChargeRolling.Kind.MOVE && sinceGo < ROLL_CALM_MS) {
                roll.undo(before)
                chargeLog("charging on the way: not moved %d s after the route was set - the plan has only just been made".format(sinceGo / 1000))
                continue
            }
            when (d.kind) {
                ChargeRolling.Kind.KEEP -> {
                    if (chargeCheck?.verdict == NaviChargeWatch.Verdict.TOO_LOW) chargeCheck = null
                    // the levels to charge to at the stops ahead, as the plan has them now (the card at the charger)
                    d.result?.links?.let { links -> chargeStops = chargeStops.map { st ->
                        links.firstOrNull { it.cand.charger === st.charger }?.let { l -> ChargePlanner.Stop(st.charger, st.atM, l.arrive, l.leave, l.minutes, l.overLimit) } ?: st } }
                }
                ChargeRolling.Kind.LOW -> chargeCheck = NaviChargeWatch.Result(NaviChargeWatch.Verdict.TOO_LOW,
                    d.result?.let { it.links.firstOrNull()?.arrive ?: it.arrivePercent } ?: 0.0)
                ChargeRolling.Kind.MOVE -> {
                    val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
                    val end = t.remainingWaypoints.lastOrNull()?.let { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) } ?: continue
                    // the driver's own stops still ahead stay, the planned chargers are the new ones
                    val ownAhead = ownStops.map { it.first }.filter { p -> t.remainingWaypoints.any { w ->
                        GeoMath.metres(Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat), p) < OWN_SNAP_M } }
                    val via = NaviStops.inOrder(raw(r), waypointsOver(ownAhead, d.chain.map { it.at }))
                    val nr = runCatching { session.planOne(NaviSession.Kind.FAST, here, end, via, RouteOptions.of(net.prototux.aare.Settings(context)),
                        d.chain.map { it.at }) }
                        .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }.getOrNull()
                    if (nr == null) {
                        roll.undo(before); roll.refuse(d.chain.filter { it !in before })
                        chargeLog("charging on the way: the route over the new stops was refused, the stops stay as they were")
                        continue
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
                        roll.undo(before); roll.refuse(d.chain.filter { it !in before })
                        chargeLog("charging on the way: the route over the new stops %.0f min longer than the route now (allowed %.0f) - the route and its stops stay"
                            .format(java.util.Locale.ROOT, (newS - nowS) / 60, allowedS / 60))
                        continue
                    }
                    val nt = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { guidedTrack(nr, car) }
                    roll.retrack(nt, driven, d.chain)
                    NaviKeep.rollingRoute = nr; NaviKeep.rollingDriven = 0.0; simM = 0.0
                    val timed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        val rules = ChargePlanner.Rules.of(net.prototux.aare.Settings(context))
                        val ownCh = ownAhead.mapNotNull { p -> ChargerIndex.get(context).near(p, OWN_CHARGER_M, 0).minByOrNull { GeoMath.metres(it.at, p) } }
                        ChargeChain.solve(nt, ChargeCorridor.candidates(nt, { _, _, _ -> emptyList() }, rules, 0, d.chain + ownCh), car, soc, rules)
                    }
                    chargeStops = timed.stops()
                    session.go(nr, simulate = testDrive)
                    show(nr); drawRoute(nr); limits = null
                    scope.launch { limits = NaviLimits.load(context, raw(nr), nr) }
                    val next = timed.stops().firstOrNull()
                    val text = next?.let { context.getString(net.prototux.aare.R.string.mate_navi_charge_moved, NaviTripPlan.chargerName(it.charger), Math.round(it.atM / 1000).toInt()) }
                        ?: context.getString(net.prototux.aare.R.string.mate_navi_charge_none)
                    // said only once the trip is under way (I-094); the card shows it in any case
                    if (sinceGo > ROLL_SAY_AFTER_MS) speaker.warn(next?.let { context.getString(net.prototux.aare.R.string.mate_navi_charge_moved_say, ChargeNetworks.name(it.charger.network) ?: it.charger.operator, Math.round(it.atM / 1000).toInt()) }
                        ?: context.getString(net.prototux.aare.R.string.mate_navi_charge_none_say))
                    chargeCheckLeft = null
                    chargeCheck = NaviChargeWatch.Result(NaviChargeWatch.Verdict.MOVED, next?.arrivePercent ?: timed.arrivePercent, text)
                    chargeLog("charging on the way: new route %.1f km over %s, 1 request".format(java.util.Locale.ROOT, nr.distance / 1000,
                        timed.describe()))
                }
            }
        }
    }
    // a destination handed over (spoken, or from another app): a place straight into the preview, a text into the search
    LaunchedEffect(Unit) {
        NaviRequests.pending.collect { r ->
            if (r == null) return@collect
            NaviRequests.take()
            purpose = Purpose.NEW
            val at = r.at
            if (at != null) choose(Places.Place("request", "", r.name ?: context.getString(net.prototux.aare.R.string.places_on_map),
                "", at.latitude, at.longitude))
            else { NaviDebug.searchQuery = r.query; panel = NaviStep.Search }
        }
    }
    // test hook for the drive in the desk window (debug builds): miss the next turn
    DisposableEffect(session) {
        // a test destination drives simulated from the test start, wherever Mate runs (never the real position in a picture)
        NaviDebug.goTo = { lat, lon -> scope.launch { purpose = Purpose.NEW; testDrive = true
            choose(Places.Place("mate-test-ziel", "mate-test", "mate-test Ziel", "", lat, lon)) } }
        NaviDebug.missTurn = { scope.launch { Log.i(TAG, "test: " + runCatching { session.missTurn() }.getOrElse { "failed: ${it.message}" }) } }
        NaviDebug.openSearch = { q -> scope.launch { NaviDebug.searchQuery = q; panel = NaviStep.Search } }
        NaviDebug.addStop = { lat, lon, name -> scope.launch { purpose = Purpose.STOP
            choose(Places.Place("mate-test-stop", "mate-test", name, "", lat, lon)) } }
        NaviDebug.live = { scope.launch { if (guiding) end() else { panel = NaviStep.None; dropPreview(); routeJson = null; drawnLine = emptyList() }; testDrive = false; Log.i(TAG, "test: live position") } }
        onDispose { NaviDebug.missTurn = null; NaviDebug.goTo = null; NaviDebug.openSearch = null; NaviDebug.live = null; NaviDebug.addStop = null }
    }
}
