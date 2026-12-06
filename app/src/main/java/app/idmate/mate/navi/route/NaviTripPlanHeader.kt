// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.EditLocationAlt
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import net.prototux.aare.R

/**
 * What the trip plan's header offers while guiding. System L-147 V2 / Navi I-111 (06.12.2026, review of the operation:
 * "Menüs flach und verständlich", every operation in 3-5 taps): the steps of the menu one level below ("Menü") stand right
 * here - a stop, another destination, the route options, the end; [more] opens that menu where the plan is too narrow even
 * for two keys side by side, it holds the same.
 */
internal class PlanHeader(val addStop: () -> Unit, val changeDestination: () -> Unit, val options: () -> Unit, val end: () -> Unit,
                          val more: (() -> Unit)? = null)

/**
 * The header's buttons (System L-097: the usual steps right at the top of the plan, "wie bei Tesla"): large keys two by
 * two, each with its symbol and its word - the symbol beside the word where the key is wide (the whole screen), above it
 * where it is narrow (a quarter split), so that every word stays whole ("Zwischenziel hinzufügen", "Routenoptionen").
 */
@Composable
internal fun NaviTripPlanHeader(h: PlanHeader) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val more = h.more
        val stop = stringResource(R.string.mate_navi_menu_stop)
        // System L-147 V2: narrower than any of the car's splits - the stop and "Mehr", the menu holds the rest
        if (maxWidth < ALL_FOUR_MIN && more != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                HeaderKey(Icons.Rounded.AddLocationAlt, stop, Mate.accent, beside = false, h.addStop)
                HeaderKey(Icons.Rounded.MoreHoriz, stringResource(R.string.mate_navi_plan_more), Mate.accent, beside = false, more)
            }
            return@BoxWithConstraints
        }
        val beside = (maxWidth - GAP) / 2 >= ICON_BESIDE_MIN
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(GAP)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                HeaderKey(Icons.Rounded.AddLocationAlt, stop, Mate.accent, beside, h.addStop)
                HeaderKey(Icons.Rounded.EditLocationAlt, stringResource(R.string.mate_navi_menu_change), Mate.accent, beside, h.changeDestination)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                HeaderKey(Icons.Rounded.Tune, stringResource(R.string.navi_options), Mate.accent, beside, h.options)
                HeaderKey(Icons.Rounded.StopCircle, stringResource(R.string.mate_navi_plan_end), Mate.danger, beside, h.end)
            }
        }
    }
}

@Composable
private fun RowScope.HeaderKey(icon: ImageVector, label: String, tint: Color, beside: Boolean, onClick: () -> Unit) {
    val key = Modifier.weight(1f).heightIn(min = if (beside) 64.dp else 84.dp).clip(RoundedCornerShape(16.dp)).background(Mate.surface)
        .clickable(onClick = onClick)
    val word: @Composable (TextAlign) -> Unit = { align ->
        Text(label, style = MaterialTheme.typography.titleSmall, color = Mate.text, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (beside) Row(key.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(28.dp))
        Spacer(Modifier.size(10.dp))
        word(TextAlign.Start)
    } else Column(key.padding(horizontal = 6.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(28.dp))
        Spacer(Modifier.size(4.dp))
        word(TextAlign.Center)
    }
}

/** The gap between the keys. */
private val GAP = 8.dp
/** The plan's width from which all four keys stand in its header, two by two (a quarter split leaves about 364 dp). */
private val ALL_FOUR_MIN = 300.dp
/** A key's width from which its symbol stands beside its word ("Zwischenziel hinzufügen" in two lines). */
private val ICON_BESIDE_MIN = 220.dp
