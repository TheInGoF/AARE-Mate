// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.NetworkLogo
import app.idmate.mate.theme.Mate
import net.prototux.aare.R

/**
 * The parts of Mate Navi's panels over the map, shared by destination, search, route and plan: the panel itself, its
 * header with back and close, the cancel button, and the buttons on the map (destination, resume, a place held).
 * Mate's colours, the car's text sizes, large targets (56 dp and more).
 */
@Composable
internal fun NaviPanel(modifier: Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    // a tap on the panel's own ground stays on it - nothing behind it is hit (Navi I-033)
    Column(modifier.floatEdge(RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(Mate.cardSolid)
        .pointerInput(Unit) { detectTapGestures { } }.padding(20.dp)) {
        content()
    }
}

@Composable
internal fun PanelHeader(title: String, onBack: (() -> Unit)?, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) RoundButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_back), 56.dp, onBack)
        if (onBack != null) Spacer(Modifier.width(12.dp))
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = Mate.text,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        RoundButton(Icons.Rounded.Close, stringResource(R.string.common_close), 56.dp, onClose)
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, size: Dp, onClick: () -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).background(Mate.plate).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = Mate.text, modifier = Modifier.size(size * 0.5f))
    }
}

/** "Abbrechen": the plan (or the guidance) ends, the panel closes. */
@Composable
internal fun CancelButton(modifier: Modifier, label: Int = R.string.mate_navi_cancel, onClick: () -> Unit) {
    Row(modifier.floatEdge(RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).background(Mate.cardSolid).clickable(onClick = onClick).padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Close, null, tint = Mate.text, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(label), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Mate.text)
    }
}

/**
 * "Fortsetzen" (16.11.2026): the trip lost with the connection, offered above "Ziel" - its destination, a tap plans it
 * again from here (the charging anew with the level now), the cross forgets it.
 */
@Composable
internal fun NaviResumeButton(name: String, modifier: Modifier, onGo: () -> Unit, onForget: () -> Unit,
                              /** what the button is (Navi L-057: "Route aus IDmate"); "Fortsetzen" when not given */
                              label: String? = null) {
    Row(modifier.floatEdge(RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(Mate.cardSolid)
        .heightIn(min = 76.dp).widthIn(max = 560.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f, fill = false).clickable(onClick = onGo).heightIn(min = 76.dp).padding(start = 26.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Navigation, null, tint = Mate.accent, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(14.dp))
            // the label may take a second line where it is narrow (the departure of a trip from IDmate)
            Column(Modifier.padding(vertical = 10.dp)) {
                Text(label ?: stringResource(R.string.mate_navi_resume), style = MaterialTheme.typography.labelLarge, color = Mate.textDim)
                Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = Mate.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(Icons.Rounded.Close, stringResource(R.string.mate_navi_resume_forget), tint = Mate.textDim,
            modifier = Modifier.clickable(onClick = onForget).padding(horizontal = 20.dp, vertical = 22.dp).size(32.dp))
    }
}

/**
 * O217: a place held on the map (17.11.2026: "lange auf das gewünschte Ziel in der Map drücken. Navigieren zu oder
 * Zwischenziel"): its address, "Dahin navigieren", and while guiding "Als Zwischenziel".
 */
@Composable
internal fun NaviMapPick(name: String, guiding: Boolean, onGo: () -> Unit, onStop: () -> Unit, onClose: () -> Unit,
                         /** a charger tapped on the map (System L-096): the stop is "Hier laden", planned as a charging stop */
                         charger: Charger? = null) {
    PanelHeader(name, null, onClose)
    androidx.compose.foundation.layout.BoxWithConstraints {
        val low = maxHeight < 240.dp
        val buttonHeight = if (low) 64.dp else 80.dp
        Column(Modifier.verticalScroll(rememberScrollState()).padding(top = if (low) 8.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (low) 8.dp else 12.dp)) {
            if (charger != null) Row(verticalAlignment = Alignment.CenterVertically) {
                NetworkLogo(charger.network, 30.dp)
                Spacer(Modifier.width(12.dp))
                Text(androidx.compose.ui.res.pluralStringResource(R.plurals.mate_navi_pick_charger_info, charger.points, charger.kw, charger.points),
                    style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
            }
            if (guiding) MenuRow(if (charger != null) Icons.Rounded.EvStation else Icons.Rounded.AddLocationAlt,
                stringResource(if (charger != null) R.string.mate_navi_pick_charge_here else R.string.mate_navi_pick_stop), buttonHeight, onStop)
            MenuRow(Icons.Rounded.Navigation, stringResource(R.string.mate_navi_pick_go), buttonHeight, onGo)
        }
    }
}

/** The "Ziel" button on the map, at the driver's side above the controls. */
@Composable
internal fun NaviDestinationButton(modifier: Modifier, onClick: () -> Unit) {
    Row(modifier.floatEdge(RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(Mate.cardSolid).clickable(onClick = onClick)
        .heightIn(min = 76.dp).padding(horizontal = 26.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, tint = Mate.accent, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(14.dp))
        Text(stringResource(R.string.mate_navi_destination), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = Mate.text)
    }
}

@Composable
private fun MenuRow(icon: ImageVector, label: String, height: Dp, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = height).clip(RoundedCornerShape(18.dp)).background(Mate.surface).clickable(onClick = onClick)
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Mate.text, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.titleLarge, color = Mate.text)
    }
}
