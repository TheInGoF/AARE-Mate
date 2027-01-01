// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.idmate.mate.navi.map.floatEdge
import app.idmate.mate.theme.Mate
import net.prototux.aare.R

/**
 * The signs to choose from when the one on the map is wrong (Navi L-027): one tap on the true one, large enough to hit
 * while driving, and the card closes; left alone it closes by itself. [now] is what Mate shows, [onMap] what the map says.
 */
@Composable
internal fun SignFixCard(now: Int?, onMap: Int, modifier: Modifier, onPick: (Int) -> Unit, onClose: () -> Unit) {
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(SIGN_CARD_MS); onClose() }
    Column(modifier.floatEdge(RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(Mate.cardSolid).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.mate_navi_sign_ask), style = MaterialTheme.typography.titleLarge, color = Mate.text, modifier = Modifier.weight(1f))
            Box(Modifier.size(64.dp).clip(CircleShape).background(Mate.plate).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Text("✕", color = Mate.text, fontSize = 24.sp) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (v in SIGN_CHOICES) {
                val name = if (v == NaviLimits.UNLIMITED) stringResource(R.string.mate_navi_sign_unlimited) else "$v km/h"
                Box(Modifier.size(80.dp).clip(CircleShape).clickable { onPick(v) }.semantics { contentDescription = name }
                    .then(if (v == now) Modifier.border(4.dp, Mate.accent, CircleShape) else Modifier), contentAlignment = Alignment.Center) {
                    LimitSign(v, false, { 0L }, 66.dp)
                }
            }
        }
        Text(stringResource(R.string.mate_navi_sign_hint, when (onMap) {
            0 -> stringResource(R.string.mate_navi_sign_unknown)
            NaviLimits.UNLIMITED -> stringResource(R.string.mate_navi_sign_unlimited)
            else -> "$onMap km/h"
        }), style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
    }
}

/** The values there are on signs in Germany and around it. */
internal val SIGN_CHOICES = listOf(10, 20, 30, 40, 50, 60, 70, 80, 90, 100, 110, 120, 130, NaviLimits.UNLIMITED)
private const val SIGN_CARD_MS = 20_000L
