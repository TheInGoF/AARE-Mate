// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.idmate.mate.debug.ShellDebug
import app.idmate.mate.navi.charge.ChargeTargetCard
import app.idmate.mate.navi.charge.NaviChargeAsk
import app.idmate.mate.navi.charge.NaviChargeAskCard
import app.idmate.mate.navi.charge.NaviChargeAskRules
import app.idmate.mate.navi.charge.NaviAtCharger
import app.idmate.mate.navi.charge.NaviChargeHint
import app.idmate.mate.navi.charge.NaviPreheatHint
import app.idmate.mate.navi.charge.NaviRerouteHint
import app.idmate.mate.navi.charge.NaviTrafficHint
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.leaveFaster
import app.idmate.mate.navi.guide.NaviTravelSpeedCard
import app.idmate.mate.navi.guide.SignFixCard
import app.idmate.mate.navi.guide.minutesText
import app.idmate.mate.navi.route.LocalNaviShare
import app.idmate.mate.navi.route.NaviRouteStrip
import app.idmate.mate.navi.route.NaviServer
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.traffic.NaviFasterCompare
import app.idmate.mate.navi.traffic.NaviFasterHint
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.theme.Mate
import kotlin.math.roundToLong
import uniffi.ferrostar.TripState

/** Top right while guiding: the route strip, the cards at a charger, the hints (faster route, off the route, traffic, charging plan, warming); the map's credits (from MateNaviScreen, System E-061). */
@Composable
internal fun BoxScope.NaviHints(st: NaviScreenState, guided: uniffi.ferrostar.Route?, trip: TripState.Navigating?, stopMarks: List<NaviStops.Mark>, jams: List<NaviTraffic.Jam>, chargingAheadS: Double, trafficShown: Boolean) {
    with<NaviScreenState, Unit>(st) {
        // the route as a strip (18.11.2026): at a quarter of the screen instead of the map (drawn last, below), at full
        // width, 3/4 and 2/3 slim and without labels along the right edge - under the hint cards there
        val stripG = guided
        val share = LocalNaviShare.current
        val stripData = if ((share < 0.3f || share >= 0.6f) && trip != null && stripG != null) {
            val routeS = NaviWayTime.wholeS(stripG)
            val drivenM = stripG.distance - trip.progress.distanceRemaining
            val rows = remember(trip.progress.distanceRemaining.roundToLong() / 100, stopMarks, chargeStops, ownStops, arrivalNow?.percent?.roundToLong(),
                NaviKeep.stoppedAt.value, System.currentTimeMillis() / TIMES_MS) {
                NaviTripPlan.rows(stopMarks, chargeStops, ownStops, drivenM, routeS - NaviWayTime.leftS(trip),
                    stripG.distance, routeS, System.currentTimeMillis(), target?.name.orEmpty(), arrivalNow?.percent, ferries = NaviTripPlan.ferries(stripG),
                    vias = session.viasOf(stripG), levelAt = levelsNow(trip, stripG), waitS = waitHereS())
            }
            // each jam ahead in metres from here, its level from how much slower it is than free flow
            val stripJams = jams.map { j ->
                val freeS = (j.toM - j.fromM) / freeMs(stripG, j.midM).coerceAtLeast(1.0)
                val slow = (freeS + j.delayS) / freeS.coerceAtLeast(1.0)
                Triple(j.fromM - drivenM, j.toM - drivenM, when { slow < 1.5 -> 0; slow < 2.5 -> 1; slow < 5 -> 2; else -> 3 })
            }
            rows to stripJams
        } else null
        // road works, closures, accidents ahead (jams are coloured on the line already): their signs on the strip
        val stripIncidents = if (stripData != null && stripG != null && trip != null) {
            val d = stripG.distance - trip.progress.distanceRemaining
            // a "closed" stretch the route runs through is road works with the traffic switched over or narrowed (as on the
            // map, I-043) - its sign on the strip too (Navi I-070, 27.11.2026: "er zeigt die Baustelle gar nicht mehr an,
            // auf der Route und auf dem Wegstrahl"; TomTom gave the A9's works as "Gesperrt")
            // ahead or still around the car (a long stretch of works the car is in, I-070), with where it ends
            NaviKeep.trafficAhead.value.filter { it.incident.kind != 6 && maxOf(it.endM, it.alongM) > d && NaviTraffic.onOurWay(it) }
                .map { Triple(it.alongM - d, maxOf(it.endM, it.alongM + 100) - d, NaviTraffic.shownKind(it)) }
        } else emptyList()
        // the whole height of the screen, with some room above and below (19.11.2026: "Der Wegstrahl, der kann ruhig die
        // komplette Höhe des Displays mit Abständen einnehmen, damit er ein wenig detaillierter dargestellt wird, wenn
        // mehrere Sachen auf der Route passieren sollten"); the hint cards top right move aside for it
        val slimStrip = stripData != null && share >= 0.6f && panel == NaviStep.None && trip != null
        val hintMod = Modifier.align(Alignment.TopEnd).padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = if (slimStrip) STRIP_ROOM else 16.dp).widthIn(max = 620.dp)
        if (slimStrip && stripData != null && trip != null)
            NaviRouteStrip(stripData.first, stripData.second, trip.progress.distanceRemaining, 0.0,
                Modifier.align(Alignment.TopEnd).padding(top = 20.dp, end = 10.dp,
                    bottom = net.prototux.aare.host.templates.LocalCarBottomInset.current + 40.dp).fillMaxHeight(), labels = false,
                totalM = stripG?.distance ?: trip.progress.distanceRemaining, incidents = stripIncidents)
        // Navi I-082: back on at a charging stop, before the trip is guided again - the charge target kept there
        if (trip == null && panel == NaviStep.None) NaviKeep.keptTarget.value?.let { (tg, s) ->
            ChargeTargetCard(tg, s, hintMod) { NaviKeep.keptTarget.value = null } }
        // at a planned charging stop: what to charge to and how long (as ABRP), top right; the plan's hint waits meanwhile
        val atStop = NaviKeep.atCharger.value
        if (atStop != null && panel == NaviStep.None && trip != null) NaviAtCharger(atStop,
            // after this stop: the driving and the later stops' charging
            target?.name?.let { context.getString(net.prototux.aare.R.string.mate_navi_at_charger_after,
                minutesText(NaviWayTime.leftS(trip) / 60.0 + NaviKeep.stillToCharge(trip).filter { it !== atStop }.sumOf { it.stayMinutes }), it) },
            hintMod) { NaviKeep.atCharger.value = null }
        // Navi L-058: the travel speed for today, over the hints
        if (speedChooser) NaviTravelSpeedCard(TravelSpeed.today(context, trip = rulesShown), hintMod.width(560.dp), onPick = { pickSpeed(it) }, onClose = { speedChooser = false },
            style = if (TravelSpeed.today(context, trip = rulesShown) == null) styleNow else null, onStyle = { pickStyle(it) })
        // F2: a faster route round a jam, top right, before all other hints (O218)
        val drivenAt = guided?.let { g -> trip?.let { g.distance - it.progress.distanceRemaining } }
        val fasterNow = NaviKeep.faster.value?.takeIf { atStop == null && panel == NaviStep.None && trip != null }
        if (fasterNow != null) {
            // Navi L-080: the time left until the offer is taken by itself (the keeper takes it, shown or not)
            val takeAt = NaviKeep.fasterTakeAt.value
            val leftMs by androidx.compose.runtime.produceState(0L, takeAt) {
                while (takeAt > 0L) { value = (takeAt - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L); kotlinx.coroutines.delay(200) }
                value = 0L
            }
            val seconds = if (takeAt > 0L) ((leftMs + 999) / 1000).toInt() else null
            val left = leftMs.toFloat() / NaviKeep.FASTER_TAKE_MS
            val density = androidx.compose.ui.platform.LocalDensity.current
            // Navi L-078: looked at on the map - the card of the two roads; else the message with "Anzeigen" (not at a
            // quarter of the screen: no map there)
            // Navi L-088: the way round a closed road far ahead - the same cards, with what is closed and what it costs
            val closed = fasterNow.round?.let { app.idmate.mate.navi.traffic.closedRoad(it, drivenAt ?: fasterNow.madeAtM) }
            if (fasterLook === fasterNow) NaviFasterCompare(fasterNow.minutes, fasterNow.moreM, fasterNow.delayMin,
                drivenAt?.let { app.idmate.mate.navi.guide.NaviFaster.forkAheadM(fasterNow, it) }, seconds, left,
                hintMod.onGloballyPositioned { c -> fasterCardBottom = with(density) { (c.positionInParent().y + c.size.height).toDp().value } },
                onTake = { takeFaster(fasterNow, if (closed != null) "the way round a closed road (after a look at it)" else "faster route (after a look at it)") },
                onDiscard = { closeFasterLook(); NaviKeep.leaveFaster(fasterNow) }, closed = closed)
            else NaviFasterHint(fasterNow.minutes, seconds, left, hintMod,
                onTake = { takeFaster(fasterNow, if (closed != null) "the way round a closed road" else "faster route") },
                onShow = if (fasterNow.diff != null && share >= 0.3f) ({ showFaster(fasterNow) }) else null,
                onDismiss = { NaviKeep.leaveFaster(fasterNow) }, closed = closed)
        }
        // the look ends with its offer (taken by itself, the fork passed, a new route, a panel opened)
        LaunchedEffect(fasterNow) { if (fasterLook != null && fasterLook !== fasterNow) closeFasterLook() }
        // Navi L-070: a closed road the route goes round, over all other hints until tapped away
        NaviKeep.closureNotice.value?.let { n ->
            LaunchedEffect(n) { kotlinx.coroutines.delay(NaviKeep.CLOSURE_NOTICE_MS); if (NaviKeep.closureNotice.value === n) NaviKeep.closureNotice.value = null }
            app.idmate.mate.navi.charge.NaviClosureCard(n.title, n.detail, hintMod) { NaviKeep.closureNotice.value = null }
        }
        // off the route, no new one yet: first of all hints, top right (as Google)
        val offRoute by session.offRoute.collectAsState()
        var rerouteFailing by remember { mutableStateOf(false) }
        LaunchedEffect(offRoute) { while (offRoute) { rerouteFailing = NaviServer.routeFailAt > 0; kotlinx.coroutines.delay(1_000) }; rerouteFailing = false }
        if (offRoute && trip != null) NaviRerouteHint(rerouteFailing, hintMod)
        // System L-147 V2 / Navi I-111: the route planned anew for the route options the driver changed - said for a moment
        if (replannedAt > 0L && trip != null) {
            LaunchedEffect(replannedAt) { kotlinx.coroutines.delay(REPLANNED_SHOWN_MS); replannedAt = 0L }
            NaviReplannedHint(hintMod)
        }
        // F2 step 2: the next incident on the route within 10 km, top right - not over the charging cards
        val drivenNow = guided?.let { g -> trip?.let { g.distance - it.progress.distanceRemaining } }
        val nextIncident = if (offRoute || drivenNow == null || atStop != null || fasterNow != null || panel != NaviStep.None) null
            else NaviKeep.trafficAhead.value.firstOrNull { it.alongM > drivenNow && it.alongM - drivenNow < 10_000 && NaviTraffic.onOurWay(it) }
        if (nextIncident != null && drivenNow != null) NaviTrafficHint(nextIncident, nextIncident.alongM - drivenNow,
            hintMod)
        // F3: the hint when the plan no longer fits the battery, top right (Navi L-077: not beside the question about it)
        // Navi L-077: the question over whatever is open (it was said aloud: "Bitte auf dem Bildschirm wählen")
        val asked = NaviChargeAsk.shown.value?.takeIf { trip != null }
        if (atStop == null && nextIncident == null && asked == null) chargeCheck?.takeIf { it.verdict != chargeCheckLeft && panel == NaviStep.None && trip != null }?.let { c ->
            NaviChargeHint(c, hintMod,
                onReplan = { chargeCheckLeft = c.verdict; target?.let { purpose = Purpose.NEW; choose(it) } },
                onDismiss = { chargeCheckLeft = c.verdict })
        }
        // N-019 step 1: warm the battery now, top right, below the other hints (it waits while one of them shows)
        val chargeHintShown = chargeCheck?.let { it.verdict != chargeCheckLeft } == true || asked != null
        if (atStop == null && nextIncident == null && fasterNow == null && !offRoute && !chargeHintShown && panel == NaviStep.None && trip != null) {
            // L-053: heating seen - the same place says so, with what to expect at the charger; else the hint to start it
            val heatNow = preheatHeat
            if (heatNow != null && heatNow.first !== preheatLeft) NaviPreheatHint(null, hintMod, heatNow.second) { preheatLeft = heatNow.first }
            else preheat?.takeIf { it.first !== preheatLeft }?.let { (c, a) -> NaviPreheatHint(a, hintMod) { preheatLeft = c } }
        }
        // what is left: distance, time, arrival (wish of 16.11.2026), bottom right
        // above the strip naming what plays when the bar shows one (O191: the music as everywhere, its title runs along
        // the bottom edge)
        val strip = ShellDebug.titleShown
        // the trip's figures give way to a panel: a preview shows its own, and the menu is what the tile opens
        // the licence asks for OpenStreetMap to be named (ODbL), not the library: small, at the free bottom right - at
        // the top right while the title strip takes the bottom edge
        // TomTom's traffic named as its terms ask, while it is drawn (22.11.2026: "die copyrights erwähnungen … fehlen")
        // System I-085 (22.11.2026: "der Wegstrahl … über den Text von OpenStreetMap … im geteilten Display … unter dem
        // Bedienfeld die Copyrights … Da müssten die oben angezeigt werden"): at the bottom only where nothing covers it -
        // no title strip and no controls laid over the map's bottom edge; otherwise at the top, left of the route strip
        val bottomCovered = strip || net.prototux.aare.host.templates.LocalCarBottomInset.current > 0.dp
        Text(if (trafficShown) "$OSM_CREDIT · " + androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_tomtom_credit) else OSM_CREDIT, color = Mate.textFaint, style = MaterialTheme.typography.labelSmall,
            modifier = if (bottomCovered) Modifier.align(Alignment.TopEnd).padding(end = if (slimStrip) STRIP_ROOM else 16.dp, top = 2.dp)
                else Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 12.dp))
        // a quarter of the screen: the route strip over the map
        if (stripData != null && share < 0.3f && trip != null)
            NaviRouteStrip(stripData.first, stripData.second, trip.progress.distanceRemaining, NaviWayTime.leftS(trip) + chargingAheadS,
                Modifier.pointerInput(Unit) { detectTapGestures { } }, incidents = stripIncidents)
        // Navi L-027: the sign here is another - chosen from the signs there are, over the hints (the driver asked for it)
        if (trip == null) signPlace = null
        signPlace?.let { p ->
            SignFixCard(trip?.let { t -> guided?.let { g -> limits?.takeIf { it.of(g) }?.along(g.distance - t.progress.distanceRemaining) } }, p.onMap,
                hintMod.width(620.dp), onPick = { pickSign(it) }, onClose = { signPlace = null })
        }
        // Navi L-077: the rolling planning's question in the middle of the navigation, over everything else
        if (asked != null) NaviChargeAskCard(asked, Modifier.align(Alignment.Center).padding(24.dp),
            onKeep = { answerCharge(NaviChargeAskRules.Answer.KEEP) },
            onQuiet = { answerCharge(NaviChargeAskRules.Answer.QUIET) },
            onAlternative = { answerCharge(NaviChargeAskRules.Answer.TAKE) })
    }
}

/** System L-147 V2: how long "Route neu berechnet" shows after the route options changed while guiding. */
private const val REPLANNED_SHOWN_MS = 5_000L

/** System L-147 V2 / Navi I-111: "Route neu berechnet" - with what is avoided now (the route options' own short words). */
@Composable
internal fun NaviReplannedHint(modifier: Modifier) {
    val s = app.idmate.mate.navi.route.RouteOptions.of(net.prototux.aare.Settings(androidx.compose.ui.platform.LocalContext.current))
    val avoided = listOfNotNull(
        androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.navi_short_motorways).takeIf { s.avoidMotorways },
        androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.navi_short_tolls).takeIf { s.avoidTolls },
        androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.navi_short_ferries).takeIf { s.avoidFerries },
        androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.navi_short_borders).takeIf { s.avoidBorders })
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    androidx.compose.foundation.layout.Row(modifier.floatEdge(shape).clip(shape).background(Mate.cardSolid)
        .padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Route, null, tint = Mate.accent, modifier = Modifier.size(30.dp))
        androidx.compose.foundation.layout.Spacer(Modifier.width(14.dp))
        androidx.compose.foundation.layout.Column {
            Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_options_replanned),
                style = MaterialTheme.typography.titleMedium, color = Mate.text)
            if (avoided.isNotEmpty()) Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.navi_avoiding, avoided.joinToString(", ")),
                style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
        }
    }
}
