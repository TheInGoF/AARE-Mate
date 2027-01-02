// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.idmate.mate.navi.map.floatEdge
import app.idmate.mate.theme.Mate
import kotlin.math.abs
import net.prototux.aare.R

// The faster route while guiding: the message at the top right and the card of the two roads (F2, O218; Navi L-078, L-080).

/** The colour of the other road on the map and in the card: white with a dark edge - unlike any route colour the driver picked. */
internal val FASTER_LINE = Color.White

/**
 * Navi L-078 (14.12.2026: "wenn er sagt Pop-up, schnellere Route verfügbar, dann sagt man übernehmen oder anzeigen"):
 * "Schnellere Route verfügbar · 7 min schneller" with "Anzeigen" and "Übernehmen", the cross puts it away. Navi L-080
 * ("dass oben ein kleiner Timer abläuft … nach 30 Sekunden, er übernimmt die neue Route automatisch"): [seconds] left
 * until it is taken by itself on the key, and a bar that runs out ([left]: 1 to 0); null: not by itself.
 * [onShow] null: nothing to show (no map in this split, or where the roads differ is not known).
 */
@Composable
internal fun NaviFasterHint(minutes: Int, seconds: Int?, left: Float, modifier: Modifier, onTake: () -> Unit, onShow: (() -> Unit)?, onDismiss: () -> Unit, closed: ClosedRoad? = null) {
    val shape = RoundedCornerShape(20.dp)
    DecisionCard(modifier, 460.dp, shape) { width ->
        Row(Modifier.padding(start = 18.dp, top = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (width >= 380.dp) {
                Icon(if (closed != null) Icons.Rounded.Warning else Icons.AutoMirrored.Rounded.AltRoute, null, tint = if (closed != null) Mate.warn else Mate.accent, modifier = Modifier.size(32.dp))
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(closed?.title ?: stringResource(if (width < 380.dp) R.string.traffic_compare_title else R.string.traffic_faster_title), color = Mate.text, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (closed != null) Text(closed.detail, color = Mate.textDim, fontSize = Mate.body, maxLines = 3)
                else Text(stringResource(R.string.traffic_faster_min, minutes), color = Mate.accent, fontSize = Mate.body, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Icon(Icons.Rounded.Close, stringResource(R.string.traffic_discard), tint = Mate.textDim,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onDismiss).padding(16.dp).size(28.dp))
        }
        Row(Modifier.padding(horizontal = if (width < 300.dp) 8.dp else 14.dp).padding(top = 6.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (onShow != null) Key(stringResource(R.string.traffic_show), Mate.plate, Mate.text, width, onShow)
            Key(takeWord(seconds, width), Mate.accent, Mate.onAccent, width, onTake)
        }
        RunOut(seconds, left)
    }
}

/**
 * Navi L-078 ("welche davon dann schneller wäre und welche langsamer. Dort in dem Pop-up kann man dann sagen, verwerfen
 * oder übernehmen"): the two roads the map shows now, each with its line's colour - the new one with what it saves and
 * how much longer or shorter it is ([moreM]), the guided one with what it costs in jams ([delayMin]) - and where they
 * part ([forkM] ahead, null: not known). Below, "Verwerfen" and "Übernehmen"; left alone it is taken as the message is.
 */
@Composable
internal fun NaviFasterCompare(minutes: Int, moreM: Double, delayMin: Int, forkM: Double?, seconds: Int?, left: Float, modifier: Modifier,
                               onTake: () -> Unit, onDiscard: () -> Unit, closed: ClosedRoad? = null) {
    val res = LocalResources.current
    val shape = RoundedCornerShape(24.dp)
    DecisionCard(modifier, 520.dp, shape) { width ->
        Row(Modifier.padding(start = 20.dp, top = 14.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (width >= 300.dp) {
                Icon(Icons.AutoMirrored.Rounded.AltRoute, null, tint = Mate.accent, modifier = Modifier.size(36.dp))
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(closed?.title ?: stringResource(R.string.traffic_compare_title), color = Mate.text, fontSize = Mate.title, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (forkM != null) Text(stringResource(R.string.traffic_compare_fork, app.idmate.mate.core.Distances.text(res, forkM.coerceAtLeast(50.0), 50)),
                    color = Mate.textDim, fontSize = Mate.body, maxLines = 1)
            }
        }
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val way = when {
                abs(moreM) < SAME_LENGTH_M -> null
                moreM > 0 -> stringResource(R.string.traffic_compare_longer, app.idmate.mate.core.Distances.text(res, moreM, 100))
                else -> stringResource(R.string.traffic_compare_shorter, app.idmate.mate.core.Distances.text(res, -moreM, 100))
            }
            Road(width, FASTER_LINE, Mate.routeEdge, stringResource(if (closed != null) R.string.traffic_far_round else R.string.traffic_compare_new),
                listOfNotNull(closed?.more ?: stringResource(R.string.traffic_faster_min, minutes), way).joinToString(" · "), if (closed != null) Mate.textDim else Mate.accent)
            Road(width, Mate.route, Mate.routeEdge, stringResource(R.string.traffic_compare_now),
                if (closed != null) closed.where else if (delayMin >= 1) stringResource(R.string.traffic_compare_delay, delayMin) else stringResource(R.string.traffic_compare_slower, minutes),
                if (closed != null || delayMin >= 1) Mate.warn else Mate.textDim)
        }
        Row(Modifier.padding(horizontal = if (width < 300.dp) 8.dp else 14.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key(stringResource(R.string.traffic_discard), Mate.plate, Mate.text, width, onDiscard)
            Key(takeWord(seconds, width), Mate.accent, Mate.onAccent, width, onTake)
        }
        RunOut(seconds, left)
    }
}

/**
 * Navi L-088: a closed road far ahead in the cards' words: [title] the road, [where] it is closed, [more] what the way
 * round costs, [detail] all of it in the message.
 */
internal class ClosedRoad(val title: String, val where: String, val more: String, val detail: String)

/** The words for the way [round] a closed road, the car [drivenM] along the guided route. */
@Composable
internal fun closedRoad(round: app.idmate.mate.navi.guide.NaviFarClosure.Round, drivenM: Double): ClosedRoad {
    val km = app.idmate.mate.core.Distances.text(LocalResources.current, (round.alongM - drivenM).coerceAtLeast(0.0), 100)
    val long = round.moreMin >= app.idmate.mate.navi.route.NaviDetour.MORE_MIN
    return ClosedRoad(if (round.road.isEmpty()) stringResource(R.string.detour_closed) else stringResource(R.string.detour_closed_road, round.road),
        stringResource(R.string.traffic_far_where, km),
        if (long) stringResource(R.string.detour_more, round.moreMin) else stringResource(R.string.traffic_far_same),
        listOfNotNull(stringResource(R.string.traffic_far_in, km), round.cause.ifEmpty { null },
            if (long) stringResource(R.string.traffic_far_more, round.moreMin) else stringResource(R.string.traffic_far_round_same)).joinToString(" · "))
}

/** The space left after the map insets, including when a split changes while the timer runs. */
@Composable
private fun DecisionCard(modifier: Modifier, width: Dp, shape: RoundedCornerShape, content: @Composable (Dp) -> Unit) {
    BoxWithConstraints(modifier.width(width).floatEdge(shape).clip(shape).background(Mate.cardSolid)
        .pointerInput(Unit) { detectTapGestures { } }) {
        val available = maxWidth
        Column(Modifier.fillMaxWidth()) { content(available) }
    }
}

/** On a narrow map the figures need their own line. Keep the names and both route colours visible. */
@Composable
private fun Road(width: Dp, line: Color, edge: Color, name: String, detail: String, detailColor: Color) {
    val stacked = width < 500.dp
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(44.dp).height(12.dp).clip(RoundedCornerShape(6.dp)).background(line).border(2.dp, edge, RoundedCornerShape(6.dp)))
            Spacer(Modifier.width(14.dp))
            Text(name, color = Mate.text, fontSize = Mate.body, fontWeight = FontWeight.SemiBold)
            if (!stacked) {
                Spacer(Modifier.width(12.dp))
                Text(detail, color = detailColor, fontSize = Mate.body, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            }
        }
        if (stacked) Text(if (width < 300.dp) detail.replace(" · ", "\n") else detail,
            color = detailColor, fontSize = Mate.body, lineHeight = 20.sp)
    }
}

@Composable
private fun takeWord(seconds: Int?, width: Dp): String {
    val label = stringResource(R.string.traffic_take)
    return when {
        seconds == null -> label
        width < 400.dp -> "$label\n$seconds"
        else -> "$label · $seconds"
    }
}

@Composable
private fun RowScope.Key(text: String, background: Color, color: Color, width: Dp, onClick: () -> Unit) {
    val compact = width < 300.dp
    Box(Modifier.weight(1f).heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(background).clickable(onClick = onClick)
        .padding(horizontal = if (compact) 2.dp else 8.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(text, color = color, fontSize = if (compact) Mate.body else Mate.heading, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center, lineHeight = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Navi L-080: the small timer - a bar along the card's bottom edge that runs out until the route is taken by itself. */
@Composable
private fun RunOut(seconds: Int?, left: Float) {
    if (seconds == null) return
    Box(Modifier.fillMaxWidth().height(5.dp).background(Mate.plate)) {
        Box(Modifier.fillMaxWidth(left.coerceIn(0f, 1f)).height(5.dp).background(Mate.accent))
    }
}

/** Less than this longer or shorter: the same length, not worth a word. */
private const val SAME_LENGTH_M = 500.0
