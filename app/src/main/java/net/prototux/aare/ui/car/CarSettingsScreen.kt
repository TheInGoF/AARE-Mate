// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.ui.car

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.idmate.mate.theme.MateAccent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import app.idmate.mate.update.first
import net.prototux.aare.R
import net.prototux.aare.Settings
import net.prototux.aare.media.Pill
import net.prototux.aare.ui.theme.LocalCarDimens

/**
 * The car's own settings app: what drivers change from the car, like Android Auto's. The rest
 * stays in AARE on the phone.
 */
@Composable
internal fun CarSettingsScreen(settings: Settings, modifier: Modifier) {
    var theme by remember { mutableStateOf(settings.carTheme) }
    var banners by remember { mutableStateOf(settings.messageBanners) }
    var aloud by remember { mutableStateOf(settings.readMessagesAloud) }
    var audio by remember { mutableStateOf(settings.carAudio) }
    var passenger by remember { mutableStateOf(settings.ignoreDriving) }
    var accent by remember { mutableStateOf(settings.mateAccent) }
    var tabletNight by remember { mutableStateOf(settings.tabletFollowsNight) }
    // System L-147 V4: a new version found (by the daily look too) - its row first, where it is seen at once
    val update by app.idmate.mate.update.AppUpdater.state.collectAsState()
    val updateFirst = update.first
    LazyColumn(
        modifier.background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item { Text(stringResource(R.string.setup_app_entry_settings), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground) }
        if (updateFirst) {
            item(key = "app-group") { Group(stringResource(R.string.car_settings_group_app)) }
            item(key = "app-update") { app.idmate.mate.update.AppUpdateRow() }
        }
        // in groups, what is looked at first (System L-137): the look, the drive, messages, sound
        item { Group(stringResource(R.string.car_settings_group_look)) }
        item {
            Choice(stringResource(R.string.setup_choice_colors), listOf(Settings.THEME_AUTO to stringResource(R.string.setup_choice_colors_auto), Settings.THEME_SUN to stringResource(R.string.setup_choice_colors_sun), Settings.THEME_DARK to stringResource(R.string.setup_choice_dark), Settings.THEME_LIGHT to stringResource(R.string.setup_choice_light)), theme) {
                theme = it; settings.carTheme = it
            }
        }
        item { SwitchRow(stringResource(R.string.car_settings_tablet_night_title), stringResource(R.string.car_settings_tablet_night_subtitle), tabletNight) { tabletNight = it; settings.tabletFollowsNight = it } }
        // the car's apps take the new colour through the settings' listener (CarRuntime), from here and from the tablet
        item { AccentChoice(accent, onLive = { Mate.pick(it) }) { accent = it; settings.mateAccent = it; Mate.pick(it) } }
        item { Group(stringResource(R.string.car_settings_group_drive)) }
        // the same words as the phone app's settings (System N-039), not wordings of the car's own
        item { SwitchRow(stringResource(R.string.setup_toggle_passenger_title), stringResource(R.string.setup_toggle_passenger_subtitle), passenger) { passenger = it; settings.ignoreDriving = it } }
        item { Group(stringResource(R.string.car_settings_group_messages)) }
        item { SwitchRow(stringResource(R.string.msg_toggle_banners_title), stringResource(R.string.msg_toggle_banners_subtitle), banners) { banners = it; settings.messageBanners = it } }
        item { SwitchRow(stringResource(R.string.msg_toggle_read_aloud_title), stringResource(R.string.msg_toggle_read_aloud_subtitle), aloud) { aloud = it; settings.readMessagesAloud = it } }
        item { Group(stringResource(R.string.car_settings_group_sound)) }
        item { SwitchRow(stringResource(R.string.audio_toggle_enable_title), stringResource(R.string.audio_toggle_enable_subtitle), audio) { audio = it; settings.carAudio = it } }
        // System L-144: Mate updates itself from here (06.12.2026: "wenn ich da einfach sagen kann, ich möchte die App
        // aktualisieren. Dass ich nicht jedes Mal das über Android machen muss")
        if (!updateFirst) {
            item(key = "app-group") { Group(stringResource(R.string.car_settings_group_app)) }
            item(key = "app-update") { app.idmate.mate.update.AppUpdateRow() }
        }
    }
}

/** The name of a group of settings, in the contrast colour, with a line above it. */
@Composable
private fun Group(title: String) {
    Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(top = 8.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 14.dp))
    }
}

/**
 * The contrast colour (System L-137), as the car sets its ambient light: one dark, round bar, in it a thin rainbow
 * line - white at the left, then every hue - and a round dot where the choice is. Only the colour is picked; how
 * bright it is drawn is Mate's part, so it always reads. [tablet]: the same bar, smaller, on the tablet's settings
 * page Aussehen (System L-147 V7).
 */
@Composable
internal fun AccentChoice(selected: String, onLive: (String) -> Unit, tablet: Boolean = false, onSelect: (String) -> Unit) {
    val touch = if (tablet) 48.dp else LocalCarDimens.current.touchTarget
    var key by remember { mutableStateOf(selected) }
    fun rgb(c: Int) = Color(0xFF000000.toInt() or c)
    val line = remember { androidx.compose.ui.graphics.Brush.horizontalGradient((0..72).map { rgb(MateAccent.at(it / 72.0)) }) }
    val own = Mate.accent
    Column(Modifier.widthIn(max = 1100.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Text(stringResource(R.string.car_settings_accent), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                Text(stringResource(R.string.car_settings_accent_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val own = { key = MateAccent.DEFAULT; onSelect(MateAccent.DEFAULT) }
            if (tablet) androidx.compose.material3.FilterChip(selected == MateAccent.DEFAULT, own, { Text(stringResource(R.string.car_settings_accent_own)) })
            else Pill(stringResource(R.string.car_settings_accent_own), selected = selected == MateAccent.DEFAULT, onClick = own)
        }
        Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(touch).testTag("accent-slider").clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(50))
            .pointerInput(Unit) {
                val pad = 44.dp.toPx()
                fun at(x: Float) = MateAccent.keyAt(((x - pad) / (size.width - 2 * pad)).toDouble())
                awaitEachGesture {
                    // also a touch something above has seen; taken at once, so the list below does not scroll with it
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    key = at(down.position.x); onLive(key)
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!e.pressed) break
                        key = at(e.position.x); onLive(key); e.consume()
                    }
                    onSelect(key)
                }
            }) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(touch)) {
                val pad = 44.dp.toPx(); val y = size.height / 2; val w = size.width - 2 * pad
                drawLine(line, androidx.compose.ui.geometry.Offset(pad, y), androidx.compose.ui.geometry.Offset(pad + w, y), strokeWidth = 6.dp.toPx(),
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
                val x = pad + (MateAccent.position(key) * w).toFloat()
                drawCircle(Color.Black.copy(alpha = 0.55f), 17.dp.toPx(), androidx.compose.ui.geometry.Offset(x, y))
                drawCircle(own, 14.dp.toPx(), androidx.compose.ui.geometry.Offset(x, y))
            }
        }
    }
}

@Composable
private fun Choice(title: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Column {
        // the name of a group of choices: a second line above them, not a heading beside the page's title (O151)
        Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            options.forEach { (value, label) -> Pill(label, selected = value == selected, onClick = { onSelect(value) }) }
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // not across the whole screen: the switch stays beside its words, within the driver's reach (O151)
    Row(Modifier.widthIn(max = 760.dp).fillMaxWidth().heightIn(min = LocalCarDimens.current.touchTarget).clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // Mate's colours: the theme's own left the switch a grey bar without a visible knob on the dark screen (16.11.2026)
        Switch(checked = checked, onCheckedChange = onChange, colors = androidx.compose.material3.SwitchDefaults.colors(
            checkedThumbColor = Mate.bg, checkedTrackColor = Mate.accent, checkedBorderColor = Mate.accent,
            uncheckedThumbColor = Mate.textDim, uncheckedTrackColor = Mate.surface, uncheckedBorderColor = Mate.textDim))
    }
}
