// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.guide.NaviSpeaker
import app.idmate.mate.theme.Mate

// The round buttons over the map: back to the car, the voice.

/** L-009: puts the map back on the car after the driver moved it (no glide back by time without a route). */
@Composable
internal fun RecenterButton(onClick: () -> Unit) {
    Row(Modifier.heightIn(min = 64.dp).floatEdge(RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp))
        .background(Mate.cardSolid).clickable(onClick = onClick).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.MyLocation, null, tint = Mate.text, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(10.dp))
        Text(androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_recenter), style = MaterialTheme.typography.titleMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = Mate.text)
    }
}
/** Mate Navi's voice: loud, only warnings, mute (O192) - one tap goes to the next, its word beside the sign. */
@Composable
internal fun VoiceButton(mode: NaviSpeaker.Mode, onClick: () -> Unit) {
    val (icon, label) = when (mode) {
        NaviSpeaker.Mode.LOUD -> Icons.AutoMirrored.Rounded.VolumeUp to net.prototux.aare.R.string.mate_navi_voice_loud
        NaviSpeaker.Mode.BRIEF -> Icons.AutoMirrored.Rounded.VolumeDown to net.prototux.aare.R.string.mate_navi_voice_brief
        NaviSpeaker.Mode.ALERTS -> Icons.Rounded.Warning to net.prototux.aare.R.string.mate_navi_voice_alerts
        NaviSpeaker.Mode.MUTE -> Icons.AutoMirrored.Rounded.VolumeOff to net.prototux.aare.R.string.mate_navi_voice_mute
    }
    Row(Modifier.heightIn(min = 64.dp).floatEdge(RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp))
        .background(Mate.cardSolid).clickable(onClick = onClick).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (mode == NaviSpeaker.Mode.MUTE) Mate.warn else Mate.text, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(10.dp))
        Text(androidx.compose.ui.res.stringResource(label), style = MaterialTheme.typography.titleMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = Mate.text)
    }
}
