// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DirectionsBoat
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.core.distance
import app.idmate.mate.language.Clock
import app.idmate.mate.navi.charge.NetworkLogo
import app.idmate.mate.navi.route.NaviTripPlan.Kind
import app.idmate.mate.theme.Mate
import net.prototux.aare.R

/** Share the stop layout between preview and guidance. In a split the time and actions used to take
 * the entire width, leaving no room for the name and sometimes no grip or remove button either. */
@Composable
internal fun StopRow(modifier: Modifier, stop: NaviTripPlan.Row, canDrag: Boolean,
                     removeLabel: Int, onRemove: (() -> Unit)?, detail: @Composable () -> Unit) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        val narrow = maxWidth < 390.dp
        @Composable fun symbol() {
            if (stop.kind == Kind.CHARGE) NetworkLogo(stop.network, 30.dp, boltTint = Mate.warn)
            else Box(Modifier.size(if (narrow) 30.dp else 48.dp, 30.dp), contentAlignment = Alignment.Center) {
                val icon = when (stop.kind) {
                    Kind.DESTINATION -> Icons.Rounded.Flag
                    Kind.FERRY -> Icons.Rounded.DirectionsBoat
                    else -> Icons.Rounded.Place
                }
                Icon(icon, null, tint = Mate.accent, modifier = Modifier.size(30.dp))
            }
        }
        @Composable fun name() {
            Text(stop.name.ifBlank { stringResource(if (stop.kind == Kind.CHARGE) R.string.mate_navi_charger else R.string.mate_navi_plan_stop) },
                style = if (narrow) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                color = Mate.text, maxLines = if (narrow) 2 else 1, overflow = TextOverflow.Ellipsis)
        }
        @Composable fun figures(mod: Modifier) {
            Column(mod, horizontalAlignment = if (narrow) Alignment.Start else Alignment.End) {
                Text(Clock.format(stop.arriveAtMillis), style = if (narrow) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, color = Mate.accent)
                Text(distance(stop.metresLeft), style = MaterialTheme.typography.bodySmall, color = Mate.textDim)
            }
        }
        @Composable fun actions() {
            if (onRemove != null) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(Mate.surfaceHigh)
                    .clickable(onClick = onRemove), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, stringResource(removeLabel), tint = Mate.text, modifier = Modifier.size(28.dp))
                }
            }
            if (canDrag) Icon(Icons.Rounded.DragIndicator, stringResource(R.string.mate_navi_plan_grip), tint = Mate.textDim,
                modifier = Modifier.padding(start = 4.dp).size(width = 22.dp, height = 32.dp))
        }
        if (narrow) {
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    symbol()
                    Spacer(Modifier.width(8.dp))
                    name()
                }
                detail()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    figures(Modifier.weight(1f))
                    actions()
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                symbol()
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { name(); detail() }
                figures(Modifier.padding(horizontal = 8.dp))
                actions()
            }
        }
    }
}

/** Move only after passing the midpoint of the next eligible stop, including the space occupied by
 * any intervening legs and automatic chargers. Use actual heights, since narrow rows wrap. */
internal fun stopMove(rows: List<NaviTripPlan.Row>, current: Int, offset: Float, gap: Float,
                      withCharge: Boolean, destination: Boolean, height: (NaviTripPlan.Row) -> Int?): Pair<Int, Float>? {
    if (current !in rows.indices || offset == 0f) return null
    val direction = if (offset > 0) 1 else -1
    var shift = 0f
    var index = current + direction
    while (index in rows.indices) {
        val row = rows[index]
        val size = height(row) ?: return null
        shift += size + gap
        if (row.place(withCharge, destination) != null) {
            if (kotlin.math.abs(offset) < shift - size / 2f) return null
            return index to direction * shift
        }
        index += direction
    }
    return null
}
