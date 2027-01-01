// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.runtime.collectAsState
import android.util.Log
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.Route
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import app.idmate.mate.core.GeoMath
import app.idmate.mate.link.DashData
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.NaviCharge
import app.idmate.mate.navi.guide.CarFixes
import app.idmate.mate.navi.guide.NaviEta
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.guide.NaviSpeed
import app.idmate.mate.navi.guide.NaviSpeedSource
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.navi.vehicle.CarDataService
import kotlin.math.roundToLong
import uniffi.ferrostar.TripState

/** Bottom left while guiding: the controls, the battery on arrival, the speed with the limit and the advice, arrival and what is left (from MateNaviScreen, System E-061). */
@Composable
internal fun BoxScope.NaviTripTiles(st: NaviScreenState, guided: uniffi.ferrostar.Route?, trip: TripState.Navigating?, glide: Glide?, carState: net.prototux.aare.car.CarData.State,
    stopMarks: List<NaviStops.Mark>, jams: List<NaviTraffic.Jam>, chargingAheadS: Double) {
    with<NaviScreenState, Unit>(st) {
        // own speed and the limit above the controls at the bottom left (wish of 16.11.2026); the limit a placeholder for now
        val ahead = if (trip == null || stopMarks.isEmpty()) null else guided?.let { r ->
            NaviStops.next(stopMarks, r.distance - trip.progress.distanceRemaining, NaviWayTime.wholeS(r) - NaviWayTime.leftS(trip))
        }
        val aheadCharger = ahead != null && chargeStops.any { GeoMath.metres(it.charger.at, ahead.mark.at) < NaviStops.STOP_MATCH_M }
        // O237: inside a jam, the time to its end and how far it still goes
        val jamLeft = guided?.let { g -> trip?.let { t -> val d = g.distance - t.progress.distanceRemaining
            jams.firstNotNullOfOrNull { j -> j.leftS(d, freeMs(g, d))?.let { it to (j.toM - d) } } } }
        if (trip != null) {
            val covered = net.prototux.aare.host.templates.LocalCarBottomInset.current
            // the speed the car reports first (its sensor - the desk window's setting there), then the location's, only then
            // the estimate along the line (smoothed: it jumped). It showed the simulation's estimate before (16.11.2026).
            val carSpeed = carState.speed?.takeIf { System.currentTimeMillis() - it.atMillis < 3000 }?.value?.metersPerSecond?.toDouble()
            // while the simulation drives, its own speed: the desk window's car stands at 0 and the tile said 0 on the move
            // (16.11.2026: "bleiben hängen weil wir aktuell keine geschwindigkeit simmulieren?")
            val simSpeed = if (session.simulating) glide?.smoothSpeedMs?.let { it / SIM_WARP } else null
            // the GPS's speed while the car's fix is good (enough satellites), the speedometer's in a tunnel (System L-088)
            val fix = CarFixes.last.collectAsState().value
            val sats = carState.satellites
            val picked = NaviSpeedSource.pick(CarFixes.gpsSpeedMs(), CarFixes.ageMs(), sats?.value?.inUse,
                sats?.let { System.currentTimeMillis() - it.atMillis } ?: Long.MAX_VALUE, fix?.takeIf { it.hasAccuracy() }?.accuracy, carSpeed)
            val speedFrom = if (NaviDebug.speedKmh != null || simSpeed != null) null else picked?.second
            val kmh = (NaviDebug.speedKmh ?: simSpeed ?: picked?.first ?: trip.userLocation.speed?.value ?: glide?.smoothSpeedMs)?.let { it * 3.6 }
            // the battery on arrival above it (O170): once per position is enough
            // with the charge of the planned stops not reached yet: a charger still among the waypoints ahead (also after a
            // new route) - before, the tile showed 0 % and the plus pole on a route that charges twice (16.11.2026)
            // the plan's own model where its rolling check runs on this route (weather, heights, what the car took): the
            // tile and the plan say the same (19.11.2026: the tile drifted from 20 to 40 % while a new plan said 6 %)
            val rollNow = NaviKeep.rolling?.takeIf { guided != null && NaviKeep.rollingRoute === guided && !testDrive }
            // Navi I-084: with the level now (it rises while charging) and the charge target at a stop the car stands at
            val socNow = CarDataService.car(context)?.socPercent?.roundToLong()
            val arrival = remember(trip.progress.distanceRemaining.roundToLong() / 50, chargeStops, NaviKeep.atCharger.value, rollNow, socNow,
                NaviKeep.stoppedAt.value, NaviKeep.chargeTarget.value?.percent?.roundToLong(), NaviKeep.arriveLeast, NaviKeep.arriveWanted) {
                val ahead = NaviKeep.stillToCharge(trip)
                val charged = ahead.sumOf { it.leavePercent - it.arrivePercent }
                // Navi L-079: a charge is needed below the trip's least level; below what the driver wants there, a frame only
                val (least, wanted) = NaviCharge.tripLevels(context)
                val car = CarDataService.car(context)
                val g = guided
                if (rollNow != null && car != null && g != null) {
                    val driven = g.distance - trip.progress.distanceRemaining
                    // each stop charging up to its level (the one the car stands at: what is left to charge, not all of it again)
                    val p = levelsNow(trip, g)?.invoke(rollNow.endM) ?: (rollNow.levelAt(driven, car.socPercent, rollNow.endM) + charged)
                    NaviCharge.Arrival(p, p < least, spread = rollNow.spreadAt(driven, car.socPercent, rollNow.endM), low = p < wanted)
                } else NaviCharge.arrival(context, trip.remainingSteps, trip.progress.distanceToNextManeuver, least, charged, wanted)
            }
            SideEffect { arrivalNow = arrival }
            // the tile: the level at the next charging stop while one is ahead (not the one the car charges at now), the
            // destination's after the last; the trip plan keeps the destination's (arrivalNow)
            val tileArrival = remember(trip.progress.distanceRemaining.roundToLong() / 50, chargeStops, NaviKeep.atCharger.value, stopMarks, arrival, rollNow,
                socNow, NaviKeep.stoppedAt.value) {
                val g = guided
                val next = NaviKeep.stillToCharge(trip).firstOrNull { it !== NaviKeep.atCharger.value }
                val mark = next?.let { st -> stopMarks.firstOrNull { GeoMath.metres(it.at, st.charger.at) < NaviStops.STOP_MATCH_M } }
                val driven = g?.let { it.distance - trip.progress.distanceRemaining }
                val car = CarDataService.car(context)
                if (next != null && rollNow != null && car != null && driven != null && rollNow.alongM(next.charger) > driven) {
                    val at = rollNow.alongM(next.charger)
                    // Navi I-084: standing at a charging stop, with what it still charges there
                    val p = levelsNow(trip, g!!)?.invoke(at) ?: rollNow.levelAt(driven, car.socPercent, at)
                    NaviCharge.Arrival(p, p < NaviCharge.chargerWarnPercent(context), atCharger = true, spread = rollNow.spreadAt(driven, car.socPercent, at))
                } else if (mark != null && driven != null && mark.metres > driven)
                    NaviCharge.arrivalAtCharger(context, trip.remainingSteps, trip.progress.distanceToNextManeuver, mark.metres - driven,
                        NaviCharge.chargerWarnPercent(context)) ?: arrival
                else arrival
            }
            // each whole percent the tile changes, into the log with what it was counted from (19.11.2026: "Nur bei der
            // laufenden Route wird die Ankunftsenergie nicht nachgezogen an den aktuellen SoC" - to see which it is)
            // Navi L-056: the speed recommended on this stretch (to the next charging stop, or the destination), and Tesla's
            // way when that stop comes into doubt: one step slower, 110 and then 100, held until the stop
            val legsNow = NaviKeep.speedLegs.value
            val nextAt = NaviKeep.stillToCharge(trip).firstOrNull { it !== NaviKeep.atCharger.value }?.charger?.at
            val stepNow = NaviKeep.speedStep.value?.takeIf { (at, _) -> if (at == null) nextAt == null else nextAt != null && GeoMath.metres(at, nextAt) < 150 }
            val adviseKmh = legsNow?.before(nextAt)?.let { base -> stepNow?.second?.let { minOf(it, base) } ?: base }
            // the route of the moment, since when (a new one settles first)
            val routeSince = remember(guided) { android.os.SystemClock.elapsedRealtime() }
            // since when the stop is in doubt without a break (Navi I-072: not on one look)
            val doubtSince = remember(nextAt, guided) { longArrayOf(0L) }
            // Navi I-110: since when the stop is out of reach even at the slowest step, and the level the last warning named
            val lowSince = remember(nextAt, guided) { longArrayOf(0L) }
            val lowSaid = remember(nextAt, guided) { doubleArrayOf(Double.NaN) }
            LaunchedEffect(tileArrival?.percent?.roundToLong(), nextAt, legsNow, guided) {
                val l = legsNow ?: return@LaunchedEffect
                val t = tileArrival ?: return@LaunchedEffect
                val car = CarDataService.car(context) ?: return@LaunchedEffect
                if (testDrive || (nextAt != null) != t.atCharger) return@LaunchedEffect
                // Navi I-072 ("unbegrenzt, 150 laut Navi … und ich bekomme die Ansage, ich soll 100 fahren"): started before
                // the charging plan was done, the route did not have its stop yet - the destination's level without that
                // charge (-4 %) made 100 at once. Only with the plan's own reckoning on this route, every stop ahead on it, the
                // route settled, and the stop in doubt for a while
                val g = guided ?: return@LaunchedEffect
                val driven = g.distance - trip.progress.distanceRemaining
                val now = android.os.SystemClock.elapsedRealtime()
                val missing = nextAt == null && chargeStops.any { it.atM > driven + 500 }
                if (rollNow == null || startedPending != null || missing || now - routeSince < ChargeSpeed.STEP_SETTLE_MS) { doubtSince[0] = 0L; return@LaunchedEffect }
                val base = l.before(nextAt)
                val held = stepNow?.second ?: base
                val used = car.socPercent - t.percent
                val least = minOf(NaviCharge.chargerWarnPercent(context), ChargeSpeed.STEP_AT_PERCENT)
                val step = ChargeSpeed.stepDown(held, least) { v -> car.socPercent - used * ChargeSpeed.energyRatio(base, v, car) }
                if (step == null || step >= held) {
                    doubtSince[0] = 0L
                    // Navi I-110 (log 06.12.2026: IONITY taken out at 21 %, the tile said 3 % at the next charger, 100 was
                    // advised already - nothing more was said, the car came in at 0 %): no slower step left and still below
                    // the least level - said and the card to plan anew, once, again 3 points lower
                    if (t.percent >= least) { lowSince[0] = 0L; return@LaunchedEffect }
                    if (lowSince[0] == 0L) lowSince[0] = now
                    val lowWait = ChargeSpeed.STEP_HOLD_MS - (now - lowSince[0])
                    if (lowWait > 0) kotlinx.coroutines.delay(lowWait)
                    if (!lowSaid[0].isNaN() && t.percent > lowSaid[0] - LOW_AGAIN_PERCENT) return@LaunchedEffect
                    lowSaid[0] = t.percent
                    chargeCheck = app.idmate.mate.navi.charge.NaviChargeWatch.Result(app.idmate.mate.navi.charge.NaviChargeWatch.Verdict.TOO_LOW, t.percent)
                    chargeLog("charging: %.1f %% on arrival at the %s even at %d km/h - below %.0f %%; said, a stop before it advised".format(java.util.Locale.ROOT,
                        t.percent, if (nextAt != null) "next charger" else "destination", held, least), net.prototux.aare.DiagLog.Level.WARN)
                    speaker.warn(context.getString(net.prototux.aare.R.string.mate_navi_charge_low_say, kotlin.math.round(t.percent).toInt().coerceAtLeast(0)))
                    return@LaunchedEffect
                }
                lowSince[0] = 0L
                if (doubtSince[0] == 0L) doubtSince[0] = now
                // the rest of the hold waited out here: a level back above it (a new run of this, the tile changed) starts afresh
                val wait = ChargeSpeed.STEP_HOLD_MS - (now - doubtSince[0])
                if (wait > 0) kotlinx.coroutines.delay(wait)
                NaviKeep.speedStep.value = nextAt to step
                chargeLog("charging: %.1f %% on arrival at the %s at %d km/h - below %.0f %%; advised %d km/h until there".format(java.util.Locale.ROOT,
                    t.percent, if (nextAt != null) "next charger" else "destination", held, least, step))
                speaker.warn(context.getString(net.prototux.aare.R.string.mate_navi_speed_step_down_say, step))
            }
            LaunchedEffect(tileArrival?.percent?.roundToLong(), tileArrival?.atCharger) {
                val t = tileArrival ?: return@LaunchedEffect
                val car = CarDataService.car(context)
                val age = (System.currentTimeMillis() - DashData.socAtMs(context)) / 60_000
                net.prototux.aare.DiagLog.add("charging: tile %.0f %%%s at the %s - level now %s (IDmate's reading %d min old), %.1f km left on the route"
                    .format(java.util.Locale.ROOT, t.percent, t.spread?.let { " ± %.1f".format(java.util.Locale.ROOT, it) } ?: "", if (t.atCharger) "next charger" else "destination",
                        car?.let { "%.1f %%".format(java.util.Locale.ROOT, it.socPercent) } ?: "unknown", age, trip.progress.distanceRemaining / 1000), area = "CHARGE")
            }
            androidx.compose.foundation.layout.Column(Modifier.align(Alignment.BottomStart).padding(start = TILES_START, bottom = covered + TILES_BOTTOM),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                // ending the route at the driver's side, not only behind the tile of what is left (O179)
                // not while a panel is open: the menu has its own "Navigation beenden" (16.11.2026: "beenden oder beenden. ist auch doppelt")
                androidx.compose.animation.AnimatedVisibility(controlsShown && panel == NaviStep.None, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CancelButton(Modifier.heightIn(min = 64.dp), label = net.prototux.aare.R.string.mate_navi_menu_end) { end() }
                        Spacer(Modifier.width(12.dp))
                        // back to the car at once, without waiting for the glide back
                        if (!mapFollow.following) { RecenterButton { mapFollow.recenter() }; Spacer(Modifier.width(12.dp)) }
                        // the voice on or off (F4, as Google's loudspeaker button), beside "Navigation beenden" at the driver's side
                        VoiceButton(voiceMode) { voiceMode = voiceMode.next(); speaker.mode = voiceMode }
                    }
                }
                // by the distance driven along the guided route (Ferrostar's progress), not by the nearest point (the tunnel)
                val driven = guided?.let { it.distance - trip.progress.distanceRemaining }
                // only the guided route's own limits (Navi I-069: an earlier route's came in late and were read on this one)
                val limit = remember(driven?.let { (it / 5).roundToLong() }, limits, guided) { driven?.let { limits?.takeIf { l -> l.of(guided) }?.along(it) } }
                // for tests without a picture: each change of the sign, with where along the route
                // into the diagnosis log too, with where along the route and how fast the car went (18.11.2026: "in der Stadt ...
                // immer noch 130 angezeigt, obwohl die Stadtautobahn schon auf 80 runtergesetzt war ... bei 50 hat er das aber
                // erst 200 Meter später übernommen ... Vielleicht sollte man das auch mitloggen") - to tell late data from a late sign
                LaunchedEffect(limit) {
                    Log.i(TAG, "speed limit: ${limit ?: "none"} at %.0f m".format(driven ?: 0.0))
                    if (driven != null) net.prototux.aare.DiagLog.add("speed limit: now ${when (limit) { null -> "unknown"; NaviLimits.UNLIMITED -> "none (motorway)"; else -> "$limit km/h" }}" +
                        // no position (I-188: 272 lines of it made the whole drive's track): the route's km tell where
                        " at %.2f km of the route, the car at %s".format(java.util.Locale.ROOT, driven / 1000,
                            kmh?.let { "%.0f km/h".format(java.util.Locale.ROOT, it) } ?: "unknown speed"))
                }
                // not under an open panel (16.11.2026, a new preview while guiding: the tiles covered "Abbrechen", and
                // "am Ziel" stood twice); the warnings below go on
                androidx.compose.animation.AnimatedVisibility(panel == NaviStep.None, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
                    // Navi I-114: how far these tiles reach into the map - the camera holds the car clear of them (the
                    // controls above come and go with a touch and are not counted: the map would sway with them)
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    var tiles by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
                    // set anew when the bar below changes its height too, not only when the tiles change theirs
                    androidx.compose.runtime.SideEffect {
                        val reach = with(density) { androidx.compose.ui.unit.DpSize(TILES_START + tiles.width.toDp(), covered + TILES_BOTTOM + tiles.height.toDp()) }
                        if (tiles != androidx.compose.ui.unit.IntSize.Zero && tilesReach != reach) tilesReach = reach
                    }
                    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { tilesReach = androidx.compose.ui.unit.DpSize.Zero } }
                    androidx.compose.foundation.layout.Column(Modifier.onSizeChanged { tiles = it }, verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                        // the charge at the destination and the speed, below them arrival, time and way left at the driver's side
                        // (18.11.2026: "Ankunft, Uhrzeit, Restzeit ... Restweg ... links ... dann hat man das mehr im Blick als
                        // Fahrer"; Navi L-033, 19.11.2026: "schieben wir den Balken mit den 3 Angaben unter die anderen beiden
                        // Felder. Dann sieht das aufgeräumter aus"); a tap on the bar opens the trip plan - its key says so (System L-147 V5)
                        // a combustion car: no battery tile (18.11.2026)
                        NaviSpeed(kmh, limit, Modifier, speedFrom, adviseKmh, onAdviceHold = { speedChooser = true },
                            // Navi L-027: not in a test drive - nobody saw a sign there
                            onSign = limits?.takeIf { it.of(guided) && !testDrive && driven != null }?.let { l -> { speedChooser = false; signPlace = l.placeAt(driven!!) } }) { beat }
                        NaviEta(trip.progress.distanceRemaining, NaviWayTime.leftS(trip) + chargingAheadS, Modifier,
                            ahead, aheadCharger, jamLeft,
                            // Navi L-073: the level on arrival in this tile, not in one of its own; a combustion car has none
                            charge = tileArrival.takeIf { !net.prototux.aare.Settings(context).combustion }, planKey = true) { panel = NaviStep.Plan }
                    }
                }
                // O193/O194: the tone over the limit comes from NaviKeep, shown or not
            }
        }
    }
}

/** Where the tiles stand: from the map's left edge, and above what the controls cover. */
internal val TILES_START = 20.dp
internal val TILES_BOTTOM = 12.dp

/** Navi I-110: the warning that the battery does not reach the next stop comes again when the level there fell by this. */
private const val LOW_AGAIN_PERCENT = 3.0
