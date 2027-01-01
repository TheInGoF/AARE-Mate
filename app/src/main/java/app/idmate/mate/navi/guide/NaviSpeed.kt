// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import app.idmate.mate.core.distance
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.SatelliteAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.idmate.mate.language.Clock
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.map.floatEdge
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.search.NaviSearch
import app.idmate.mate.navi.charge.lowFrame
import app.idmate.mate.theme.Mate
import kotlin.math.roundToInt

/**
 * The driver's speed and the speed limit, above Mate's controls at the bottom left (wish of 16.11.2026; N2: both, with
 * the country's signs; specification F-07: "unbekannt" rather than a guess, F-09: the own speed from GPS). The limit
 * comes from the route ([NaviLimits]); without one known here no sign is shown.
 */
@Composable
internal fun NaviSpeed(kmh: Double?, limitKmh: Int?, modifier: Modifier, from: NaviSpeedSource.From? = null, adviseKmh: Int? = null,
                       /** Navi L-058: a long press on the advice sign - the travel speed for today */
                       onAdviceHold: (() -> Unit)? = null,
                       /** Navi L-027: a tap on the sign (without one: on the speed) - the sign here is another */
                       onSign: (() -> Unit)? = null,
                       clock: () -> Long = { 0L }) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val sign = limitKmh != null && (limitKmh > 0 || limitKmh == NaviLimits.UNLIMITED)
        val fix = if (onSign == null) Modifier else Modifier.clickable(
            onClickLabel = androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_sign_fix), onClick = onSign)
        val over = kmh != null && limitKmh != null && limitKmh > 0 && kmh > limitKmh + 3
        Box(Modifier.widthIn(min = 96.dp).floatEdge(RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).background(Mate.cardSolid)
            .then(if (sign) Modifier else fix)) {
            Column(Modifier.align(Alignment.Center).padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(kmh?.roundToInt()?.toString() ?: "–", style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold, color = if (over) Mate.warn else Mate.text)
                Text("km/h", style = MaterialTheme.typography.labelSmall, color = Mate.textDim)
            }
            // where the speed comes from (System L-088): a small satellite for the GPS, a small speedometer for the car's
            if (from != null) androidx.compose.material3.Icon(
                if (from == NaviSpeedSource.From.GPS) androidx.compose.material.icons.Icons.Rounded.SatelliteAlt else androidx.compose.material.icons.Icons.Rounded.Speed,
                androidx.compose.ui.res.stringResource(if (from == NaviSpeedSource.From.GPS) net.prototux.aare.R.string.mate_navi_speed_gps else net.prototux.aare.R.string.mate_navi_speed_car),
                tint = Mate.textDim, modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 5.dp).size(17.dp))
        }
        // no limit known here: no sign at all rather than a grey placeholder (16.11.2026: "wenn er wirklich mal keine
        // tempo daten hat dann kann das schild auch ausgeblendet werden"); "unlimited" keeps its own sign
        if (sign && limitKmh != null) Box(Modifier.semantics(mergeDescendants = true) {}) {
            LimitSign(limitKmh, over, clock)
            // the key lies over the sign, not round it: a clip there would cut the edge off while the sign breathes
            Box(Modifier.matchParentSize().clip(androidx.compose.foundation.shape.CircleShape).then(fix))
        }
        // Navi L-056: the speed recommended for this stretch, as the blue sign of an advisory speed - only where the road
        // is known to allow more (no limit, or a higher one); a friendly hint, no tone
        if (adviseKmh != null && limitKmh != null && (limitKmh == NaviLimits.UNLIMITED || limitKmh > adviseKmh))
            AdviceSign(adviseKmh, 64.dp, onAdviceHold)
    }
}

/** The blue square of an advisory speed (Germany's sign 380): white number on blue; [onHold]: a long press on it. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun AdviceSign(kmh: Int, size: androidx.compose.ui.unit.Dp, onHold: (() -> Unit)? = null) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 8)).background(Color(0xFF0B57A4))
        .then(if (onHold == null) Modifier else Modifier.combinedClickable(onClick = {}, onLongClick = onHold)).padding(size / 16)
        .border(size / 32, Color.White, RoundedCornerShape(size / 10)), contentAlignment = Alignment.Center) {
        Text(kmh.toString(), color = Color.White, fontWeight = FontWeight.Bold,
            fontSize = (size.value * (if (kmh >= 100) 0.36f else 0.46f)).sp)
    }
}

/** Germany's sign: a white face in a red ring, the number black; no limit ([NaviLimits.UNLIMITED]): sign 282. */
@Composable
internal fun LimitSign(limit: Int, over: Boolean, clock: () -> Long, size: androidx.compose.ui.unit.Dp = 76.dp) {
    // over the limit the sign breathes (wish of 16.11.2026 "soll das limit zeichen wabern"): grows a little and back.
    // In the map's own beat ([clock], the glide's time, read only in the layer): an endless animation of its own asked
    // for every display frame - 60 a second over the whole car screen while the map ran at 30 (16.11.2026)
    // ... but only for the first 20 s of an overspeed (O195, 16.11.2026: "nach 20s limit überschreitung sollte auch das
    // zeichen aufhören zu atmen"); a new limit or coming back under starts it afresh
    val since = androidx.compose.runtime.remember(over, limit) { if (over) android.os.SystemClock.elapsedRealtime() else 0L }
    fun scale(): Float {
        if (!over || android.os.SystemClock.elapsedRealtime() - since > BREATHE_MS) return 1f
        val t = (clock() % 1400L) / 1400.0
        return (1.0 + 0.06 * (1 - Math.cos(t * 2 * Math.PI))).toFloat()
    }
    val face = Mate.signFace
    val ring = Mate.signRing
    if (limit == NaviLimits.UNLIMITED) { EndOfLimits(size); return }
    Box(Modifier.size(size).graphicsLayer { scaleX = scale(); scaleY = scale() }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val r = this.size.minDimension / 2
            drawCircle(face, radius = r)
            if (over) drawCircle(ring.copy(alpha = (scale() - 1f) * 3f), radius = r * 1.08f, style = Stroke(r * 0.12f))
            drawCircle(ring, radius = r - r * 0.1f, style = Stroke(r * 0.2f))
        }
        Text(limit.toString(), fontSize = (size.value * (if (limit >= 100) 24 else 28) / 76).sp, fontWeight = FontWeight.Bold,
            color = Mate.signText)
    }
}

/** No limit (German motorway): sign 282 "end of all limits" - white, a thin black ring, five slanting black stripes. */
@Composable
private fun EndOfLimits(size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        drawCircle(Mate.signFace, radius = r)
        drawCircle(Mate.signText, radius = r - 1.5f, style = Stroke(3f))
        // the stripes run from bottom left to top right and end on a circle inside the ring, as on the sign: the middle
        // one the longest, the outer ones shorter (they were all as long, the outer ones reaching almost to the edge)
        val c = center
        val inner = r * 0.84f
        val diag = (1 / Math.sqrt(2.0)).toFloat()
        for (k in -2..2) {
            val d = k * r * 0.2f                                  // the stripe's distance from the middle, across it
            val half = Math.sqrt((inner * inner - d * d).toDouble()).toFloat()
            val mx = c.x + d * diag; val my = c.y + d * diag      // across: towards bottom right
            drawLine(Mate.signText, androidx.compose.ui.geometry.Offset(mx - half * diag, my + half * diag),
                androidx.compose.ui.geometry.Offset(mx + half * diag, my - half * diag), strokeWidth = r * 0.07f)
        }
    }
}

/** What is left of the trip: distance, time and the clock time of arrival, on a Mate tile. */
@Composable
internal fun NaviEta(metersLeft: Double, secondsLeft: Double, modifier: Modifier, next: NaviStops.Ahead? = null, nextCharger: Boolean = false,
                     /** O237: inside a jam, the seconds to its end and the metres it still goes */
                     jamLeft: Pair<Double, Double>? = null,
                     /** Navi L-073: the battery's level on arrival, in the line of the stop it is counted for (was a tile of its own) */
                     charge: app.idmate.mate.navi.charge.NaviCharge.Arrival? = null,
                     /** System L-147 V5, Navi I-114: the key "›" on the tile (a tap anywhere on it opens the trip plan) */
                     planKey: Boolean = false, onClick: () -> Unit = {}) {
    val spreadText = charge?.spread?.let { androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_charge_spread, maxOf(1, it.roundToInt())) }
    val levelText = charge?.let { "${it.percent.coerceAtLeast(0.0).roundToInt()} %" }
    // at the next charger: in the charger's line; at the destination (or with no line for the stop): with the destination's figures
    val inStopLine = charge != null && charge.atCharger && next != null
    // a tap opens the trip plan (a stop, another destination, the route options, the end): the key "›" says so
    // as wide as its widest row (the line between them must not stretch the tile over the screen)
    Column(modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max).floatEdge(RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).background(Mate.cardSolid)
        .clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp)) {
        // O206: the next stop on the way in one slim line above the destination's figures - a bolt for a charging stop,
        // a flag for a stop of the driver's; the same three values, small
        // O237 ("im Stau die Zeit im Stau anzeigen"): in a jam, how long it still lasts, in one slim line on top
        if (jamLeft != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Icon(Icons.Rounded.Traffic, null, tint = Mate.warn, modifier = Modifier.size(20.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_jam_left, duration(jamLeft.first)),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Mate.warn)
                Text(" · " + distance(jamLeft.second), style = MaterialTheme.typography.titleSmall, color = Mate.text)
            }
            androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(1.dp).background(Mate.textFaint.copy(alpha = 0.4f)))
            androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
        }
        if (next != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Icon(if (nextCharger) Icons.Rounded.Bolt else Icons.Rounded.Flag,
                    null, tint = Mate.accent, modifier = Modifier.size(20.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                Text(clock(next.secondsLeft), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Mate.accent)
                Text(" · " + duration(next.secondsLeft) + " · " + distance(next.metresLeft), style = MaterialTheme.typography.titleSmall, color = Mate.text)
                if (inStopLine && levelText != null) {
                    Text(" · ", style = MaterialTheme.typography.titleSmall, color = Mate.text)
                    androidx.compose.material3.Icon(Icons.Rounded.BatteryStd, null, tint = if (charge!!.needsCharge) Mate.warn else Mate.textSoft, modifier = Modifier.size(18.dp))
                    Text(" $levelText", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = if (charge.needsCharge) Mate.warn else Mate.text)
                    spreadText?.let { Text(" $it", style = MaterialTheme.typography.labelSmall, color = Mate.textDim) }
                }
            }
            androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(1.dp).background(Mate.textFaint.copy(alpha = 0.4f)))
            androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            EtaValue(clock(secondsLeft), androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_eta_arrival), Mate.accent)
            EtaValue(duration(secondsLeft), androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_eta_time), Mate.text)
            EtaValue(distance(metersLeft), androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_eta_distance), Mate.text)
            if (charge != null && !inStopLine && levelText != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Navi L-079: below what the driver wants at the destination, the level is framed in orange - the
                    // warning colour and the plus pole only where a charge is needed
                    Column(Modifier.lowFrame(charge.low), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(levelText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = if (charge.needsCharge) Mate.warn else Mate.text)
                            spreadText?.let { Text(" $it", style = MaterialTheme.typography.labelSmall, color = Mate.textDim, modifier = Modifier.padding(bottom = 3.dp)) }
                        }
                        Text(androidx.compose.ui.res.stringResource(if (charge.atCharger) net.prototux.aare.R.string.mate_navi_charge_at_charger else net.prototux.aare.R.string.mate_navi_charge_at_destination),
                            style = MaterialTheme.typography.labelSmall, color = Mate.textDim)
                    }
                    // the plus pole: a charge needed that is not planned
                    if (charge.needsCharge && !charge.atCharger) app.idmate.mate.navi.charge.PlusPole(Modifier.padding(start = if (charge.low) 16.dp else 8.dp).size(26.dp))
                }
            }
            // System L-147 V5 (06.12.2026, review of the operation: the tile opens the trip plan, but did not look like a
            // button - only a small arrow): a key on the tile. Navi I-114 (10.12.2026: "Eigentlich muss da auch gar nicht
            // Reiseplan stehen, sondern es reicht vielleicht der Pfeil ... Ich muss ja nicht jeden Button beschreiben"):
            // the chevron alone on the key, its word only for the screen reader - the tile is that much shorter
            if (planKey) {
                val plan = androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_plan)
                androidx.compose.foundation.layout.Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Mate.surface), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Icon(Icons.Rounded.ChevronRight, plan, tint = Mate.accent, modifier = Modifier.size(28.dp))
                }
            }
        }
    }
}

@Composable
private fun duration(s: Double): String = app.idmate.mate.core.duration(s / 60)

private fun clock(s: Double): String = Clock.format(System.currentTimeMillis() + (s * 1000).toLong())

@Composable
private fun EtaValue(value: String, label: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = Mate.textDim)
    }
}

/** How long the limit sign breathes in one overspeed (O195). */
private const val BREATHE_MS = 20_000L

/**
 * Navi L-058: the travel speed for today - Automatik (the quickest arrival, as advised) or one speed on the open road;
 * large keys, one tap.
 */
@Composable
internal fun NaviTravelSpeedCard(current: Int?, modifier: Modifier, onPick: (Int?) -> Unit, onClose: () -> Unit,
                                 /** Navi L-059: the travel style for today (null: a speed is chosen) */
                                 style: TravelSpeed.Style? = null, onStyle: (TravelSpeed.Style) -> Unit = {}) {
    Column(modifier.floatEdge(RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(Mate.cardSolid).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_travel_speed), style = MaterialTheme.typography.titleLarge,
                color = Mate.text, modifier = Modifier.weight(1f))
            // Navi L-071: a key of the size of the panels' own (the bare cross was 48 px to hit)
            Box(Modifier.size(52.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Mate.plate).clickable(onClick = onClose),
                contentAlignment = Alignment.Center) { Text("✕", color = Mate.text, fontSize = 22.sp) }
        }
        @Composable
        fun key(label: String, on: Boolean, pick: () -> Unit) = Box(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(16.dp))
            .background(if (on) Mate.accent else Mate.surface).clickable(onClick = pick), contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = if (on) Mate.onAccent else Mate.text, fontWeight = FontWeight.SemiBold)
        }
        // Navi L-059: the three styles; then one fixed speed
        for (st in TravelSpeed.Style.entries) key(styleLabel(st), current == null && style == st) { onStyle(st) }
        Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_travel_speed_fixed), style = MaterialTheme.typography.labelLarge,
            color = Mate.textDim)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (v in TravelSpeed.CHOICES) Box(Modifier.weight(1f)) { key("$v", current == v) { onPick(v) } }
        }
        Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_travel_speed_hint), style = MaterialTheme.typography.bodySmall,
            color = Mate.textDim)
    }
}

/** Navi L-059: a travel style's name with what it means. */
@Composable
internal fun styleLabel(st: TravelSpeed.Style): String = androidx.compose.ui.res.stringResource(when (st) {
    TravelSpeed.Style.EFFICIENT -> net.prototux.aare.R.string.mate_navi_style_efficient
    TravelSpeed.Style.OPTIMAL -> net.prototux.aare.R.string.mate_navi_style_optimal
    TravelSpeed.Style.FAST -> net.prototux.aare.R.string.mate_navi_style_fast
})
