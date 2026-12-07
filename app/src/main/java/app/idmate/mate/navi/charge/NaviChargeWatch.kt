// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.map.floatEdge
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.navi.traffic.NaviTrafficSigns
import app.idmate.mate.navi.traffic.TrafficSign
import app.idmate.mate.navi.vehicle.NaviPreheat
import app.idmate.mate.theme.Mate
import kotlin.math.roundToInt

/**
 * The charging plan's state while driving (F3, O189), for the hint at the top right: the rolling planning
 * (ChargeRolling, Navi L-029 step F) finds the battery too low for the plan ([Verdict.TOO_LOW]) or has moved the stops
 * ([Verdict.MOVED]).
 */
internal object NaviChargeWatch {
    /** [MOVED]: the rolling planning (Navi L-029 step F) moved the stops; said once, no "Neu planen". */
    enum class Verdict { TOO_LOW, MOVED }

    /** What the check found and with how much the car would reach the next stop (or the destination). */
    class Result(val verdict: Verdict, val arrivePercent: Double, val text: String? = null)
}

/**
 * The hint of [NaviChargeWatch] at the top right, as ABRP and Google show it: what changed, "Neu planen", and a cross to
 * leave it. Slim, one line of text.
 */
@androidx.compose.runtime.Composable
internal fun NaviChargeHint(result: NaviChargeWatch.Result, modifier: androidx.compose.ui.Modifier, onReplan: () -> Unit, onDismiss: () -> Unit) {
    val low = result.verdict == NaviChargeWatch.Verdict.TOO_LOW
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    androidx.compose.foundation.layout.Row(modifier.floatEdge(shape).clip(shape).background(Mate.cardSolid)
        .padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.EvStation, null,
            tint = if (low) Mate.warn else Mate.accent, modifier = androidx.compose.ui.Modifier.size(28.dp))
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(12.dp))
        androidx.compose.material3.Text(result.text ?: androidx.compose.ui.res.stringResource(
            net.prototux.aare.R.string.mate_navi_charge_low, result.arrivePercent.roundToInt().coerceAtLeast(0)),
            style = androidx.compose.material3.MaterialTheme.typography.titleSmall, color = Mate.text,
            modifier = androidx.compose.ui.Modifier.weight(1f))
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(12.dp))
        if (result.verdict != NaviChargeWatch.Verdict.MOVED) androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_replan),
            style = androidx.compose.material3.MaterialTheme.typography.titleSmall, color = Mate.onAccent,
            modifier = androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(Mate.accent)
                .clickable(onClick = onReplan).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 14.dp))
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Close, null, tint = Mate.textDim,
            modifier = androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.CircleShape).clickable(onClick = onDismiss).padding(16.dp).size(26.dp))
    }
}

/**
 * N-019 step 1: "Batterie jetzt vorheizen" before a fast charger - how long and about what it costs; a cross to leave it.
 * Navi L-053: once the heating is seen ([heating]) it says so instead - "Batterie wird geheizt", the battery now and about at
 * the charger, the minutes to it, the whole heating's kWh - and blinks once more, to show it was seen.
 */
@androidx.compose.runtime.Composable
internal fun NaviPreheatHint(advice: NaviPreheat.Advice?, modifier: androidx.compose.ui.Modifier, heating: NaviPreheat.HeatingNow? = null,
                             onDismiss: () -> Unit) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    // three blinks as it comes (22.11.2026: "wenn das Batterie-Pop-Up vielleicht 3-mal blinken würde"); again when it heats
    val flash = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(heating != null) {
        repeat(3) {
            flash.animateTo(1f, androidx.compose.animation.core.tween(250))
            flash.animateTo(0f, androidx.compose.animation.core.tween(400))
        }
    }
    androidx.compose.foundation.layout.Row(modifier.floatEdge(shape).clip(shape)
        .background(androidx.compose.ui.graphics.lerp(Mate.cardSolid, Mate.accent, 0.55f * flash.value))
        .padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Thermostat, null,
            tint = Mate.accent, modifier = androidx.compose.ui.Modifier.size(28.dp))
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(12.dp))
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.weight(1f)) {
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(if (heating != null) net.prototux.aare.R.string.mate_navi_preheating_title
                else net.prototux.aare.R.string.mate_navi_preheat_title),
                style = androidx.compose.material3.MaterialTheme.typography.titleSmall, color = Mate.text)
            val detail = when {
                heating != null -> androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_preheating_detail,
                    heating.nowC.roundToInt(), heating.atChargerC.roundToInt(), heating.minutes.roundToInt(), String.format(java.util.Locale.getDefault(), "%.1f", heating.kwh))
                // Navi L-067 (03.12.2026: "er muss aber den Vorteil erkennen ... 18° zeitlich ausreichen"): what the warming saves
                // at the charger stands first - the target is the coolest that saves as much
                advice?.saves != null -> androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_preheat_detail_saves,
                    advice.fromC.roundToInt(), advice.minutes.roundToInt(), String.format(java.util.Locale.getDefault(), "%.1f", advice.kwh), advice.targetC.roundToInt(),
                    advice.saves.roundToInt())
                advice != null -> androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_preheat_detail,
                    advice.fromC.roundToInt(), advice.minutes.roundToInt(), String.format(java.util.Locale.getDefault(), "%.1f", advice.kwh), advice.targetC.roundToInt())
                else -> ""
            }
            androidx.compose.material3.Text(detail, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = Mate.textDim)
        }
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(12.dp))
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Close, null, tint = Mate.textDim,
            modifier = androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.CircleShape).clickable(onClick = onDismiss).padding(16.dp).size(26.dp))
    }
}

/**
 * At a planned charging stop (as ABRP shows it): the network's logo and name, what to charge to and about how long, and
 * what is left after it. Top right, a cross to leave it; it goes by itself once the car drives on.
 */
@androidx.compose.runtime.Composable
internal fun NaviAtCharger(stop: ChargePlanner.Stop, after: String?, modifier: androidx.compose.ui.Modifier, onDismiss: () -> Unit) {
    // Navi L-062: the target worked out live from the level now, once there is one
    // Navi I-082: till then the one kept at this stop (back on here, the trip going on)
    (NaviKeep.chargeTarget.value ?: NaviKeep.keptTarget.value?.first)?.let { tg -> ChargeTargetCard(tg, stop, modifier, onDismiss); return }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    androidx.compose.foundation.layout.Row(modifier.floatEdge(shape).clip(shape).background(Mate.cardSolid)
        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        NetworkLogo(stop.charger.network, 36.dp)
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(14.dp))
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.weight(1f)) {
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_at_charger,
                stop.leavePercent.roundToInt(), stop.chargeMinutes.roundToInt().coerceAtLeast(1)),
                style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = Mate.text)
            androidx.compose.material3.Text(NaviTripPlan.chargerName(stop.charger) + (after?.let { " · $it" } ?: ""),
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = Mate.textDim, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Close, null, tint = Mate.textDim,
            modifier = androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.CircleShape).clickable(onClick = onDismiss).padding(16.dp).size(26.dp))
    }
}

/**
 * F2 step 2: the next incident on the route within 10 km at the top right, as Google shows it: the warning sign, "Stau in
 * 3,2 km" with what it costs ("+6 min"), TomTom's words below. Goes by itself once passed.
 */
@androidx.compose.runtime.Composable
internal fun NaviTrafficHint(a: NaviTraffic.Ahead, metres: Double, modifier: androidx.compose.ui.Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    androidx.compose.foundation.layout.Row(modifier.floatEdge(shape).clip(shape).background(Mate.cardSolid)
        .padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        // its sign: road works as road works, a hazard as "!" (18.11.2026)
        TrafficSign(NaviTraffic.shownKind(a), 36.dp)
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(14.dp))
        androidx.compose.foundation.layout.Column {
            // I-188: as all of Mate's distances (990 m showed "1000 m", 12 km "12,0 km")
            val where = app.idmate.mate.core.Distances.text(ctx.resources, metres.coerceAtLeast(50.0), 50)
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.traffic_hint, NaviTrafficSigns.word(ctx, NaviTraffic.shownKind(a)), where),
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = Mate.text)
                a.incident.delayS?.takeIf { it >= 60 }?.let { d ->
                    androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(10.dp))
                    androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.traffic_hint_delay, Math.round(d / 60.0).toInt()),
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = Mate.warn)
                }
            }
            // TomTom's words only where they add something ("Gesperrt" under "Straße gesperrt" said it twice)
            val word = NaviTrafficSigns.word(ctx, a.incident.kind).lowercase()
            val extra = a.incident.text.takeIf { t -> t.isNotBlank() && !word.contains(t.lowercase()) && !t.lowercase().contains(word) }
            if (extra != null) androidx.compose.material3.Text(extra, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                color = Mate.textDim, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/**
 * Navi L-070: a closed road the route goes round - what is closed in large, why and what it costs below, one key to
 * put it away. Larger than the other hints: it explains a way the driver did not expect.
 */
@androidx.compose.runtime.Composable
internal fun NaviClosureCard(title: String, detail: String, modifier: androidx.compose.ui.Modifier, onDismiss: () -> Unit) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)
    androidx.compose.foundation.layout.Row(modifier.floatEdge(shape).clip(shape).background(Mate.cardSolid)
        .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Warning, null, tint = Mate.warn, modifier = androidx.compose.ui.Modifier.size(44.dp))
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(16.dp))
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.weight(1f)) {
            androidx.compose.material3.Text(title, style = androidx.compose.material3.MaterialTheme.typography.titleLarge, color = Mate.text)
            androidx.compose.material3.Text(detail, style = androidx.compose.material3.MaterialTheme.typography.titleSmall, color = Mate.textDim)
        }
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(12.dp))
        androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.detour_ok),
            style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = Mate.onAccent,
            modifier = androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).background(Mate.accent)
                .clickable(onClick = onDismiss).defaultMinSize(minWidth = 96.dp, minHeight = 72.dp).padding(horizontal = 22.dp, vertical = 20.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/**
 * F2: a faster route round a jam (O218), as Google offers it at the top right: "Schnellere Route · 7 min schneller",
 * "Wechseln", and a cross to stay on the current one.
 */
@androidx.compose.runtime.Composable
internal fun NaviFasterHint(minutes: Int, modifier: androidx.compose.ui.Modifier, onSwitch: () -> Unit, onDismiss: () -> Unit, closure: Boolean = false) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    androidx.compose.foundation.layout.Row(modifier.floatEdge(shape).clip(shape).background(Mate.cardSolid)
        .padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Warning, null, tint = Mate.accent, modifier = androidx.compose.ui.Modifier.size(28.dp))
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(12.dp))
        androidx.compose.material3.Text(if (closure) androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.traffic_closure_route)
            else androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.traffic_faster, minutes),
            style = androidx.compose.material3.MaterialTheme.typography.titleSmall, color = Mate.text, modifier = androidx.compose.ui.Modifier.weight(1f, fill = false))
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(12.dp))
        androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.traffic_switch),
            style = androidx.compose.material3.MaterialTheme.typography.titleSmall, color = Mate.onAccent,
            modifier = androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(Mate.accent)
                .clickable(onClick = onSwitch).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 14.dp))
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Close, null, tint = Mate.textDim,
            modifier = androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.CircleShape).clickable(onClick = onDismiss).padding(16.dp).size(26.dp))
    }
}

/**
 * Off the route and no new one yet (17.11.2026, as Google: "Route wird neu berechnet"); when the map server cannot be
 * reached (no net) it says so - the old turn card would otherwise point the wrong way without a word.
 */
@androidx.compose.runtime.Composable
internal fun NaviRerouteHint(failing: Boolean, modifier: androidx.compose.ui.Modifier) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    androidx.compose.foundation.layout.Row(modifier.floatEdge(shape).clip(shape).background(Mate.cardSolid)
        .padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        androidx.compose.material3.Icon(if (failing) androidx.compose.material.icons.Icons.Rounded.CloudOff else androidx.compose.material.icons.Icons.Rounded.Sync,
            null, tint = if (failing) Mate.warn else Mate.accent, modifier = androidx.compose.ui.Modifier.size(30.dp))
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(14.dp))
        androidx.compose.foundation.layout.Column {
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(if (failing) net.prototux.aare.R.string.mate_navi_reroute_offline else net.prototux.aare.R.string.mate_navi_reroute),
                style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = Mate.text)
            if (failing) androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_reroute_offline_more),
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = Mate.textDim)
        }
    }
}

/**
 * Navi L-062: the charge target at a charging stop - "Laden bis 75 % · noch 12 min", or "Weiterfahren möglich" once the
 * level reaches it - and what it is for: the next charger or the destination with the least level there, at the
 * stretch's speed. In Mate Navi at the stop and on the dashboard while charging.
 */
@androidx.compose.runtime.Composable
internal fun ChargeTargetCard(tg: NaviKeep.ChargeTarget, stop: ChargePlanner.Stop?, modifier: androidx.compose.ui.Modifier, onDismiss: (() -> Unit)? = null) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    androidx.compose.foundation.layout.Row(modifier.floatEdge(shape).clip(shape).background(Mate.cardSolid)
        .padding(start = 16.dp, end = if (onDismiss != null) 8.dp else 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        if (stop != null) { NetworkLogo(stop.charger.network, 36.dp); androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(14.dp)) }
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.weight(1f, fill = false)) {
            androidx.compose.material3.Text(if (tg.ready) androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_target_ready)
                else androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_target, tg.percent.roundToInt(), tg.minutes.roundToInt().coerceAtLeast(1)),
                style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = if (tg.ready) Mate.accent else Mate.text)
            val to = tg.toName ?: androidx.compose.ui.res.stringResource(if (tg.toCharger) net.prototux.aare.R.string.mate_navi_target_next else net.prototux.aare.R.string.mate_navi_target_dest)
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_target_arrive, to, tg.arrivePercent.roundToInt()) +
                (tg.kmh?.let { " · " + androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_target_kmh, it) } ?: ""),
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = Mate.textDim, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (tg.beyondMax) androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_target_beyond),
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = Mate.warn)
        }
        if (onDismiss != null) androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Close, null, tint = Mate.textDim,
            modifier = androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.CircleShape).clickable(onClick = onDismiss).padding(16.dp).size(26.dp))
    }
}
