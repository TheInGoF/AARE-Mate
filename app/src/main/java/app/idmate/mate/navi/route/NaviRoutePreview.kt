// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.idmate.mate.core.distance
import app.idmate.mate.core.duration
import app.idmate.mate.language.Clock
import app.idmate.mate.navi.charge.ChargeNetworks
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.PlusPole
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.guide.AdviceSign
import app.idmate.mate.navi.map.CancelButton
import app.idmate.mate.navi.map.PanelHeader
import app.idmate.mate.navi.charge.lowFrame
import app.idmate.mate.theme.Mate
import kotlin.math.roundToInt
import net.prototux.aare.R

/** What the planned trip will be, before it starts. */
internal class Preview(val name: String, val km: Double, val minutes: Double, val kwh: Double?, val arrivalPercent: Double?,
                       /** below the least level the trip counts with: a charge is needed (the plus pole) */
                       val needsCharge: Boolean,
                       val stops: List<ChargePlanner.Stop> = emptyList(),
                       /** the route as a list (L-035): own stops, charging stops, destination in order, with times */
                       val plan: List<NaviTripPlan.Row> = emptyList(),
                       /** charging stops the driver took out, to take in again */
                       val removed: List<Charger> = emptyList(),
                       /** the charging stops are still being planned (the route can start already) */
                       val pending: Boolean = false,
                       /** Navi L-056: the speed recommended, and what driving faster would bring */
                       val speed: ChargeSpeed.Advice? = null,
                       /** Navi L-061: each travel style's trip - minutes in all, charging stops */
                       val styles: Map<TravelSpeed.Style, Pair<Double, Int>> = emptyMap(),
                       /** Navi L-079: below what the driver wants at the destination - the level is framed in orange */
                       val low: Boolean = needsCharge)

@Composable
internal fun androidx.compose.foundation.layout.ColumnScope.NaviPreview(p: Preview?, error: String?, placeName: String, options: List<Pair<NaviSession.Kind, Preview>>, chosen: Int, countdown: Int,
                         onPick: (Int) -> Unit, onStart: () -> Unit, onBack: () -> Unit, onClose: () -> Unit, onCancel: () -> Unit = onClose,
                         onOptions: () -> Unit = {}, alternatives: (Charger) -> List<ChargePlanner.Alternative> = { emptyList() },
                         onStopOpened: () -> Unit = {}, onReplaceStop: (Charger, Charger) -> Unit = { _, _ -> },
                         onRemoveStop: (Charger) -> Unit = {}, onRestoreStop: (Charger) -> Unit = {}, onRemoveAll: () -> Unit = {},
                         onRecalc: () -> Unit = {}, canPlan: Boolean = false, onReorder: (List<Pair<org.maplibre.spatialk.geojson.Position, String>>) -> Unit = {},
                         onRemoveOwn: ((List<Pair<org.maplibre.spatialk.geojson.Position, String>>) -> Unit)? = null,
                         onLevel: ((Charger, Double?) -> Unit)? = null, levelFor: (Charger) -> Double? = { null },
                         /** Navi L-058: the travel speed for today, chosen from the advice */
                         onSpeed: (() -> Unit)? = null,
                         /** Navi L-059: the travel style for today (null: one speed chosen), picked here before the start */
                         style: TravelSpeed.Style? = null, onStyle: ((TravelSpeed.Style) -> Unit)? = null,
                         /** Navi L-069: why the route goes another way than expected (a closed road, how much longer) */
                         note: String? = null,
                         /** Navi L-068 (a): the traffic's delay now per route, minutes - counted into the times shown */
                         delays: Map<NaviSession.Kind, Int> = emptyMap(),
                         /** Navi L-069 (b): a choice below the note (its label, what it does) */
                         noteAction: Pair<Int, () -> Unit>? = null,
                         /** Navi L-076, L-079: the stop for the level wanted at the destination (percent), planned only when asked for */
                         arriveAsk: Pair<Int, () -> Unit>? = null) {
    PanelHeader(p?.name ?: if (error != null) placeName else stringResource(R.string.mate_navi_planning), onBack, onClose)
    Spacer(Modifier.size(20.dp))
    if (p == null) {
        Text(error ?: stringResource(R.string.mate_navi_planning), style = MaterialTheme.typography.titleMedium,
            color = if (error != null) Mate.warn else Mate.textDim)
        Spacer(Modifier.size(20.dp))
        CancelButton(Modifier.heightIn(min = 72.dp), onClick = onCancel)
        return
    }
    if (note != null) {
        Text(note, style = MaterialTheme.typography.titleMedium, color = Mate.warn)
        if (noteAction != null) {
            Spacer(Modifier.size(8.dp))
            Box(Modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).background(Mate.surface).clickable(onClick = noteAction.second)
                .padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(noteAction.first), style = MaterialTheme.typography.titleSmall, color = Mate.text, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.size(12.dp))
    }
    // a change of the stops that could not be planned (Navi I-052f): said above the plan, which stays as it was
    if (error != null) {
        Text(error, style = MaterialTheme.typography.titleMedium, color = Mate.warn)
        Spacer(Modifier.size(12.dp))
    }
    // the middle scrolls when it is taller than the screen allows (with charging stops it is: 16.11.2026 "buttons unten
    // gequetscht. kann man nicht hoch schieben"); the header and the buttons stay where they are
    Column(Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
        // the routes to choose (O180): fast, economical, alternative - the chosen one in the accent
        if (options.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                options.forEachIndexed { i, (kind, o) ->
                    val sel = i == chosen
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(if (sel) Mate.accentContainer else Mate.surface)
                        .clickable { onPick(i) }.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        Text(stringResource(when (kind) { NaviSession.Kind.FAST -> R.string.mate_navi_route_fast; NaviSession.Kind.ECO -> R.string.mate_navi_route_eco
                            NaviSession.Kind.ALT -> R.string.mate_navi_route_alt }), style = MaterialTheme.typography.labelLarge, color = if (sel) Mate.onAccentContainer else Mate.textDim)
                        val jam = delays[kind]
                        val m = (o.minutes + (jam ?: 0)).roundToInt().coerceAtLeast(1)
                        Text(duration(m.toDouble(), short = true),
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = Mate.text)
                        Text(distance(o.km * 1000) + (o.arrivalPercent?.let { " · ${it.coerceAtLeast(0.0).roundToInt()} %" } ?: ""),
                            style = MaterialTheme.typography.bodySmall, color = Mate.textDim)
                        // with the traffic on it now: what it costs, or that the road is free
                        if (jam != null) Text(if (jam >= 1) stringResource(R.string.mate_navi_route_jam, jam) else stringResource(R.string.mate_navi_route_free),
                            style = MaterialTheme.typography.bodySmall, color = if (jam >= 1) Mate.warn else Mate.textDim, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.size(16.dp))
        }
        val l = LocalConfiguration.current.locales[0]
        // the chosen route's traffic in its time and arrival (one route alone has no choice above: said below the figures)
        val jamNow = options.getOrNull(chosen)?.let { delays[it.first] }
        val arrival = Clock.format(System.currentTimeMillis() + ((p.minutes + (jamNow ?: 0)) * 60_000).toLong())
        val min = (p.minutes + (jamNow ?: 0)).roundToInt().coerceAtLeast(1)
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Figure(distance(p.km * 1000), stringResource(R.string.mate_navi_eta_distance), Mate.text)
            Figure(duration(min.toDouble(), short = true), stringResource(R.string.mate_navi_eta_time), Mate.text)
            Figure(arrival, stringResource(R.string.mate_navi_eta_arrival), Mate.accent)
        }
        if (jamNow != null && jamNow >= 1 && options.size <= 1) {
            Spacer(Modifier.size(6.dp))
            Text(stringResource(R.string.mate_navi_route_jam, jamNow), style = MaterialTheme.typography.bodyMedium, color = Mate.warn)
        }
        Spacer(Modifier.size(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Figure(p.kwh?.let { stringResource(R.string.energy_kwh, String.format(l, "%.1f", it)) } ?: "–", stringResource(R.string.mate_navi_trip_energy), Mate.text)
            Box(Modifier.lowFrame(p.low && p.arrivalPercent != null, outX = 10.dp, outY = 5.dp)) {
                Figure(p.arrivalPercent?.let { "${it.coerceAtLeast(0.0).roundToInt()} %" } ?: "–", stringResource(R.string.mate_navi_charge_at_destination),
                    if (p.needsCharge) Mate.warn else Mate.text)
                // a charge is needed on the way: the plus pole, as on the tile while driving
                if (p.needsCharge) PlusPole(Modifier.align(Alignment.TopEnd).padding(start = 8.dp).size(24.dp).offset(x = 26.dp, y = (-6).dp))
            }
        }
        // Navi L-079 ("nur den Hinweis ... reicht eigentlich, dass der Ladestand dann einen orangen Rahmen bekommt"): the
        // level is framed, no sentence about it; below it the key that plans the stop for the wanted level (L-076) -
        // only when the driver asks for it
        if (arriveAsk != null) {
            Spacer(Modifier.size(14.dp))
            Row(Modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).background(Mate.plate).clickable(onClick = arriveAsk.second)
                .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.EvStation, null, tint = Mate.warn, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.mate_navi_arrive_more, arriveAsk.first), style = MaterialTheme.typography.titleSmall, color = Mate.text, fontWeight = FontWeight.SemiBold)
            }
        }
        // Navi L-056 ("das lohnt sich, wenn du mit 120 bis nach Potsdam fährst … als wenn du mit 150 bis nach Beelitz fährst"):
        // the speed worth driving on the open motorway, per stretch where they differ, and what the quickest faster one brings
        // L-059 ("vor der Routenberechnung sagen, man will die Route effizient gestalten, optimal oder schnell"): the
        // three styles at hand before the start; a pick plans the stops anew
        if (onStyle != null) {
            Spacer(Modifier.size(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (st in TravelSpeed.Style.entries) {
                    val on = style == st
                    Column(Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (on) Mate.accent else Mate.surface).clickable { onStyle(st) }.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text(stringResource(when (st) {
                            TravelSpeed.Style.EFFICIENT -> R.string.mate_navi_style_short_efficient
                            TravelSpeed.Style.OPTIMAL -> R.string.mate_navi_style_short_optimal
                            TravelSpeed.Style.FAST -> R.string.mate_navi_style_short_fast
                        }), style = MaterialTheme.typography.titleSmall, color = if (on) Mate.onAccent else Mate.text, fontWeight = FontWeight.SemiBold)
                        // L-061: what the style comes to on this route - the trip in all and its stops (worked out on the tablet)
                        p.styles[st]?.let { estimate ->
                            val (minutes, stops) = if (on && !p.pending) p.minutes to p.stops.size else estimate
                            Text(duration(minutes + (jamNow ?: 0), short = true) + " · " + androidx.compose.ui.res.pluralStringResource(R.plurals.mate_navi_idmate_stops, stops, stops),
                                style = MaterialTheme.typography.bodySmall, color = if (on) Mate.onAccent else Mate.textDim, maxLines = 1)
                        }
                    }
                }
            }
            if (!canPlan) {
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.mate_navi_style_no_car), style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
            }
        }
        // L-058: a tap on it chooses the travel speed for today
        p.speed?.let { a ->
            Spacer(Modifier.size(14.dp))
            Row(Modifier.then(if (onSpeed == null) Modifier else Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onSpeed)),
                verticalAlignment = Alignment.CenterVertically) {
                // the row takes the tap: the sign's own long press swallowed it (I-188)
                AdviceSign(a.kmh.first(), 40.dp, null)
                Spacer(Modifier.width(12.dp))
                Column {
                    val seq = a.kmh.filterIndexed { i, v -> i == 0 || a.kmh[i - 1] != v }.joinToString(" → ")
                    Text(when {
                        style == null && a.chosen -> stringResource(R.string.mate_navi_speed_chosen, a.kmh.first())
                        style == TravelSpeed.Style.EFFICIENT -> stringResource(R.string.mate_navi_style_advice, stringResource(R.string.mate_navi_style_short_efficient), seq)
                        style == TravelSpeed.Style.OPTIMAL -> stringResource(R.string.mate_navi_style_advice, stringResource(R.string.mate_navi_style_short_optimal), seq)
                        else -> stringResource(R.string.mate_navi_speed_advice, seq)
                    },
                        style = MaterialTheme.typography.titleSmall, color = Mate.text)
                    a.faster?.let { f ->
                        val more = (f.totalMinutes - a.plan.tripMinutes).roundToInt()
                        val stops = f.stops - a.plan.links.size
                        Text(stringResource(R.string.mate_navi_speed_advice_faster, f.kmh,
                            if (more >= 0) "+$more" else "$more", if (stops == 0) "" else androidx.compose.ui.res.pluralStringResource(R.plurals.mate_navi_speed_advice_stops, kotlin.math.abs(stops), if (stops > 0) "+$stops" else "$stops")),
                            style = MaterialTheme.typography.bodySmall, color = Mate.textDim)
                    }
                }
            }
        }
        // what is avoided, changeable right here (O188)
        Spacer(Modifier.size(12.dp))
        RouteOptionsButton(Modifier.fillMaxWidth(), onOptions)
        // O213: only the chosen networks - said when they do not reach and others are planned
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val rules = androidx.compose.runtime.remember(p) { ChargePlanner.Rules.of(net.prototux.aare.Settings(ctx)) }
        if (rules.strict && p.stops.any { rules.outside(it.charger) }) {
            Spacer(Modifier.size(10.dp))
            Text(stringResource(R.string.mate_navi_networks_outside, rules.preferred.mapNotNull { ChargeNetworks.name(it) }.sorted().joinToString(", ")),
                style = MaterialTheme.typography.bodyMedium, color = Mate.warn)
        }
        // the route as a list (L-035; before only the charging stops, O182): own stops, chargers, destination in order;
        // a charging stop tapped shows other chargers for it (F3, as ABRP), its X takes it out, + takes it in again
        // the route is there, the charging stops come (19.11.2026: start before they are planned; they follow)
        if (p.pending) {
            Spacer(Modifier.size(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), color = Mate.accent, strokeWidth = 3.dp)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.mate_navi_charge_pending), style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
            }
        }
        if (p.plan.isNotEmpty()) {
            Spacer(Modifier.size(16.dp))
            NaviRouteList(p.plan, p.removed, canPlan, alternatives, rules.strict, onStopOpened, onReplaceStop, onRemoveStop, onRestoreStop,
                onRemoveAll, onRecalc, onReorder, onRemoveOwn, onLevel, levelFor)
        }
    }
    Spacer(Modifier.size(16.dp))
    // cancel beside start, cancel at the driver's side (O179 "dass man routen abbrechen kann")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CancelButton(Modifier.heightIn(min = 80.dp), onClick = onCancel)
        Box(Modifier.weight(1f).heightIn(min = 80.dp).clip(RoundedCornerShape(20.dp)).background(Mate.accent).clickable(onClick = onStart),
            contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.mate_navi_start) + (if (countdown > 0) " · $countdown" else ""),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = Mate.onAccent)
        }
    }
}

@Composable
private fun Figure(value: String, label: String, color: Color) {
    Column {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = Mate.textDim)
    }
}
