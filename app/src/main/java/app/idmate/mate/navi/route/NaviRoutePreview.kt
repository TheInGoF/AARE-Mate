// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.idmate.mate.core.distance
import app.idmate.mate.core.duration
import app.idmate.mate.language.Clock
import app.idmate.mate.navi.charge.ChargeNetworks
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.NaviCharge
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.PlusPole
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.charge.lowFrame
import app.idmate.mate.navi.guide.AdviceSign
import app.idmate.mate.navi.map.CancelButton
import app.idmate.mate.navi.map.PanelHeader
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

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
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
                         arriveAsk: Pair<Int, () -> Unit>? = null,
                         /** Navi L-082: what a trip from IDmate was planned with, in place of the settings */
                         trip: TripRules? = null) {
    PanelHeader(p?.name ?: if (error != null) placeName else stringResource(R.string.mate_navi_planning), onBack, onClose)
    Spacer(Modifier.size(20.dp))
    // A closure can bring several lines of street names and an action. They scroll with the plan so
    // even a low split screen keeps the header, cancel and start within reach.
    Column(Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
        if (p == null) {
            Text(error ?: stringResource(R.string.mate_navi_planning), style = MaterialTheme.typography.titleMedium,
                color = if (error != null) Mate.warn else Mate.textDim)
            return@Column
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
        val multiple = options.size > 1
        if (multiple) {
            RoadChoices(options, chosen, delays, onPick)
            Spacer(Modifier.size(14.dp))
        }
        val l = LocalConfiguration.current.locales[0]
        // the chosen route's traffic in its time and arrival (one route alone has no choice above: said below the figures)
        val jamNow = options.getOrNull(chosen)?.let { delays[it.first] }
        val arrival = Clock.format(System.currentTimeMillis() + ((p.minutes + (jamNow ?: 0)) * 60_000).toLong())
        // With road cards, distance and time are already visible on the selected card.
        if (!multiple) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Figure(distance(p.km * 1000), stringResource(R.string.mate_navi_eta_distance), Mate.text)
                Figure(duration(p.minutes + (jamNow ?: 0), short = true), stringResource(R.string.mate_navi_eta_time), Mate.text)
                Figure(arrival, stringResource(R.string.mate_navi_eta_arrival), Mate.accent)
            }
            if (jamNow != null && jamNow >= 1) {
                Spacer(Modifier.size(6.dp))
                Text(stringResource(R.string.mate_navi_route_jam, jamNow), style = MaterialTheme.typography.bodyMedium, color = Mate.warn)
            }
            Spacer(Modifier.size(16.dp))
        }
        // Keep the frame and plus pole beside a low arrival level inside the panel.
        FlowRow(Modifier.fillMaxWidth().padding(end = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = if (multiple) Arrangement.SpaceBetween else Arrangement.spacedBy(28.dp)) {
            if (multiple) Figure(arrival, stringResource(R.string.mate_navi_eta_arrival), Mate.accent)
            Figure(p.kwh?.let { stringResource(R.string.energy_kwh, String.format(l, "%.1f", it)) } ?: "–", stringResource(R.string.mate_navi_trip_energy), Mate.text)
            Box(Modifier.lowFrame(p.low && p.arrivalPercent != null, outX = 10.dp, outY = 5.dp)) {
                Figure(p.arrivalPercent?.let { "${it.coerceAtLeast(0.0).roundToInt()} %" } ?: "–", stringResource(R.string.mate_navi_destination_battery),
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
                Icon(Icons.Rounded.EvStation, null, tint = Mate.warn, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.mate_navi_arrive_more, arriveAsk.first), style = MaterialTheme.typography.titleSmall, color = Mate.text, fontWeight = FontWeight.SemiBold)
            }
        }
        if (onStyle != null) {
            Spacer(Modifier.size(18.dp))
            StyleChoices(p, style, jamNow ?: 0, onStyle)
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
        RouteOptionsButton(Modifier.fillMaxWidth(), trip, onOptions)
        // O213: only the chosen networks - said when they do not reach and others are planned
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val rules = remember(p, trip) { ChargePlanner.Rules.of(net.prototux.aare.Settings(ctx), own = trip) }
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
                onRemoveAll, onRecalc, onReorder, onRemoveOwn, onLevel, levelFor,
                reservePercent = NaviCharge.reservePercent(ctx, trip), limitPercent = rules.chargeUpTo.roundToInt())
        }
    }
    Spacer(Modifier.size(16.dp))
    if (p == null) {
        CancelButton(Modifier.heightIn(min = 72.dp), onClick = onCancel)
        return
    }
    // Leave room for start and its countdown next to cancel, even in a quarter of the screen.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 360.dp
        Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
            if (compact) {
                Box(Modifier.width(64.dp).height(80.dp).clip(RoundedCornerShape(20.dp)).background(Mate.surfaceHigh)
                    .clickable(onClick = onCancel), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.mate_navi_cancel), tint = Mate.text, modifier = Modifier.size(28.dp))
                }
            } else CancelButton(Modifier.heightIn(min = 80.dp), onClick = onCancel)
            Box(Modifier.weight(1f).heightIn(min = 80.dp).clip(RoundedCornerShape(20.dp)).background(Mate.accent).clickable(onClick = onStart),
                contentAlignment = Alignment.Center) {
                val suffix = if (countdown > 0) " · $countdown" else ""
                val start = stringResource(R.string.mate_navi_start) + suffix
                Text(if (compact) stringResource(R.string.mate_navi_start_short) + suffix else start,
                    modifier = if (compact) Modifier.semantics { contentDescription = start } else Modifier,
                    style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, color = Mate.onAccent)
            }
        }
    }
}

@Composable
private fun ChoiceHeading(icon: ImageVector, title: String) {
    Row(Modifier.semantics { heading() }, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Mate.textSoft, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Mate.text)
    }
    Spacer(Modifier.size(8.dp))
}

/** Show a row of equal cards when there is room for their labels, otherwise stack them in the scroll area. */
@Composable
private fun ChoiceGroup(count: Int, gap: Dp, card: @Composable (Int, Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        if (maxWidth < 144.dp * count + gap * (count - 1)) {
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                repeat(count) { card(it, Modifier.fillMaxWidth()) }
            }
        } else {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                repeat(count) { card(it, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

/** The road cards mirror the map. Only these buttons switch between roads. */
@Composable
private fun RoadChoices(options: List<Pair<NaviSession.Kind, Preview>>, chosen: Int,
                        delays: Map<NaviSession.Kind, Int>, onPick: (Int) -> Unit) {
    ChoiceHeading(Icons.AutoMirrored.Rounded.AltRoute, stringResource(R.string.mate_navi_choose_route))
    // Navi L-081: named by the figures on the cards - with the traffic and the charging stops as they come in
    val roles = NaviRouteChoices.roles(options.map { it.second.km }, options.map { (kind, road) -> road.minutes + (delays[kind] ?: 0) })
    ChoiceGroup(options.size, 10.dp) { index, modifier ->
        val (kind, road) = options[index]
        val selected = index == chosen
        val shape = RoundedCornerShape(16.dp)
        val jam = delays[kind]
        Column(modifier.clip(shape)
            .background(if (selected) Mate.accentContainer else Mate.surfaceHigh)
            .then(if (selected) Modifier.border(2.dp, Mate.onAccentContainer, shape) else Modifier)
            .selectable(selected, role = Role.RadioButton) { onPick(index) }
            .padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(roles[index].map { role -> stringResource(when (role) {
                    NaviRouteChoices.Role.BEST -> R.string.mate_navi_route_best
                    NaviRouteChoices.Role.FASTEST -> R.string.mate_navi_route_fastest
                    NaviRouteChoices.Role.SHORTEST -> R.string.mate_navi_route_shortest
                }) }.joinToString(" · ").ifEmpty { stringResource(R.string.mate_navi_route_alt) }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    color = if (selected) Mate.onAccentContainer else Mate.textSoft)
                if (selected) Icon(Icons.Rounded.CheckCircle, null, tint = Mate.onAccentContainer, modifier = Modifier.size(24.dp))
            }
            Text(duration(road.minutes + (jam ?: 0), short = true), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold, color = Mate.text)
            Text(distance(road.km * 1000) + (road.arrivalPercent?.let { " · ${it.coerceAtLeast(0.0).roundToInt()} %" } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = Mate.textSoft)
            if (jam != null) {
                Text(if (jam > 0) stringResource(R.string.mate_navi_route_jam, jam) else stringResource(R.string.mate_navi_route_free),
                    style = MaterialTheme.typography.bodySmall, color = if (jam > 0) Mate.warn else Mate.textSoft)
            }
        }
    }
}

/** Show travel times when there is a difference to compare or charging stops to plan. */
@Composable
private fun StyleChoices(p: Preview, style: TravelSpeed.Style?, delay: Int, onStyle: (TravelSpeed.Style) -> Unit) {
    ChoiceHeading(Icons.Rounded.Speed, stringResource(R.string.mate_navi_style_on_route))
    val estimates = p.styles.values
    val compare = p.stops.isNotEmpty() || estimates.any { it.second > 0 } ||
        estimates.map { it.first.roundToInt() }.distinct().size > 1
    ChoiceGroup(TravelSpeed.Style.entries.size, 8.dp) { index, modifier ->
        val st = TravelSpeed.Style.entries[index]
        val selected = style == st
        val detail = if (selected) Mate.onAccent else Mate.textSoft
        Column(modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp))
            .background(if (selected) Mate.accent else Mate.surfaceHigh)
            .selectable(selected, role = Role.RadioButton) { onStyle(st) }.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            val (name, hint) = when (st) {
                TravelSpeed.Style.EFFICIENT -> R.string.mate_navi_style_short_efficient to
                    stringResource(R.string.mate_navi_style_cap, st.speeds.max())
                TravelSpeed.Style.OPTIMAL -> R.string.mate_navi_style_short_optimal to stringResource(R.string.mate_navi_style_earliest)
                TravelSpeed.Style.FAST -> R.string.mate_navi_style_short_fast to stringResource(R.string.mate_navi_style_short_stops)
            }
            Text(stringResource(name), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                color = if (selected) Mate.onAccent else Mate.text)
            Text(hint, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = detail)
            if (compare) p.styles[st]?.let { estimate ->
                val (minutes, stops) = if (selected && !p.pending) p.minutes to p.stops.size else estimate
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(duration(minutes + delay, short = true), style = MaterialTheme.typography.labelMedium, color = detail)
                    if (stops > 0) {
                        Spacer(Modifier.width(8.dp))
                        val label = pluralStringResource(R.plurals.mate_navi_idmate_stops, stops, stops)
                        Row(Modifier.clearAndSetSemantics { contentDescription = label }, verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.EvStation, null, tint = detail, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(stops.toString(), style = MaterialTheme.typography.labelMedium, color = detail)
                        }
                    }
                }
            }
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
