// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.map.floatEdge
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import kotlin.math.roundToInt

/**
 * Navi L-077: the rolling planning asks instead of changing the route by itself - a card in the middle of the
 * navigation with what it found and three answers ([NaviChargeAskRules] decides when it asks).
 */
internal object NaviChargeAsk {
    /**
     * One question: [problem] what it is about, [toName] the stop or the destination it is about, the level expected on
     * arrival there against the least level, the battery now, the car's use against the model ([scale]), the car's own
     * range where Mate has it, the km to go there; [savesMin] what the other stops save ([NaviChargeAskRules.Kind.BETTER]).
     * [move] the stops proposed (taken with "Alternative vorschlagen"), null: no chain reaches - planned anew; [before]
     * the stops as they were when asked; [spread] how sure the level on arrival is (± percent); [proposedName] and
     * [proposedKm] the first stop proposed and the km to it (null with a proposal of no further stop).
     */
    data class Question(val problem: NaviChargeAskRules.Problem, val toName: String, val toCharger: Boolean, val arrivePercent: Double,
                        val leastPercent: Double, val socPercent: Double, val scale: Double, val carRangeKm: Double?, val kmTo: Double,
                        val savesMin: Double, val move: ChargeRolling.Decision?, val before: List<Charger>, val atMs: Long,
                        val spread: Double = 0.0, val proposedName: String? = null, val proposedKm: Double? = null) {
        val kind get() = problem.kind
    }

    /** The question on the screen now; null: none. */
    val shown = mutableStateOf<Question?>(null)

    /** The driver's answers of this trip (when to ask again, the quiet time). Read and written on the main thread. */
    val memory = NaviChargeAskRules.Memory()

    /** The proposal is being taken (the route over it asked for): no new question meanwhile. */
    @Volatile var taking = false

    /** How long the question shown was on the screen (the card counts it; the main thread). */
    val seen = NaviChargeAskRules.Seen()

    /** [q] shown: a new question counts its time on the screen from now. */
    fun show(q: Question, nowMs: Long) {
        if (shown.value?.problem != q.problem) seen.restart(nowMs)
        shown.value = q
    }

    /** A new trip, or the trip ended: nothing asked or answered yet. */
    fun reset() { shown.value = null; memory.clear(); taking = false; seen.restart(System.currentTimeMillis()) }

    /** A trip going on after a restart of Mate: the answers kept with it. */
    fun restore(s: NaviChargeAskRules.Saved) { shown.value = null; memory.load(s); taking = false }
}

/**
 * The question of [NaviChargeAsk] in the middle of the navigation (06.12.2026: "eine Meldung mitten im Navi ... mit den
 * Daten entsprechend dazu"): what is in doubt, the figures it rests on, and three large answers for the car's screen;
 * the cross is "Weiter so".
 */
@Composable
internal fun NaviChargeAskCard(q: NaviChargeAsk.Question, modifier: Modifier, onKeep: () -> Unit, onQuiet: () -> Unit, onAlternative: () -> Unit) {
    val short = q.kind == NaviChargeAskRules.Kind.NOT_REACHED
    val shape = RoundedCornerShape(24.dp)
    // the time on the screen counts towards "Weiter so" without an answer (not while the navigation is not shown)
    DisposableEffect(Unit) {
        NaviChargeAsk.seen.on(System.currentTimeMillis())
        onDispose { NaviChargeAsk.seen.off(System.currentTimeMillis()) }
    }
    Column(modifier.widthIn(max = 760.dp).floatEdge(shape).clip(shape).background(Mate.cardSolid)
        .pointerInput(Unit) { detectTapGestures { } }.padding(start = 22.dp, top = 16.dp, end = 14.dp, bottom = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.EvStation, null, tint = if (short) Mate.warn else Mate.accent, modifier = Modifier.size(44.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(when {
                    !short && q.move?.chain?.isEmpty() == true -> R.string.mate_navi_ask_none_needed
                    !short -> R.string.mate_navi_ask_better
                    q.toCharger -> R.string.mate_navi_ask_stop_short
                    else -> R.string.mate_navi_ask_dest_short
                }), color = Mate.text, fontSize = Mate.title, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.mate_navi_ask_to, q.toName, q.kmTo.roundToInt().coerceAtLeast(0)) +
                    (if (!short && q.savesMin >= 1) " · " + stringResource(R.string.mate_navi_ask_saves, q.savesMin.roundToInt()) else ""),
                    color = Mate.textDim, fontSize = Mate.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.size(72.dp).clip(CircleShape).background(Mate.plate).clickable(onClick = onKeep), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, stringResource(R.string.mate_navi_ask_keep), tint = Mate.text, modifier = Modifier.size(34.dp))
            }
        }
        Row(Modifier.padding(top = 14.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Figure(stringResource(R.string.mate_navi_ask_arrive_label), stringResource(R.string.mate_navi_ask_percent, q.arrivePercent.roundToInt()),
                if (q.spread >= 1) stringResource(R.string.mate_navi_ask_least_spread, q.spread.roundToInt(), q.leastPercent.roundToInt())
                else stringResource(R.string.mate_navi_ask_least, q.leastPercent.roundToInt()), if (q.arrivePercent < q.leastPercent) Mate.warn else Mate.text)
            Figure(stringResource(R.string.mate_navi_ask_battery_label), stringResource(R.string.mate_navi_ask_percent, q.socPercent.roundToInt()))
            Figure(stringResource(R.string.mate_navi_ask_use_label), stringResource(R.string.mate_navi_ask_use, NaviChargeAskRules.usePercent(q.scale)))
            q.carRangeKm?.let { Figure(stringResource(R.string.mate_navi_ask_range_label), stringResource(R.string.mate_navi_ask_km, it.roundToInt())) }
        }
        // what "Alternative vorschlagen" would take
        if (q.move != null) Text(if (q.proposedName != null) stringResource(R.string.mate_navi_ask_proposal, q.proposedName, (q.proposedKm ?: 0.0).roundToInt().coerceAtLeast(0))
            else stringResource(R.string.mate_navi_ask_proposal_none), color = Mate.text, fontSize = Mate.body, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 12.dp, end = 8.dp))
        Row(Modifier.padding(top = 16.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Answer(stringResource(R.string.mate_navi_ask_keep), Mate.plate, Mate.text, onKeep)
            Answer(stringResource(R.string.mate_navi_ask_quiet), Mate.plate, Mate.text, onQuiet)
            Answer(stringResource(R.string.mate_navi_ask_alt), Mate.accent, Mate.onAccent, onAlternative)
        }
    }
}

/** One figure of the card: what it is, the value large, [sub] small below it. */
@Composable
private fun RowScope.Figure(label: String, value: String, sub: String? = null, color: Color = Mate.text) {
    Column(Modifier.weight(1f)) {
        Text(label, color = Mate.textDim, fontSize = Mate.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(value, color = color, fontSize = Mate.display, fontWeight = FontWeight.SemiBold, maxLines = 1)
        if (sub != null) Text(sub, color = Mate.textDim, fontSize = Mate.caption, maxLines = 1)
    }
}

/** One answer: a large key for the car's screen (at least 72 dp high). */
@Composable
private fun RowScope.Answer(text: String, background: Color, color: Color, onClick: () -> Unit) {
    Box(Modifier.weight(1f).heightIn(min = 72.dp).clip(RoundedCornerShape(16.dp)).background(background).clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, color = color, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
    }
}
