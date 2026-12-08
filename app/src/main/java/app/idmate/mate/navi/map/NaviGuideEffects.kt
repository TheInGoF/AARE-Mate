// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.util.Log
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Route
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.idmate.mate.core.GeoMath
import app.idmate.mate.link.DashData
import app.idmate.mate.navi.charge.ChargeNetworks
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.NaviPace
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.guide.NaviSpeaker
import app.idmate.mate.navi.guide.NaviSpeedAlert
import app.idmate.mate.navi.guide.TripDone
import app.idmate.mate.navi.route.NaviResume
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.planOne
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.search.Places
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.navi.traffic.NaviTrafficSigns
import app.idmate.mate.navi.vehicle.CarDataService
import app.idmate.mate.navi.vehicle.EnergyModel
import app.idmate.mate.navi.vehicle.ModelRecords
import app.idmate.mate.navi.vehicle.NaviPreheat
import com.stadiamaps.ferrostar.core.NavigationState
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

/** What the screen watches while a trip is guided: warming the battery, the plan with the map's limits, travel speeds, planned stops off the route, the arrival (from MateNaviScreen, System E-061). */
@Composable
internal fun NaviScreenState.GuideEffects(guided: uniffi.ferrostar.Route?, trip: TripState.Navigating?, nav: NavigationState, aheadNow: List<NaviTraffic.Ahead>) {
    // the chargers the hint was said for already: said once each, also when it goes and comes back (a reading too old)
    val preheatSaid = remember { HashSet<Charger>() }
    val tripForWarm by androidx.compose.runtime.rememberUpdatedState(trip)
    // off the main thread: the charger's place along the route goes over all of its points (no stutter on the map)
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val watch = NaviPreheat.Watch()
        val seen = NaviPreheat.Seen()
        var heating: NaviPreheat.Heating? = null
        var preheatWhy = ""
        var lastAt = 0L
        while (true) {
            val bt = DashData.batteryCelsius(context)
            val out = DashData.outsideCelsius(context)
            val at = DashData.batteryAtMs(context)
            var heats = false
            // while charging the battery warms by the charge itself: no heating rate learned then, the watch starts anew
            if (DashData.charging(context)) { watch.reset(); seen.reset() }
            else if (bt != null && at > lastAt) {
                lastAt = at
                heats = seen.reading(bt, at, DashData.sourceOf(context, "t_batt"))
                // Navi I-074: a rate learned only while a heating is seen - the drive's own warming is no heater's rate
                val seenRate = watch.reading(bt, at, DashData.sourceOf(context, "t_batt"))
                // System L-128: every rise read, with how it came about and whether it was learned from
                if (seenRate != null) ModelRecords.heating(context, watch.last, seenRate, out, DashData.sourceOf(context, "t_batt"), heats || heating != null)
                seenRate?.takeIf { heats || heating != null }?.let { rate -> if (out != null) {
                    val r = NaviPreheat.Rates.of(context).learn(out, rate)
                    NaviPreheat.Rates.save(context, r)
                    net.prototux.aare.DiagLog.add("battery warm: %.2f K/min seen at %.0f °C outside - %s".format(java.util.Locale.ROOT, rate, out, r), area = "CHARGE")
                } }
            }
            val t = tripForWarm; val g = session.route.value; val roll = NaviKeep.rolling
            // the next stop and the minutes to it, for the heating seen (L-053)
            var ahead: Charger? = null; var minutesTo: Double? = null
            val next = if (t == null || g == null || roll == null || NaviKeep.rollingRoute !== g || testDrive) null else {
                val driven = g.distance - t.progress.distanceRemaining
                NaviKeep.stillToCharge(t).firstOrNull { it !== NaviKeep.atCharger.value }?.let { next ->
                    val toM = roll.alongM(next.charger)
                    if (toM > driven && next.charger.kw >= NaviPreheat.FAST_KW) { ahead = next.charger; minutesTo = roll.secondsBetween(driven, toM) / 60.0 }
                    // Navi L-052: the warming weighed for this stop - the levels there, the car, the least level at a charger
                    val stop = CarDataService.car(context)?.let { car -> NaviPreheat.Stop(car, next.arrivePercent, next.leavePercent,
                        ChargePlanner.Rules.of(net.prototux.aare.Settings(context)).atCharger) }
                    // Navi I-099: why the hint comes or not, into the diagnosis log when it changes (minutes rounded to five)
                    if (toM > driven) {
                        val said = NaviPreheat.why(bt, out, next.charger.kw, Math.round(roll.secondsBetween(driven, toM) / 300.0) * 5.0, NaviPreheat.Rates.of(context), stop)
                        if (said != preheatWhy) { preheatWhy = said; net.prototux.aare.DiagLog.add("battery warming: $said", area = "NAVI") }
                    }
                    if (toM <= driven) null
                    else NaviPreheat.advice(bt, out, next.charger.kw, roll.secondsBetween(driven, toM) / 60.0, NaviPreheat.Rates.of(context), stop)?.let { next.charger to it }
                }
            }
            // Navi L-053: the battery being heated for the next fast charger - seen once, then shown until the charger
            val c = ahead; val toMin = minutesTo
            if (heating != null && heating.charger !== c) heating = null
            // Navi I-074: the rise did not go on - no heating (any more)
            heating?.let { h -> if (bt != null && !NaviPreheat.stillHeating(h, bt, at)) {
                net.prototux.aare.DiagLog.add("battery warm: no heating any more - %.1f -> %.1f °C in %.0f min".format(java.util.Locale.ROOT,
                    h.fromC, bt, (at - h.sinceMs) / 60_000.0), area = "CHARGE")
                heating = null
            } }
            if (heats && c != null && heating == null && bt != null && toMin != null) {
                val rate = NaviPreheat.Rates.of(context).at(out)
                val hinted = (preheat?.takeIf { it.first === c } ?: next?.takeIf { it.first === c })?.second
                // the whole heating's energy, as said first: it stays while it heats (it was the remaining part, falling)
                val kwh = hinted?.kwh ?: NaviPreheat.heatingKwh(seen.fromC, minOf(NaviPreheat.TARGET_C, bt + rate * toMin), rate)
                heating = NaviPreheat.Heating(c, seen.fromC, seen.sinceMs, kwh, hinted?.targetC ?: NaviPreheat.TARGET_C)
                net.prototux.aare.DiagLog.add("battery warm: heating seen - %.1f -> %.1f °C in %.0f min, %.0f min to the %d kW charger; %s".format(java.util.Locale.ROOT,
                    seen.fromC, bt, (at - seen.sinceMs) / 60_000.0, toMin, c.kw, if (hinted != null) "after the hint" else "without a hint"), area = "CHARGE")
                if (hinted == null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    preheatFor = Triple(c, NaviPreheat.Advice(toMin, kwh, seen.fromC, NaviPreheat.TARGET_C), System.currentTimeMillis()) }
            }
            val h = heating
            val shown = if (h != null && bt != null && toMin != null) h.charger to NaviPreheat.heatingNow(h, bt, at, toMin, NaviPreheat.Rates.of(context).at(out)) else null
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { preheat = next; preheatHeat = shown }
            kotlinx.coroutines.delay(30_000)
        }
    } }
    // Navi I-071: the guided route's limits came in, or the works ahead changed - the plan on the way counts with them
    val worksKey = remember(NaviKeep.trafficAhead.value) { NaviKeep.trafficAhead.value.filter { NaviTraffic.shownKind(it) == 9 }.map { it.alongM.toInt() } }
    // Navi L-056: the speeds per stretch weighed anew (leaving a charging stop) - the plan on the way counts with them too
    val legsKey by NaviKeep.speedLegs
    LaunchedEffect(limits, worksKey, guided, legsKey) {
        val g = guided ?: return@LaunchedEffect
        val roll = NaviKeep.rolling ?: return@LaunchedEffect
        if (NaviKeep.rollingRoute !== g || testDrive) return@LaunchedEffect
        if (limits?.of(g) != true && worksKey.isEmpty()) return@LaunchedEffect
        val car = CarDataService.car(context) ?: return@LaunchedEffect
        val t = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { guidedTrack(g, car) }
        if (NaviKeep.rollingRoute === g) {
            roll.replaceTrack(t)
            chargeLog("charging on the way: the plan counts with the map's limits%s and %d road works ahead (I-071); on open motorway %s".format(
                java.util.Locale.ROOT, if (limits?.of(g) == true) "" else " (not loaded)", worksKey.size,
                legsKey?.let { "the advised speeds per stretch, " + it.describe() + (NaviPace.cruise(context)?.let { c ->
                    ", no faster than yours (%.0f km/h)".format(java.util.Locale.ROOT, c) } ?: "") }
                    ?: NaviPace.cruise(context)?.let { "your speed, %.0f km/h".format(java.util.Locale.ROOT, it) } ?: "the route's (your speed not learned yet)"))
        }
    }
    val leftNow by NaviKeep.leftCharger
    LaunchedEffect(leftNow) {
        // once per stop left (the screen shown anew runs this again; the key is not reset, that would end this run)
        val left = leftNow?.takeIf { it !== NaviKeep.leftWeighed } ?: return@LaunchedEffect
        NaviKeep.leftWeighed = left
        // Navi L-069 (04.12.2026: "nach dem Ladestopp hat er mich dann schon wieder über Braunschweig umgeleitet, was ich
        // überhaupt nicht verstanden habe"): the way round a closed road said again on leaving a charging stop, while
        // the closed road still lies between the car and the destination
        detourAgain?.let { say ->
            val car = carAt; val dest = target?.let { Position(longitude = it.lon, latitude = it.lat) }
            if (car != null && dest != null && app.idmate.mate.navi.route.NaviDetour.stillAhead(car, dest, session.closureLines.flatten())) speaker.warn(say)
            else detourAgain = null
        }
        // Navi L-058, L-059: a travel speed chosen for today, or a style of one speed, stays as it is
        if (NaviKeep.speedLegs.value == null || TravelSpeed.speeds(context).first.size < 2) return@LaunchedEffect
        reweighAhead(left.charger, "left the charging stop")
    }
    // Navi L-060: the choice holds for the journey, across midnight - kept alive while guiding, until six hours of rest
    LaunchedEffect(guiding) {
        TravelSpeed.touch(context)
        styleNow = TravelSpeed.style(context)
        while (guiding) { kotlinx.coroutines.delay(60_000); TravelSpeed.touch(context) }
    }
    // Navi I-075 (27.11.2026: "Ich wurde an der Ladestation vorbei navigiert … Er hat sie auch dort angezeigt und die war auch
    // eingeplant, aber die Route ging einfach die Autobahn weiter geradeaus … was dann, wenn ich mit 5 % auf der Autobahn
    // stehen bleibe?"): a planned charging stop ahead that the guided route does not go to - however the route came about
    // (a plan done on the way, a way round a jam or a closure, a waypoint taken in passing) - the route made over it at
    // once; looked at with every new route or plan and every 30 s
    val stopGuardAt = remember { HashMap<Charger, Long>() }
    LaunchedEffect(guided, chargeStops, guiding) {
        while (guiding) {
            val g = guided ?: break
            val t = session.state.value.tripState as? TripState.Navigating
            if (t != null && startedPending == null && chargeStops.isNotEmpty()) {
                val here = Position(longitude = t.userLocation.coordinates.lng, latitude = t.userLocation.coordinates.lat)
                val end = t.remainingWaypoints.lastOrNull()?.let { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) }
                if (end != null) {
                    val line = raw(g)
                    // ahead: not reached yet, and nearer the destination than the car
                    val ahead = chargeStops.filter { st -> st.charger !in NaviKeep.visited && st.charger !== NaviKeep.atCharger.value?.charger &&
                        GeoMath.metres(st.charger.at, end) < GeoMath.metres(here, end) - 500 }
                    val off = ahead.filter { NaviStops.offLineM(line, it.charger.at) > STOP_OFF_ROUTE_M }
                    val nowMs = android.os.SystemClock.elapsedRealtime()
                    val first = off.firstOrNull()
                    if (first != null && nowMs - (stopGuardAt[first.charger] ?: 0L) > STOP_GUARD_AGAIN_MS) {
                        stopGuardAt[first.charger] = nowMs
                        val name = NaviTripPlan.chargerName(first.charger)
                        val said = ChargeNetworks.name(first.charger.network) ?: first.charger.operator
                        net.prototux.aare.DiagLog.add("charging: the route does not go to the planned stop %s (%.1f km beside it) - made over it"
                            .format(java.util.Locale.ROOT, name, NaviStops.offLineM(line, first.charger.at) / 1000), net.prototux.aare.DiagLog.Level.ERROR, area = "CHARGE")
                        val ownAhead = ownStops.map { it.first }.filter { p -> t.remainingWaypoints.any { w ->
                            GeoMath.metres(Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat), p) < OWN_SNAP_M } }
                        val via = NaviStops.inOrder(line, waypointsOver(ownAhead, ahead.map { it.charger.at }))
                        val nr = runCatching { session.planOne(tripKind ?: NaviSession.Kind.FAST, here, end, via, RouteOptions.of(net.prototux.aare.Settings(context)),
                            ahead.map { it.charger.at }) }.onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }.getOrNull()
                        val reaches = nr != null && ahead.all { NaviStops.offLineM(raw(nr), it.charger.at) <= STOP_OFF_ROUTE_M }
                        if (nr != null && reaches && guiding) {
                            val car = CarDataService.car(context)
                            if (car != null) chargeStops = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                ChargePlanner.replay(guidedTrack(nr, car), car, car.socPercent, ahead.map { it.charger }, ChargePlanner.Rules.of(net.prototux.aare.Settings(context)))
                            }.stops
                            session.go(nr, simulate = testDrive)
                            show(nr); drawRoute(nr); limits = null
                            scope.launch { limits = NaviLimits.load(context, raw(nr), nr) }
                            startRolling(nr)
                            saveTrip()
                            net.prototux.aare.DiagLog.add("charging: new route %.1f km over the planned stop(s) %s".format(java.util.Locale.ROOT, nr.distance / 1000,
                                ahead.joinToString { NaviTripPlan.chargerName(it.charger) }), area = "CHARGE")
                            speaker.warn(context.getString(net.prototux.aare.R.string.mate_navi_stop_rerouted_say, said))
                        } else {
                            net.prototux.aare.DiagLog.add("charging: no route over the planned stop $name (" + (if (nr == null) "refused" else "it still goes past") + ") - said",
                                net.prototux.aare.DiagLog.Level.ERROR, area = "CHARGE")
                            speaker.warn(context.getString(net.prototux.aare.R.string.mate_navi_stop_off_route_say, said))
                        }
                    }
                }
            }
            kotlinx.coroutines.delay(STOP_GUARD_MS)
        }
    }
    // Navi L-077 (d): a planned charging stop driven past is dropped, no way back to it
    PassedStops()
    // Navi T-073, L-052: what came of a hint, for looking at it later - the battery at the charger against the plan
    val atChargerNow by NaviKeep.atCharger
    LaunchedEffect(atChargerNow) {
        val (c, a, at) = preheatFor ?: return@LaunchedEffect
        if (atChargerNow?.charger !== c) return@LaunchedEffect
        preheatFor = null
        val bt = DashData.batteryCelsius(context)
        net.prototux.aare.DiagLog.add("battery warm: at the charger %s (from %.0f °C, aimed at %.0f °C; hint %.0f min before, said %.0f min)".format(java.util.Locale.ROOT,
            bt?.let { "%.0f °C".format(java.util.Locale.ROOT, it) } ?: "unknown", a.fromC, a.targetC, (System.currentTimeMillis() - at) / 60_000.0, a.minutes), area = "CHARGE")
    }
    // said once per charger, as it appears
    LaunchedEffect(preheat?.first) {
        val (c, a) = preheat ?: return@LaunchedEffect
        if (c === preheatLeft || !preheatSaid.add(c)) return@LaunchedEffect
        // what the time rests on (I-065): the rate and how many warmings it was learned from, the reading's source and age
        val out = DashData.outsideCelsius(context)
        val age = (System.currentTimeMillis() - DashData.batteryAtMs(context)) / 60_000
        net.prototux.aare.DiagLog.add("battery warm: start now - %.0f °C, %.0f min to %.0f °C, about %.1f kWh, %d kW charger; at %s, outside %s, battery read %d min ago (%s)".format(java.util.Locale.ROOT,
            a.fromC, a.minutes, a.targetC, a.kwh, c.kw, NaviPreheat.Rates.of(context).said(out),
            out?.let { "%.0f °C".format(java.util.Locale.ROOT, it) } ?: "unknown", age, DashData.sourceOf(context, "t_batt") ?: "?") +
            (if (a.why.isNotEmpty()) "; weighed: ${a.why}" else ""), area = "CHARGE")
        preheatFor = Triple(c, a, System.currentTimeMillis())
        // a tone is enough, no words (22.11.2026: "Dafür muss er aber nicht unbedingt eine Navi-Ansage machen … sondern ein
        // Hinweiston würde reichen"); the hint itself blinks three times (NaviPreheatHint)
        if (voiceMode != NaviSpeaker.Mode.MUTE && !NaviKeep.away) NaviSpeedAlert.play(NaviSpeedAlert.Companion.Tone.DOUBLE, 0.8f, 1)
    }
    // "Fortsetzen": an own stop reached is dropped from what is kept, so going on does not lead back to it (put back
    // 17.11.2026 - it went missing when the car's displays moved to NaviKeep)
    LaunchedEffect(trip?.remainingWaypoints?.size) {
        val t = trip ?: return@LaunchedEffect
        if (testDrive || ownStops.isEmpty()) return@LaunchedEffect
        val left = ownStops.filter { (p, _) -> t.remainingWaypoints.any { w ->
            GeoMath.metres(Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat), p) < OWN_SNAP_M } }
        if (left.size != ownStops.size) { ownStops = left; saveTrip() }
    }
    // spoken from NaviKeep, shown or not
    LaunchedEffect(guiding) { if (!guiding) speaker.stop() }
    // what the guidance says, in the log until the manoeuvre card is drawn (step 4)
    val instruction = trip?.visualInstruction?.primaryContent?.text
    LaunchedEffect(instruction) {
        // the instruction as an argument, never in the pattern: a "%" in it would end the screen (I-191)
        if (instruction != null && trip != null) Log.i(TAG, "instruction: %s, next in %.0f m, %.0f m left"
            .format(java.util.Locale.ROOT, instruction, trip.progress.distanceToNextManeuver, trip.progress.distanceRemaining))
    }
    val arrived = nav.tripState is TripState.Complete
    LaunchedEffect(arrived) {
        if (!arrived) return@LaunchedEffect
        // the last stretch for the buffer (L-029 step D): what the model missed since the start or the last charging
        if (!testDrive) NaviKeep.rolling?.let { roll -> CarDataService.car(context)?.let { c ->
            roll.arrived(NaviKeep.rollingRoute?.distance ?: 0.0, c.socPercent) } }
        NaviKeep.rolling = null
        NaviKeep.speedLegs.value = null; NaviKeep.speedStep.value = null
        app.idmate.mate.navi.charge.NaviChargeAsk.reset()
        guiding = false
        val minutes = (android.os.SystemClock.elapsedRealtime() - startedAt) / 60_000.0
        // the way driven over all the trip's routes (a new route after a detour counted from where it began); the
        // planned length only when nothing was counted (a test start)
        val drivenKm = NaviKeep.drivenTotalM.doubleValue / 1000
        val km = if (drivenKm > 0.05) drivenKm else plannedKm
        val avg = if (minutes > 0) km / (minutes / 60.0) else 0.0
        val known = CarDataService.car(context)
        val car = known ?: EnergyModel.Car(capacityWh = 86_000, socPercent = 80.0, gtx = true)
        // the energy the battery gave (IDmate's level at the start and now), when it fell by enough to tell and nothing was
        // charged on the way; else Mate's energy model over the way driven at the average speed
        val startSoc = NaviKeep.startSoc
        val fell = if (known != null && startSoc != null) startSoc - known.socPercent else null
        val measured = fell?.takeIf { it >= MEASURED_MIN_PERCENT && chargeStops.isEmpty() }?.let { it / 100.0 * known!!.capacityWh / 1000.0 }
        val kwh = measured ?: (EnergyModel.tripW(avg, car) * (minutes / 60.0) / 1000.0)
        chargeLog("trip: %.1f km driven (%.1f km on the last route), %.0f min, %.1f kWh %s".format(java.util.Locale.ROOT, km, plannedKm, minutes, kwh,
            if (measured != null) "from the level %.0f -> %.0f %%".format(java.util.Locale.ROOT, startSoc, known?.socPercent) else "from the model"))
        kotlinx.coroutines.delay(ARRIVAL_DELAY_MS)
        done = TripDone(minutes, km, kwh, estimated = measured == null && known?.curve == null,
            name = target?.name?.takeIf { it != context.getString(net.prototux.aare.R.string.places_on_map) })
        // no more gliding after the arrival: the loop ran on at the map's rate with no positions (16.11.2026); the line
        // goes with it (it stayed on the map under the arrival card)
        drawnLine = emptyList(); routeJson = null
        Log.i(TAG, "arrived: glide stopped")
        val onMap = context.getString(net.prototux.aare.R.string.places_on_map)
        // a test drive leaves nothing behind (16.11.2026: "Letzte Ziele" held six "mate-test Ziel")
        if (!testDrive) {
            destination?.let { pins = NaviPins.add(context, it, target?.name?.takeIf { n -> n != onMap } ?: "") }
            // a visit to one of the user's places counts for its list's "most visited of late" (O169)
            destination?.let { Places.noteArrival(context, it.latitude, it.longitude) }
        }
        NaviResume.clear(context)
        Log.i(TAG, "arrived after %.1f min, %.1f km".format(minutes, km))
    }
    // a sign on the strip right at a charging stop (19.11.2026: "Ladestops als Durchfahrtsverbot angezeigt"): which
    // message it is, once each, so the next drive's log tells whether TomTom reports the charger's place itself
    val signsLogged = remember { mutableSetOf<String>() }
    LaunchedEffect(aheadNow, chargeStops) {
        // every closure (lane or road) TomTom reports on or beside the route, once: its words, whether it runs along our way
        for (a in aheadNow) if ((a.incident.kind == 7 || a.incident.kind == 8 || a.incident.kind == 9) &&
            signsLogged.add("c${a.incident.kind}@${a.incident.start.latitude},${a.incident.start.longitude}"))
            chargeLog("strip: %s (TomTom kind %d) at %.1f km of the route, %s - \"%s\"".format(java.util.Locale.ROOT, NaviTrafficSigns.word(context, a.incident.kind),
                a.incident.kind, a.alongM / 1000, if (!NaviTraffic.onOurWay(a)) "beside it (a ramp, a service area), not shown"
                    else if (NaviTraffic.shownKind(a) == 9 && a.incident.kind != 9) "on our way, shown as road works" else "on our way, shown", a.incident.text.take(120)))
        for (a in aheadNow) for (st in chargeStops) {
            val d = GeoMath.metres(a.incident.start, st.charger.at)
            if (d < 500 && signsLogged.add("${a.incident.kind}@${a.incident.start.latitude},${a.incident.start.longitude}"))
                chargeLog("strip: %s (TomTom kind %d) %.0f m from the charging stop %s".format(java.util.Locale.ROOT,
                    NaviTrafficSigns.word(context, a.incident.kind), a.incident.kind, d, NaviTripPlan.chargerName(st.charger)))
        }
    }
}
