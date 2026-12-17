// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import androidx.compose.ui.platform.LocalConfiguration
import app.idmate.mate.core.distance
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DirectionsBoat
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.idmate.mate.language.Clock
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.NaviCharge
import app.idmate.mate.navi.charge.NetworkLogo
import app.idmate.mate.navi.search.NaviSearch
import app.idmate.mate.theme.Mate
import kotlin.math.roundToInt
import net.prototux.aare.R
import org.maplibre.spatialk.geojson.Position

/**
 * The route as a list in the preview (Navi L-035, 19.11.2026: "eine Routenübersicht ... dass man sehen kann, okay, er plant
 * jetzt über die und die Lader ... auf der Liste müsste man dann auch sagen können ... Ladestops entfernen und Ladestops neu
 * berechnen. Also man kann die rausnehmen und wieder reinnehmen"): the driver's own stops, the charging stops and the
 * destination in the order they are driven, each with the clock time of arrival and the way there.
 * - own stops and the destination: with an own stop each has the grip - held (long press) and drawn up or down it goes
 *   where it is let go; what stands last then is the destination ([onReorder] gets them all in the new order, the
 *   destination last; planned anew from the first place that changed);
 * - a charging stop: tapped, the other chargers near it ([alternatives], [onReplace]); its X takes it out ([onRemove]);
 * - taken out: below, dimmed, each with + to take it in again ([onRestore]);
 * - below all: "Ladestopps entfernen" ([onRemoveAll]) and "Ladestopps neu berechnen" ([onRecalc], the plan of the device again).
 */
@Composable
internal fun NaviRouteList(rows: List<NaviTripPlan.Row>, removed: List<Charger>, canPlan: Boolean,
                           alternatives: (Charger) -> List<ChargePlanner.Alternative>, strict: Boolean,
                           onOpened: () -> Unit, onReplace: (Charger, Charger) -> Unit, onRemove: (Charger) -> Unit,
                           onRestore: (Charger) -> Unit, onRemoveAll: () -> Unit, onRecalc: () -> Unit,
                           onReorder: (List<Pair<Position, String>>) -> Unit,
                           /** Navi I-086: an own stop taken out - the own stops left, in their order */
                           onRemoveOwn: ((List<Pair<Position, String>>) -> Unit)? = null,
                           /** Navi L-064: the level set for a charging stop (null: as planned), and the one set now */
                           onLevel: ((Charger, Double?) -> Unit)? = null, levelFor: (Charger) -> Double? = { null },
                           /** The driver's least level at the destination: below it the destination's level shows in the warning colour. */
                           reservePercent: Double = NaviCharge.reservePercent(androidx.compose.ui.platform.LocalContext.current)) {
    var dragKey by remember { mutableStateOf<Int?>(null) }
    // while a row is held the list stays as it was taken (Navi I-052d: a charging plan arriving meanwhile replaced the
    // rows under the gesture); the gesture starts anew with the rows shown
    var held by remember { mutableStateOf(rows) }
    val shown = if (dragKey != null) held else rows
    var open by remember(shown) { mutableStateOf<Charger?>(null) }
    var list by remember(shown) { mutableStateOf(shown) }
    var dragY by remember { mutableFloatStateOf(0f) }
    // each row's height while laid out, to know when a held row has passed the next one
    val heights = remember(shown) { mutableStateMapOf<Int, Int>() }
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 10.dp.toPx() }
    // a key per row that stays while rows move: its place in the list as planned
    val keys = remember(shown) { java.util.IdentityHashMap<NaviTripPlan.Row, Int>().apply { shown.forEachIndexed { i, r -> put(r, i) } } }
    fun key(r: NaviTripPlan.Row) = keys[r] ?: -1
    // the destination too (19.11.2026: "das Ziel müsste man ja wohl auch greifen können und verschieben können, dass dann
    // das Zwischenziel zum Endziel wird"): whatever stands last after the move is the destination
    fun movable(r: NaviTripPlan.Row) = (r.kind == NaviTripPlan.Kind.OWN || r.kind == NaviTripPlan.Kind.DESTINATION) && r.at != null
    // Navi L-075 (06.12.2026: "Ladestops und Zwischenziele per Push und Hold verschieben und neu anordnen"): a charging
    // stop is held and drawn like an own stop. Drawn, it and the other charging stops are places of the driver's from
    // then on, in the order let go - also last, as the destination
    fun grabbable(r: NaviTripPlan.Row) = movable(r) || (r.kind == NaviTripPlan.Kind.CHARGE && r.charger != null)
    fun placeOf(r: NaviTripPlan.Row) = r.charger?.at ?: r.at!!
    var withCharge by remember { mutableStateOf(false) }
    fun orderOf(l: List<NaviTripPlan.Row>) = l.filter { if (withCharge) grabbable(it) else movable(it) }.map { placeOf(it) to it.name }
    val sortable = shown.count(::grabbable) >= 2

    Text(stringResource(R.string.mate_navi_route_list), style = MaterialTheme.typography.labelLarge, color = Mate.textDim)
    Spacer(Modifier.size(8.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        list.forEach { r ->
            val k = key(r)
            val dragging = dragKey == k
            val canDrag = sortable && grabbable(r)
            Column(Modifier.zIndex(if (dragging) 1f else 0f)
                .graphicsLayer { translationY = if (dragging) dragY else 0f; val sc = if (dragging) 1.03f else 1f; scaleX = sc; scaleY = sc }
                .onSizeChanged { heights[k] = it.height }) {
                Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).clip(RoundedCornerShape(16.dp))
                    .background(if (dragging) Mate.surfaceHigh else Mate.surface)
                    .then(if (r.kind == NaviTripPlan.Kind.CHARGE && r.charger != null)
                        Modifier.clickable { open = if (open === r.charger) null else r.charger; onOpened() } else Modifier)
                    .then(if (!canDrag) Modifier else Modifier.pointerInput(k, shown) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { held = shown; dragKey = k; dragY = 0f; withCharge = r.kind == NaviTripPlan.Kind.CHARGE; onOpened() },
                            onDrag = { ch, d ->
                                ch.consume()
                                dragY += d.y
                                val cur = list.indexOfFirst { key(it) == k }
                                // past half of the next own stop that way: it takes that one's place (charging stops are passed over)
                                // a charging stop held passes every place, the other charging stops too
                                fun stopsAt(x: NaviTripPlan.Row) = if (withCharge) grabbable(x) else movable(x)
                                val target = if (dragY > 0) (cur + 1 until list.size).firstOrNull { stopsAt(list[it]) }
                                    else (cur - 1 downTo 0).firstOrNull { stopsAt(list[it]) }
                                if (target != null) {
                                    // the rows it passes (charging stops between, then the own stop it takes the place of)
                                    val passed = if (target > cur) (cur + 1..target) else (target until cur)
                                    fun h(i: Int) = (heights[key(list[i])] ?: 0) + gap
                                    val shift = passed.sumOf { h(it).toDouble() }.toFloat()
                                    val half = shift - h(target) + (heights[key(list[target])] ?: 0) / 2f
                                    if ((target > cur && dragY > half) || (target < cur && -dragY > half)) {
                                        list = list.toMutableList().apply { add(target, removeAt(cur)) }
                                        dragY += if (target > cur) -shift else shift
                                    }
                                }
                            },
                            onDragEnd = {
                                dragKey = null; dragY = 0f
                                val order = orderOf(list)
                                if (order != orderOf(shown)) onReorder(order)
                            },
                            onDragCancel = { dragKey = null; dragY = 0f; list = shown })
                    })
                    .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (r.kind == NaviTripPlan.Kind.CHARGE) NetworkLogo(r.network, 30.dp, boltTint = Mate.warn)
                    else Box(Modifier.size(30.dp * 1.6f, 30.dp), contentAlignment = Alignment.Center) {
                        Icon(when (r.kind) { NaviTripPlan.Kind.OWN -> Icons.Rounded.Place; NaviTripPlan.Kind.FERRY -> Icons.Rounded.DirectionsBoat; else -> Icons.Rounded.Flag },
                            null, tint = Mate.accent, modifier = Modifier.size(30.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.name.ifBlank { stringResource(if (r.kind == NaviTripPlan.Kind.CHARGE) R.string.mate_navi_charger else R.string.mate_navi_plan_stop) },
                            style = MaterialTheme.typography.titleMedium, color = Mate.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val detail = when (r.kind) {
                            NaviTripPlan.Kind.CHARGE -> stringResource(R.string.mate_navi_charge_stop, pct(r.arrivePercent), pct(r.leavePercent),
                                (r.chargeMinutes ?: 0.0).roundToInt().coerceAtLeast(1))
                            NaviTripPlan.Kind.DESTINATION -> r.arrivePercent?.let { stringResource(R.string.mate_navi_plan_destination, "${pct(it)} %") }
                            NaviTripPlan.Kind.OWN -> null
                            NaviTripPlan.Kind.FERRY -> ferryDetail(r)
                        }
                        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall,
                            color = if (r.kind == NaviTripPlan.Kind.DESTINATION && (r.arrivePercent ?: 100.0) < reservePercent) Mate.warn else Mate.textDim, maxLines = 2)
                        if (r.overLimit) Text(stringResource(R.string.mate_navi_charge_over, net.prototux.aare.Settings(androidx.compose.ui.platform.LocalContext.current).chargeMaxLevel),
                            style = MaterialTheme.typography.bodySmall, color = Mate.warn)
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(Clock.format(r.arriveAtMillis), style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold, color = Mate.accent)
                        Text(distance(r.metresLeft), style = MaterialTheme.typography.bodySmall, color = Mate.textDim)
                    }
                    when {
                        r.kind == NaviTripPlan.Kind.CHARGE && r.charger != null ->
                            RowButton(Icons.Rounded.Close, stringResource(R.string.mate_navi_stop_remove)) { open = null; onRemove(r.charger) }
                        r.kind == NaviTripPlan.Kind.OWN && r.at != null && onRemoveOwn != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                            RowButton(Icons.Rounded.Close, stringResource(R.string.mate_navi_plan_remove_own)) {
                                open = null; onRemoveOwn(shown.filter { it.kind == NaviTripPlan.Kind.OWN && it.at != null && it !== r }.map { it.at!! to it.name }) }
                            if (canDrag) Icon(Icons.Rounded.DragIndicator, stringResource(R.string.mate_navi_plan_grip), tint = Mate.textDim,
                                modifier = Modifier.padding(horizontal = 8.dp).size(width = 22.dp, height = 32.dp))
                        }
                        canDrag -> Icon(Icons.Rounded.DragIndicator, stringResource(R.string.mate_navi_plan_grip), tint = Mate.textDim,
                            modifier = Modifier.padding(horizontal = 8.dp).size(width = 22.dp, height = 32.dp))
                        else -> Spacer(Modifier.width(8.dp))
                    }
                }
                // the other chargers near this stop (F3, as ABRP); one chosen plans the route over it
                if (r.kind == NaviTripPlan.Kind.CHARGE && r.charger != null && open === r.charger) {
                    // Navi L-064: the level to leave with, as planned or set once for this trip
                    if (onLevel != null) {
                        Spacer(Modifier.size(8.dp))
                        ChargeLevelChips(r.leavePercent, levelFor(r.charger), Modifier.padding(start = 32.dp)) { open = null; onLevel(r.charger, it) }
                    }
                    val alts = remember(r.charger, rows) { alternatives(r.charger) }
                    if (alts.isEmpty()) Text(stringResource(if (strict) R.string.mate_navi_alt_none_chosen else R.string.mate_navi_alt_none),
                        style = MaterialTheme.typography.bodySmall, color = Mate.textDim, modifier = Modifier.padding(start = 32.dp, top = 6.dp))
                    alts.forEach { a ->
                        Spacer(Modifier.size(6.dp))
                        Row(Modifier.padding(start = 32.dp).fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(12.dp)).background(Mate.surface)
                            .clickable { open = null; onReplace(r.charger, a.charger) }.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            NetworkLogo(a.charger.network, 26.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(NaviTripPlan.chargerName(a.charger, stringResource(R.string.mate_navi_charger)), style = MaterialTheme.typography.titleSmall,
                                    color = Mate.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val km = String.format(LocalConfiguration.current.locales[0], "%.0f", Math.abs(a.shiftM) / 1000)
                                Text(stringResource(if (a.shiftM < 0) R.string.mate_navi_alt_earlier else R.string.mate_navi_alt_later, km),
                                    style = MaterialTheme.typography.bodySmall, color = Mate.textDim)
                            }
                        }
                    }
                }
            }
        }
        // taken out by the driver: still there to take in again
        if (removed.isNotEmpty()) {
            Text(stringResource(R.string.mate_navi_stops_removed), style = MaterialTheme.typography.labelLarge, color = Mate.textDim,
                modifier = Modifier.padding(top = 6.dp))
            removed.forEach { c ->
                Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).clip(RoundedCornerShape(16.dp)).background(Mate.surface)
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).alpha(0.5f), verticalAlignment = Alignment.CenterVertically) {
                        NetworkLogo(c.network, 26.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(NaviTripPlan.chargerName(c, stringResource(R.string.mate_navi_charger)), style = MaterialTheme.typography.titleSmall,
                            color = Mate.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    RowButton(Icons.Rounded.Add, stringResource(R.string.mate_navi_stop_restore)) { onRestore(c) }
                }
            }
        }
    }
    // the plan as a whole: no charging stops, or the device's plan again
    val anyCharge = rows.any { it.kind == NaviTripPlan.Kind.CHARGE && it.charger != null }
    if (anyCharge || (canPlan && (removed.isNotEmpty() || rows.isNotEmpty()))) {
        Spacer(Modifier.size(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (anyCharge) WideButton(stringResource(R.string.mate_navi_stops_remove_all), Modifier.weight(1f), onRemoveAll)
            if (canPlan) WideButton(stringResource(R.string.mate_navi_stops_recalc), Modifier.weight(1f), onRecalc)
        }
    }
}

@Composable
private fun RowButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = Mate.text, modifier = Modifier.size(28.dp))
    }
}

@Composable
private fun WideButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(Mate.surface).clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = Mate.text, maxLines = 2)
    }
}

private fun pct(p: Double?) = (p ?: 0.0).coerceAtLeast(0.0).roundToInt()
