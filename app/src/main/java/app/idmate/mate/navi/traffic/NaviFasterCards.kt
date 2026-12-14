// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.AltRoute
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
internal fun NaviFasterHint(minutes: Int, seconds: Int?, left: Float, modifier: Modifier, onTake: () -> Unit, onShow: (() -> Unit)?, onDismiss: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.width(460.dp).floatEdge(shape).clip(shape).background(Mate.cardSolid).pointerInput(Unit) { detectTapGestures { } }) {
        Row(Modifier.padding(start = 18.dp, top = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AltRoute, null, tint = Mate.accent, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.traffic_faster_title), color = Mate.text, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.traffic_faster_min, minutes), color = Mate.accent, fontSize = Mate.body, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Icon(Icons.Rounded.Close, stringResource(R.string.traffic_discard), tint = Mate.textDim,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onDismiss).padding(16.dp).size(28.dp))
        }
        Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (onShow != null) Key(stringResource(R.string.traffic_show), Mate.plate, Mate.text, onShow)
            Key(takeWord(seconds), Mate.accent, Mate.onAccent, onTake)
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
                               onTake: () -> Unit, onDiscard: () -> Unit) {
    val res = LocalContext.current.resources
    val shape = RoundedCornerShape(24.dp)
    Column(modifier.width(520.dp).floatEdge(shape).clip(shape).background(Mate.cardSolid).pointerInput(Unit) { detectTapGestures { } }) {
        Row(Modifier.padding(start = 20.dp, top = 14.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AltRoute, null, tint = Mate.accent, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.traffic_compare_title), color = Mate.text, fontSize = Mate.title, fontWeight = FontWeight.SemiBold,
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
            Road(FASTER_LINE, Mate.routeEdge, stringResource(R.string.traffic_compare_new),
                listOfNotNull(stringResource(R.string.traffic_faster_min, minutes), way).joinToString(" · "), Mate.accent)
            Road(Mate.route, Mate.routeEdge, stringResource(R.string.traffic_compare_now),
                if (delayMin >= 1) stringResource(R.string.traffic_compare_delay, delayMin) else stringResource(R.string.traffic_compare_slower, minutes),
                if (delayMin >= 1) Mate.warn else Mate.textDim)
        }
        Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Key(stringResource(R.string.traffic_discard), Mate.plate, Mate.text, onDiscard)
            Key(takeWord(seconds), Mate.accent, Mate.onAccent, onTake)
        }
        RunOut(seconds, left)
    }
}

/** One road of the comparison: its line as the map draws it, its name, and what speaks for or against it. */
@Composable
private fun Road(line: Color, edge: Color, name: String, detail: String, detailColor: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(44.dp).height(12.dp).clip(RoundedCornerShape(6.dp)).background(line).border(2.dp, edge, RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(14.dp))
        Text(name, color = Mate.text, fontSize = Mate.body, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Spacer(Modifier.width(12.dp))
        Text(detail, color = detailColor, fontSize = Mate.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
    }
}

@Composable
private fun takeWord(seconds: Int?) = stringResource(R.string.traffic_take) + (seconds?.let { " · $it" } ?: "")

/** A large key for the car's screen (at least 64 dp high). */
@Composable
private fun RowScope.Key(text: String, background: Color, color: Color, onClick: () -> Unit) {
    Box(Modifier.weight(1f).heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(background).clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, color = color, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
