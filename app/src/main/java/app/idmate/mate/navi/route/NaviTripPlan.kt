// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DirectionsBoat
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.EditLocationAlt
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.idmate.mate.core.GeoMath
import app.idmate.mate.language.Clock
import app.idmate.mate.navi.charge.ChargeNetworks
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.charge.ChargerPlaces
import app.idmate.mate.navi.charge.NetworkLogo
import app.idmate.mate.navi.map.OWN_SNAP_M
import app.idmate.mate.navi.search.NaviSearch
import app.idmate.mate.navi.search.PanelHeader
import app.idmate.mate.theme.Mate
import kotlin.math.roundToInt
import net.prototux.aare.R
import org.maplibre.spatialk.geojson.Position

/**
 * The trip plan (O209, 16.11.2026: "zwischenhalte und ladestops wie beim tesla überblicken ... wo man überall anhält und
 * das auch ich während der navigation den plan wieder auf machen kann"): every stop still ahead in order - charging stops
 * with the level on arrival, the minutes charging and the level leaving, the driver's own stops - and the destination
 * with its level, each with the clock time of arrival and the way from here. Opened from the menu while guiding.
 */
internal object NaviTripPlan {
    enum class Kind { CHARGE, OWN, DESTINATION, FERRY }

    /** One line: [arriveAtMillis] clock time of arrival, [metresLeft] the way from here; levels only for a charging stop. */
    class Row(val kind: Kind, val name: String, val arriveAtMillis: Long, val metresLeft: Double,
              val arrivePercent: Double? = null, val leavePercent: Double? = null, val chargeMinutes: Double? = null,
              val network: String? = null, val at: Position? = null, val charger: Charger? = null,
              val overLimit: Boolean = false,
              /** a ferry: the minutes over the sea (the clock time is when the car reaches its port) */
              val ferryMinutes: Double? = null, val seaM: Double? = null,
              /** Navi L-056: the speed recommended on the stretch that ends here */
              val legKmh: Int? = null) {
        fun withLeg(kmh: Int?) = Row(kind, name, arriveAtMillis, metresLeft, arrivePercent, leavePercent, chargeMinutes, network, at, charger,
            overLimit, ferryMinutes, seaM, kmh)
    }

    /**
     * Navi L-056: each row with the speed recommended on the stretch that ends at it - [kmh] one per stretch from stop to
     * stop (the start to the first charging stop, …, the last to the destination), [passed] stretches already behind.
     */
    fun legSpeeds(rows: List<Row>, kmh: List<Int>?): List<Row> {
        if (kmh.isNullOrEmpty()) return rows
        var charges = 0
        return rows.map { r ->
            val k = charges.coerceAtMost(kmh.lastIndex)
            if (r.kind == Kind.CHARGE) charges++
            r.withLeg(kmh[k])
        }
    }

    /** The same on the way: the speeds kept by the chargers' places ([legs]), so stops already behind do not count. */
    fun legSpeeds(rows: List<Row>, legs: ChargeSpeed.Legs?): List<Row> {
        if (legs == null) return rows
        var cur = legs.toEnd
        return rows.asReversed().map { r ->
            if (r.kind == Kind.CHARGE) cur = legs.before(r.charger?.at ?: r.at)
            r.withLeg(cur)
        }.asReversed()
    }

    /** Another charger for a stop of the running trip (System L-092): [shiftM] before (-) or after it, the level on arrival there. */
    class Option(val charger: Charger, val shiftM: Double, val arrivePercent: Double?)

    /** A ferry on the route ([NaviFerries]): where it starts along the route (metres, seconds from the start), its ride. */
    class Ferry(val name: String, val metres: Double, val seconds: Double, val rideSeconds: Double, val seaM: Double)

    /** The ferries of a route from its steps: one per run of ferry steps, named after the first. */
    fun ferries(steps: List<Pair<Double, Double>>, isFerry: List<Boolean>, names: List<String?>): List<Ferry> {
        val out = ArrayList<Ferry>()
        var m = 0.0; var t = 0.0; var i = 0
        while (i < steps.size) {
            if (!isFerry[i]) { m += steps[i].first; t += steps[i].second; i++; continue }
            val m0 = m; val t0 = t; val name = names[i].orEmpty()
            while (i < steps.size && isFerry[i]) { m += steps[i].first; t += steps[i].second; i++ }
            out += Ferry(name, m0, t0, t - t0, m - m0)
        }
        return out
    }

    fun ferries(route: uniffi.ferrostar.Route): List<Ferry> =
        ferries(NaviWayTime.steps(route), route.steps.map { NaviFerries.isFerry(it) }, route.steps.map { it.roadName })

    /**
     * [marks] the stops before the destination along the guided route (NaviStops), [charges] the planned charging stops,
     * [own] the driver's own stops with their names, [drivenM]/[drivenS] how far and how long the car has come on the
     * route, [routeM]/[routeS] the whole route, [destinationPercent] the level at the destination when known.
     * The charging of the stops before one counts into its arrival, as the preview counts it.
     */
    fun rows(marks: List<NaviStops.Mark>, charges: List<ChargePlanner.Stop>, own: List<Pair<Position, String>>,
             drivenM: Double, drivenS: Double, routeM: Double, routeS: Double, nowMillis: Long,
             destination: String, destinationPercent: Double?, destinationAt: Position? = null, ferries: List<Ferry> = emptyList(),
             /** Navi I-081: what each waypoint is, as Mate asked for the route (NaviSession.viasOf) - then no guessing by distance */
             vias: List<NaviSession.Via>? = null,
             /** Navi I-084: the level at so many metres along the route ([levelAlong]) - for the driver's own stops, and the destination without [destinationPercent] */
             levelAt: ((Double) -> Double?)? = null,
             /** Navi I-085: seconds before the car goes on (what is left to charge at the stop it stands at) */
             waitS: Double = 0.0): List<Row> {
        val out = ArrayList<Row>()
        var chargedS = waitS
        val ahead = ferries.filter { it.metres + it.seaM > drivenM + PASSED_M }.toMutableList()
        /** the ferries before [metres] (all left with null) into the plan, in their place */
        fun ferriesBefore(metres: Double?) {
            while (ahead.isNotEmpty() && (metres == null || ahead[0].metres < metres)) {
                val f = ahead.removeAt(0)
                out += Row(Kind.FERRY, f.name, nowMillis + (((f.seconds - drivenS).coerceAtLeast(0.0) + chargedS) * 1000).toLong(),
                    (f.metres - drivenM).coerceAtLeast(0.0), ferryMinutes = f.rideSeconds / 60, seaM = f.seaM)
            }
        }
        // Navi I-078, I-080 (29.11.2026: "nicht dass er einfach irgendeine Ladestation in der Nähe des echten Zwischenziels
        // raussucht … an dem echten Zwischenziel hatte ich nicht vorgehabt zu laden"): each planned charger goes to the one
        // waypoint nearest to it (within SAME_M) - once; a waypoint nearer to one of the driver's own stops stays theirs
        val chargeAt = HashMap<Int, ChargePlanner.Stop>()
        for (c in charges) {
            val best = marks.indices.filter { marks[it].metres > drivenM + PASSED_M && it !in chargeAt }
                .minByOrNull { GeoMath.metres(c.charger.at, marks[it].at) } ?: continue
            val d = GeoMath.metres(c.charger.at, marks[best].at)
            // a waypoint nearer to an own stop stays the driver's - unless that stop lies at this very charger (I-088)
            val mine = own.minByOrNull { GeoMath.metres(it.first, marks[best].at) }
            if (d >= SAME_M || (mine != null && GeoMath.metres(mine.first, marks[best].at) < d &&
                    GeoMath.metres(mine.first, c.charger.at) > OWN_AT_CHARGER_M)) continue
            chargeAt[best] = c
        }
        // Navi I-089: each planned stop once - a second waypoint at the same charger (the own stop beside it) is no row of its own
        val shown = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<ChargePlanner.Stop, Boolean>())
        for ((k, m) in marks.withIndex()) {
            if (m.metres <= drivenM + PASSED_M) continue
            ferriesBefore(m.metres)
            val arrive = nowMillis + (((m.seconds - drivenS).coerceAtLeast(0.0) + chargedS) * 1000).toLong()
            val exact = vias?.takeIf { it.size == marks.size }?.get(k)
            // Navi I-088: a waypoint asked as a charger is the planned stop nearest to it - the place asked, or the driver's own
            // stop at that charger (picked from the search, a little off the charger's own point)
            val c = if (exact != null) exact.takeIf { it.charger }?.let { v -> charges.minByOrNull { GeoMath.metres(it.charger.at, v.at) }
                ?.takeIf { GeoMath.metres(it.charger.at, v.at) < SAME_M } } ?: chargeAt[k].takeIf { exact.charger } else chargeAt[k]
            if (c != null && !shown.add(c)) continue
            if (c != null) {
                out += Row(Kind.CHARGE, chargerName(c.charger), arrive, m.metres - drivenM, c.arrivePercent, c.leavePercent, c.chargeMinutes, c.charger.network,
                    charger = c.charger, overLimit = c.overLimit)
                chargedS += c.stayMinutes * 60
            } else {
                val mine = exact?.let { v -> own.firstOrNull { GeoMath.metres(it.first, v.at) < 1.0 } }
                    ?: own.minByOrNull { GeoMath.metres(it.first, m.at) }?.takeIf { GeoMath.metres(it.first, m.at) < OWN_SNAP_M }
                // the stop as the driver chose it (its place and name), for moving it in the plan
                out += Row(Kind.OWN, mine?.second.orEmpty(), arrive, m.metres - drivenM, arrivePercent = levelAt?.invoke(m.metres), at = mine?.first ?: m.at)
            }
        }
        ferriesBefore(null)
        out += Row(Kind.DESTINATION, destination, nowMillis + (((routeS - drivenS).coerceAtLeast(0.0) + chargedS) * 1000).toLong(),
            (routeM - drivenM).coerceAtLeast(0.0), arrivePercent = destinationPercent ?: levelAt?.invoke(routeM), at = destinationAt)
        return out
    }

    /**
     * Navi I-084 (29.11.2026: "Er zeigt den aktuellen Akkustand beim Laden hier an, aber nicht am Zwischenziel und
     * Endziel"): the level at a point [m] metres along the route - from [soc] at [fromM], less what the way takes there
     * ([usedTo]: percent used from [fromM] to a point), each charging stop on the way ([stops]: its place, the level it is
     * left with) charging up to that level (arrived above it: nothing to charge); [chargingTo]: the car stands at a charging
     * stop and charges up to this level first. A stop right at [m] is not charged yet (the level on arriving there).
     */
    fun levelAlong(soc: Double, fromM: Double, usedTo: (Double) -> Double, stops: List<Pair<Double, Double>>,
                   chargingTo: Double? = null): (Double) -> Double {
        val sorted = stops.sortedBy { it.first }
        return { m ->
            var level = maxOf(soc, chargingTo ?: soc); var at = fromM
            for ((place, leave) in sorted) {
                if (place >= m) break
                if (place < at) continue
                level -= usedTo(place) - usedTo(at)
                level = maxOf(level, leave); at = place
            }
            level - (usedTo(maxOf(m, at)) - usedTo(at))
        }
    }

    /** Percent of the battery [t] takes from its start to [m] metres along it (its energy between its points). */
    fun usedPercent(t: ChargePlanner.Track, capacityWh: Int, m: Double): Double {
        val ms = t.metres; if (ms.isEmpty()) return 0.0
        if (m <= ms.first()) return 0.0
        if (m >= ms.last()) return t.wh.last() / capacityWh * 100.0
        var i = java.util.Arrays.binarySearch(ms, m); if (i < 0) i = -i - 2
        val j = minOf(i + 1, ms.size - 1)
        val f = if (ms[j] > ms[i]) (m - ms[i]) / (ms[j] - ms[i]) else 0.0
        return (t.wh[i] + (t.wh[j] - t.wh[i]) * f) / capacityWh * 100.0
    }

    /** The network's name ("TotalEnergies", not its id "total"), else the operator's. */
    fun chargerName(c: Charger, unnamed: String = ""): String = "${(ChargeNetworks.name(c.network) ?: c.operator).ifBlank { unnamed }} · ${c.kw} kW"

    private const val PASSED_M = 30.0
    /** A waypoint and a stop this close are the same place. */
    /** A waypoint is a planned charger this close (I-078). */
    private const val SAME_M = NaviStops.STOP_MATCH_M
    /** Navi I-088: an own stop this close to a planned charger is that charging stop (picked from the search or the lists). */
    const val OWN_AT_CHARGER_M = 150.0
}

/**
 * The trip plan in the panel at the driver's side. With two or more of the driver's own stops each has a grip: held
 * (long press) and drawn up or down, it goes where it is let go - the others make way, animated - and [onReorder] plans
 * the trip in the new order (O222, 17.11.2026: "Lange drücken greifen und darein sortieren wo man mag ... Es braucht einen
 * Greifer damit der User sieht dass das geht"). Charging stops and the destination stay; the charging is planned anew.
 */
@Composable
internal fun androidx.compose.foundation.layout.ColumnScope.NaviTripPlanPanel(rows: List<NaviTripPlan.Row>, onBack: (() -> Unit)?, onClose: () -> Unit,
                               onReorder: (List<Pair<Position, String>>) -> Unit = {}, onEdit: ((List<Pair<Position, String>>) -> Unit)? = null,
                               /** a charging stop taken out during the trip, null: all of them (19.11.2026) */
                               onDropCharge: ((Charger?) -> Unit)? = null,
                               /** the battery now, for the start of the plan (System L-089) */
                               nowPercent: Double? = null,
                               /** the stop shown on the map now, and a stop tapped: the map flies there, the plan stays open (L-089) */
                               selected: Position? = null, onPick: ((NaviTripPlan.Row) -> Unit)? = null,
                               /** System L-092: other chargers for a stop, one shown on the map, one taken instead (only this stop changes) */
                               /** the stop whose alternatives are on the map now, how many, the one tapped on the map */
                               altFor: Charger? = null, altCount: Int = 0, altPicked: NaviTripPlan.Option? = null,
                               /** the stations on the map as a list too, nearest to the stop first (22.11.2026: "dass man dann auch eine Liste bekommt") */
                               altList: List<NaviTripPlan.Option> = emptyList(), onAltPick: (NaviTripPlan.Option) -> Unit = {},
                               onAlternatives: ((Charger) -> Unit)? = null, onAltClose: () -> Unit = {},
                               onSwap: ((Charger, Charger) -> Unit)? = null,
                               /** System L-097: the plan is the first thing while guiding - a stop, another destination, the menu */
                               onAddStop: (() -> Unit)? = null, onChangeDestination: (() -> Unit)? = null, onMenu: (() -> Unit)? = null,
                               /** Navi I-086: an own stop taken out - the own stops left, in their order */
                               onDropOwn: ((List<Pair<Position, String>>) -> Unit)? = null,
                               /** Navi I-086: an own stop held (not moved) - put another in its place */
                               onReplaceOwn: ((Position) -> Unit)? = null,
                               /** Navi L-064: the level set for a charging stop (null: as planned), and the one set now */
                               onLevel: ((Charger, Double?) -> Unit)? = null, levelFor: (Charger) -> Double? = { null }) {
    PanelHeader(stringResource(R.string.mate_navi_plan), onBack, onClose)
    // System L-097 (22.11.2026: "wenn wir unten auf das Ziel und das Zwischenziel drücken, dann geht erst der Routenplaner auf
    // und von dem Routenplaner aus kommen wir auf den Auswahlpanel … wie bei Tesla"): the usual steps right at the top
    if (onAddStop != null || onChangeDestination != null || onMenu != null) {
        Spacer(Modifier.size(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            @Composable fun Act(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, go: () -> Unit) =
                Row(modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(Mate.surface).clickable(onClick = go)
                    .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(icon, null, tint = Mate.accent, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(label, style = MaterialTheme.typography.titleSmall, color = Mate.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            onAddStop?.let { Act(Icons.Rounded.AddLocationAlt, stringResource(R.string.mate_navi_plan_add_stop), Modifier.weight(1f), it) }
            onChangeDestination?.let { Act(Icons.Rounded.EditLocationAlt, stringResource(R.string.mate_navi_plan_change), Modifier.weight(1f), it) }
            onMenu?.let { Act(Icons.Rounded.Apps, stringResource(R.string.mate_navi_plan_more), Modifier, it) }
        }
    }
    Spacer(Modifier.size(12.dp))
    // System L-089 (22.11.2026: "dass wir angezeigt bekommen, wie viele Kilometer fahren wir gerade, dann kommt ein
    // Ladestopp, wie viele Kilometer fahren wir dazwischen … bis zum Ziel. Dass wir wirklich einen Reiseplan sehen"):
    // a line from here through each stop to the destination, each stretch with its kilometres and driving time
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(Modifier.size(32.dp * 1.6f, 28.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.layout.Box(Modifier.size(18.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Mate.accent))
        }
        Spacer(Modifier.width(16.dp))
        Text(stringResource(R.string.mate_navi_plan_start), style = MaterialTheme.typography.titleMedium, color = Mate.text, modifier = Modifier.weight(1f))
        if (nowPercent != null) Text(pct(nowPercent), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Mate.text)
    }
    var dragKey by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    // while a row is held the plan stays as it was taken (Navi I-052d: recomputed every 50 m while driving, the gesture
    // went on with a list no longer shown); the gesture starts anew with the rows shown
    var held by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(rows) }
    val shown = if (dragKey != null) held else rows
    var list by androidx.compose.runtime.remember(shown) { androidx.compose.runtime.mutableStateOf(shown) }
    var dragY by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var movedPx by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val holdSlopPx = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }
    // Navi L-075: a charging stop is held and drawn like an own stop; drawn, the charging stops ahead are places of the
    // driver's from then on, in the order let go
    fun own(x: NaviTripPlan.Row) = x.kind == NaviTripPlan.Kind.OWN && x.at != null
    fun grabbable(x: NaviTripPlan.Row) = own(x) || (x.kind == NaviTripPlan.Kind.CHARGE && x.charger != null)
    var withCharge by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    fun orderOf(l: List<NaviTripPlan.Row>) = l.filter { if (withCharge) grabbable(it) else own(it) }.map { (it.charger?.at ?: it.at!!) to it.name }
    val sortable = shown.count(::grabbable) >= 2
    val stepPx = with(androidx.compose.ui.platform.LocalDensity.current) { (88.dp + LEG_H + 4.dp).toPx() }
    // one key per row of the plan, kept while rows move (two charging stops of one network have the same name - the
    // same key brought Mate down, 17.11.2026)
    val keys = androidx.compose.runtime.remember(shown) { java.util.IdentityHashMap<NaviTripPlan.Row, String>().apply { shown.forEachIndexed { i, r -> put(r, "$i") } } }
    fun key(r: NaviTripPlan.Row) = keys[r] ?: r.hashCode().toString()
    val startedAt = androidx.compose.runtime.remember(shown) { System.currentTimeMillis() }
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(list, key = { key(it) }) { r ->
            val dragging = dragKey == key(r)
            // Navi I-086: held without moving, an own stop is put another in its place (held and moved: it moves, O222)
            val canDrag = if (own(r)) sortable || onReplaceOwn != null else sortable && grabbable(r)
            val place = r.charger?.at ?: r.at
            val isSelected = selected != null && place != null && GeoMath.metres(selected, place) < 30
            Column(Modifier.then(if (dragging) Modifier else Modifier.animateItem()).zIndex(if (dragging) 1f else 0f)
                .graphicsLayer { translationY = if (dragging) dragY else 0f }) {
            // the stretch before this stop: from the previous one (or from here) - its kilometres and the driving time
            val i = list.indexOfFirst { key(it) == key(r) }
            val prev = list.getOrNull(i - 1)
            val legM = (r.metresLeft - (prev?.metresLeft ?: 0.0)).coerceAtLeast(0.0)
            val leftAt = prev?.let { it.arriveAtMillis + (((it.chargeMinutes ?: 0.0) + (it.ferryMinutes ?: 0.0)) * 60_000).toLong() } ?: startedAt
            val legMin = ((r.arriveAtMillis - leftAt) / 60_000.0).coerceAtLeast(0.0)
            Row(Modifier.fillMaxWidth().height(LEG_H).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(Modifier.size(32.dp * 1.6f, LEG_H), contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.layout.Box(Modifier.size(4.dp, LEG_H).clip(RoundedCornerShape(2.dp)).background(Mate.textFaint))
                }
                Spacer(Modifier.width(16.dp))
                Text(stringResource(R.string.mate_navi_plan_leg, if (legM >= 10_000) "%d km".format((legM / 1000).roundToInt()) else NaviSearch.distanceText(legM, 10, rounded = true), duration(legMin)) +
                    (r.legKmh?.let { " · " + androidx.compose.ui.res.stringResource(R.string.mate_navi_plan_leg_speed, it) } ?: ""), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, color = Mate.textDim)
            }
            Row(Modifier.graphicsLayer { val sc = if (dragging) 1.03f else 1f; scaleX = sc; scaleY = sc }
                .fillMaxWidth().heightIn(min = 88.dp).clip(RoundedCornerShape(18.dp)).background(if (dragging || isSelected) Mate.surfaceHigh else Mate.surface)
                .then(if (isSelected) Modifier.border(2.dp, Mate.accent, RoundedCornerShape(18.dp)) else Modifier)
                .then(if (onPick != null && place != null) Modifier.clickable { onPick(r) } else Modifier)
                .then(if (!canDrag) Modifier else Modifier.pointerInput(key(r), shown) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { held = shown; dragKey = key(r); dragY = 0f; movedPx = 0f; withCharge = r.kind == NaviTripPlan.Kind.CHARGE },
                        onDrag = { ch, d ->
                            ch.consume()
                            dragY += d.y; movedPx += Math.abs(d.y) + Math.abs(d.x)
                            val cur = list.indexOfFirst { key(it) == key(r) }
                            // past half a row: it takes the place of the next own stop that way (charging stops are passed over)
                            val target = when {
                                dragY > stepPx / 2 -> (cur + 1 until list.size).firstOrNull { if (withCharge) grabbable(list[it]) else own(list[it]) }
                                dragY < -stepPx / 2 -> (cur - 1 downTo 0).firstOrNull { if (withCharge) grabbable(list[it]) else own(list[it]) }
                                else -> null
                            }
                            if (target != null) {
                                list = list.toMutableList().apply { add(target, removeAt(cur)) }
                                dragY -= stepPx * (target - cur)
                            }
                        },
                        onDragEnd = {
                            dragKey = null; dragY = 0f
                            val order = orderOf(list)
                            if (order != orderOf(shown)) onReorder(order)
                            else if (movedPx < holdSlopPx && own(r)) onReplaceOwn?.invoke(r.at!!)
                        },
                        onDragCancel = { dragKey = null; dragY = 0f; list = shown })
                })
                .padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                // a charging stop: its network's logo (O210); the others in a slot of the same width, so the names line up
                if (r.kind == NaviTripPlan.Kind.CHARGE) NetworkLogo(r.network, 32.dp)
                else androidx.compose.foundation.layout.Box(Modifier.size(32.dp * 1.6f, 32.dp), contentAlignment = Alignment.Center) {
                    Icon(when (r.kind) { NaviTripPlan.Kind.OWN -> Icons.Rounded.Flag; NaviTripPlan.Kind.FERRY -> Icons.Rounded.DirectionsBoat; else -> Icons.Rounded.Place },
                        null, tint = Mate.accent, modifier = Modifier.size(32.dp))
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.name.ifBlank { stringResource(R.string.mate_navi_plan_stop) }, style = MaterialTheme.typography.titleMedium,
                        color = Mate.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // Navi L-051: where the charger stands, small under its name ("Hermsdorf · A 9")
                    r.charger?.let { ch ->
                        val ctx = androidx.compose.ui.platform.LocalContext.current
                        androidx.compose.runtime.LaunchedEffect(ch) { ChargerPlaces.load(ctx, ch) }
                        ChargerPlaces.of(ch)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Mate.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    val detail = when (r.kind) {
                        NaviTripPlan.Kind.CHARGE -> stringResource(R.string.mate_navi_plan_charge, pct(r.arrivePercent), (r.chargeMinutes ?: 0.0).roundToInt(), pct(r.leavePercent))
                        NaviTripPlan.Kind.DESTINATION -> r.arrivePercent?.let { stringResource(R.string.mate_navi_plan_destination, pct(it)) }
                        NaviTripPlan.Kind.OWN -> r.arrivePercent?.let { stringResource(R.string.mate_navi_plan_own, pct(it)) }
                        NaviTripPlan.Kind.FERRY -> ferryDetail(r)
                    }
                    if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = Mate.textDim, maxLines = 1)
                }
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(Clock.format(r.arriveAtMillis), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold, color = Mate.accent)
                    Text(NaviSearch.distanceText(r.metresLeft, 10, rounded = true), style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
                }
                // 19.11.2026 ("Im Reiseplan der Navi-App möchte ich Ladestationen entfernen, damit ich auch ohne festgelegte
                // Ladestops reisen kann"): a charging stop taken out right here, the route goes on without it
                if (r.kind == NaviTripPlan.Kind.CHARGE && r.charger != null && onDropCharge != null) {
                    Spacer(Modifier.width(8.dp))
                    androidx.compose.foundation.layout.Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(Mate.surfaceHigh)
                        .clickable { onDropCharge(r.charger) }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.mate_navi_plan_remove_charge), tint = Mate.text, modifier = Modifier.size(28.dp))
                    }
                }
                // Navi I-086 (29.11.2026: "Zwischenziele brauchen genauso das X wie Ladestopps"): an own stop taken out, the
                // route planned anew over the ones left
                if (r.kind == NaviTripPlan.Kind.OWN && r.at != null && onDropOwn != null) {
                    Spacer(Modifier.width(8.dp))
                    androidx.compose.foundation.layout.Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(Mate.surfaceHigh)
                        .clickable { onDropOwn(shown.filter { it.kind == NaviTripPlan.Kind.OWN && it.at != null && it !== r }.map { it.at!! to it.name }) },
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.mate_navi_plan_remove_own), tint = Mate.text, modifier = Modifier.size(28.dp))
                    }
                }
                // the grip: here a stop can be held and moved
                // the grip (O227: six dots for what can be moved, narrow - it takes little room)
                if (canDrag) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.DragIndicator, stringResource(R.string.mate_navi_plan_grip), tint = Mate.textDim,
                        modifier = Modifier.size(width = 22.dp, height = 32.dp))
                }
            }
            // System L-092 (22.11.2026: "wenn ich auf die Ladesäule drücke … dass ich dann noch sagen kann, Alternativen anzeigen
            // … andere aus meinem Filter zugelassene Ladesäulen in der Nähe, die ich noch erreichen kann … und dann will ich
            // diese Alternative vielleicht auswählen"; "nur um die Alternative für diese eine Station … ohne neu zu planen")
            val ch = r.charger
            // L-092, second form (22.11.2026: "nur einblenden, wenn ich sage, ich möchte eine Alternative … einfach einen Knopf
            // Alternativen anzeigen. Und dann öffnet er auf der Map alle Stationen, die in der Nähe sind, so dass ich dann da
            // reinzoomen könnte und sagen kann, ja, die passt mir eher"): the button, then the stations on the map, one tapped
            // there comes here with "Nehmen"
            // Navi L-064: the stop tapped - its level to leave with, as planned or set once
            if (r.kind == NaviTripPlan.Kind.CHARGE && ch != null && onLevel != null && isSelected) {
                Spacer(Modifier.size(8.dp))
                ChargeLevelChips(r.leavePercent, levelFor(ch), Modifier.padding(start = 40.dp)) { onLevel(ch, it) }
            }
            if (r.kind == NaviTripPlan.Kind.CHARGE && ch != null && onAlternatives != null && onSwap != null && (isSelected || altFor === ch)) {
                Spacer(Modifier.size(6.dp))
                if (altFor !== ch) {
                    androidx.compose.foundation.layout.Box(Modifier.padding(start = 40.dp).fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(14.dp))
                        .background(Mate.surface).clickable { onAlternatives(ch) }, contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.mate_navi_plan_alternatives), style = MaterialTheme.typography.titleSmall, color = Mate.accent)
                    }
                } else {
                    Row(Modifier.padding(start = 40.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (altCount == 0) stringResource(R.string.mate_navi_alt_none_chosen)
                            else androidx.compose.ui.res.pluralStringResource(R.plurals.mate_navi_alt_on_map, altCount, altCount),
                            style = MaterialTheme.typography.bodyMedium, color = Mate.textDim, modifier = Modifier.weight(1f))
                        Text(stringResource(R.string.mate_navi_alt_hide), style = MaterialTheme.typography.titleSmall, color = Mate.accent,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onAltClose() }.heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 14.dp))
                    }
                    // the list beside the map: the nearest first, the picked one framed with "Nehmen" (the map's logos say the same)
                    (altList.sortedBy { Math.abs(it.shiftM) }.take(ALT_LIST_MAX).let { l -> if (altPicked != null && altPicked !in l) listOf(altPicked) + l else l }).forEach { o ->
                        val picked = o === altPicked
                        Spacer(Modifier.size(6.dp))
                        Row(Modifier.padding(start = 40.dp).fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (picked) Mate.surfaceHigh else Mate.surface)
                            .then(if (picked) Modifier.border(2.dp, Mate.accent, RoundedCornerShape(14.dp)) else Modifier)
                            .clickable { onAltPick(o) }
                            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            NetworkLogo(o.charger.network, 26.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(NaviTripPlan.chargerName(o.charger, stringResource(R.string.mate_navi_charger)), style = MaterialTheme.typography.titleSmall,
                                    color = Mate.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                // L-051: the alternative's place too
                                val ctx = androidx.compose.ui.platform.LocalContext.current
                                androidx.compose.runtime.LaunchedEffect(o.charger) { ChargerPlaces.load(ctx, o.charger) }
                                ChargerPlaces.of(o.charger)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Mate.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                val kmText = String.format(java.util.Locale.getDefault(), "%.0f", Math.abs(o.shiftM) / 1000)
                                val where = stringResource(if (o.shiftM < 0) R.string.mate_navi_alt_earlier else R.string.mate_navi_alt_later, kmText)
                                Text(o.arrivePercent?.let { stringResource(R.string.mate_navi_alt_arrive, where, pct(it)) } ?: where,
                                    style = MaterialTheme.typography.bodySmall, color = Mate.textDim, maxLines = 1)
                            }
                            if (picked) Text(stringResource(R.string.mate_navi_alt_take), style = MaterialTheme.typography.titleSmall, color = Mate.onAccent,
                                modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Mate.accent).clickable { onSwap(ch, o.charger) }
                                    .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 14.dp))
                        }
                    }
                }
            }
            }
        }
    }
    // all charging stops out at once: on to the destination on what the battery holds
    if (onDropCharge != null && rows.count { it.kind == NaviTripPlan.Kind.CHARGE } >= 1) {
        Spacer(Modifier.size(16.dp))
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(18.dp)).background(Mate.surface)
            .clickable { onDropCharge(null) }, contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.mate_navi_plan_no_charging), style = MaterialTheme.typography.titleMedium, color = Mate.text)
        }
    }
    // L-035: take charging stops out or in, or plan them anew - in the preview of the route from here
    if (onEdit != null) {
        Spacer(Modifier.size(16.dp))
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(18.dp)).background(Mate.surface)
            .clickable { onEdit(rows.filter { it.kind == NaviTripPlan.Kind.OWN && it.at != null }.map { it.at!! to it.name }) },
            contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.mate_navi_plan_edit), style = MaterialTheme.typography.titleMedium, color = Mate.text)
        }
    }
}

private fun pct(p: Double?) = "${(p ?: 0.0).coerceAtLeast(0.0).roundToInt()} %"

/**
 * Navi L-064 (29.11.2026: "beim Bearbeiten der Ladestationen möchte ich einmalig sagen: hier würde ich gerne bis 80 % laden
 * oder weiter"): the level to leave a charging stop with - as planned, or one the driver sets for this trip.
 */
@Composable
internal fun ChargeLevelChips(planned: Double?, chosen: Double?, modifier: Modifier = Modifier, onPick: (Double?) -> Unit) {
    Column(modifier) {
        Text(stringResource(R.string.mate_navi_plan_level), style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
        Spacer(Modifier.size(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun Chip(label: String, on: Boolean, pick: () -> Unit) =
                androidx.compose.foundation.layout.Box(Modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (on) Mate.accent else Mate.surface).clickable(onClick = pick).padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center) {
                    Text(label, style = MaterialTheme.typography.titleSmall, color = if (on) Mate.surface else Mate.text, maxLines = 1)
                }
            Chip(stringResource(R.string.mate_navi_plan_level_planned, pct(planned)), chosen == null) { onPick(null) }
            for (v in LEVEL_CHOICES) Chip("$v %", chosen != null && Math.round(chosen).toInt() == v) { onPick(v.toDouble()) }
        }
    }
}
/** Navi L-064: the levels offered to leave a charging stop with. */
private val LEVEL_CHOICES = listOf(70, 80, 90, 100)
/** How many alternatives the list shows (the map shows all of them). */
private const val ALT_LIST_MAX = 8
/** The height of a stretch's line between two stops. */
private val LEG_H = 40.dp
private fun duration(min: Double): String { val m = min.roundToInt(); return if (m >= 60) "%d h %02d min".format(m / 60, m % 60) else "$m min" }
/** A ferry's line in the plan: the sea and the ride, without energy (as IDmate counts it). */
@Composable
internal fun ferryDetail(r: NaviTripPlan.Row): String {
    val min = (r.ferryMinutes ?: 0.0).roundToInt()
    val ride = if (min >= 60) "%d h %02d".format(min / 60, min % 60) else "$min min"
    return stringResource(R.string.mate_navi_plan_ferry, ((r.seaM ?: 0.0) / 1000).roundToInt(), ride)
}
