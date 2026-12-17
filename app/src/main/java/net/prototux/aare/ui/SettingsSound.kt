// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.idmate.mate.carlink.CarRingtone
import app.idmate.mate.carlink.QuietWithoutCar
import app.idmate.mate.carlink.SelfAdb
import app.idmate.mate.core.appDetails
import app.idmate.mate.core.startSafely
import app.idmate.mate.sound.CarEq
import app.idmate.mate.sound.CarEqAnalysis
import app.idmate.mate.sound.CarEqMeasure
import app.idmate.mate.sound.CarSound
import app.idmate.mate.sound.CarSound.Kind as SoundKind
import app.idmate.mate.sound.MediaFade
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.aare.R
import net.prototux.aare.Settings
import net.prototux.aare.audio.CaptureMethod
import net.prototux.aare.audio.CaptureMethods
import net.prototux.aare.car.DrivingMode
import net.prototux.aare.eqGains
import net.prototux.aare.eqOn
import net.prototux.aare.host.AndroidAutoApps
import net.prototux.aare.host.PhoneApp
import net.prototux.aare.knownCars
import net.prototux.aare.service.ProjectionService
import net.prototux.aare.setEq
import rikka.shizuku.Shizuku

// Tablet app: Mate's sound for the car (equaliser, measuring, levels, prompts, ringtone).

/**
 * Mate's sound for the car, in two layers (System L-007, L-010: "klar getrennt und beschriftet, was die Einmessung ist
 * und was nur ein Klang-Preset ist"): 1. the measurement of the car's speakers, kept per car, several to choose from
 * (L-006); 2. the preset for the taste by the kind of app that plays (L-008, L-009). A preset never changes the
 * measurement (I-011). Works on everything Mate sends to the car's media channel, not on navigation prompts.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SoundCard(settings: Settings) {
    val ctx = LocalContext.current
    val car = remember { settings.knownCars.maxByOrNull { it.value }?.key.orEmpty() }
    val S = CarSound
    var on by remember { mutableStateOf(settings.eqOn(car)) }
    var version by remember { mutableStateOf(0) }           // counts every change, for what is read anew
    fun changed() { version++; S.apply(ctx, car) }
    val measures = remember(version) { S.measures(ctx, car) }
    val active = remember(version) { S.activeMeasure(ctx, car) }
    var kind by remember { mutableStateOf(SoundKind.MUSIC) }
    val presets = remember(version) { S.presets(ctx) }
    val presetKey = remember(version, kind) { S.presetKey(ctx, kind) }
    // the sliders: the chosen preset, or what the driver is shaping from it (saved as an own preset)
    var draft by remember(version, kind) { mutableStateOf<FloatArray?>(null) }
    val shown = draft ?: S.preset(ctx, presetKey).gains
    var naming by remember { mutableStateOf(false) }
    val presetNames = mapOf("flat" to R.string.sound_preset_flat, "bass" to R.string.sound_preset_bass, "treble" to R.string.sound_preset_treble,
        "voice" to R.string.sound_preset_voice, "jazz" to R.string.sound_preset_jazz, "rock" to R.string.sound_preset_rock,
        "pop" to R.string.sound_preset_pop, "classic" to R.string.sound_preset_classic, "book" to R.string.sound_preset_book,
        "podcast" to R.string.sound_preset_podcast)
    @Composable fun presetName(p: CarSound.Preset) = p.name?.takeIf { p.own } ?: stringResource(presetNames[p.key] ?: R.string.sound_preset_flat)
    val dateFmt = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Section(stringResource(R.string.sound_section_filter)) {
            Toggle(stringResource(R.string.sound_toggle_title), stringResource(R.string.sound_toggle_subtitle), on) {
                on = it; settings.setEq(car, on, settings.eqGains(car)); changed() }
            // System L-104: music with little bass gets some more, so the system is driven evenly from song to song
            var bass by remember { mutableStateOf(settings.bassLevel) }
            Toggle(stringResource(R.string.sound_bass_level_title), stringResource(R.string.sound_bass_level_subtitle), bass) {
                bass = it; settings.bassLevel = it; changed() }
            Text(if (car.isBlank()) stringResource(R.string.sound_car_hint_any) else stringResource(R.string.sound_car_hint, car),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.sound_total), style = MaterialTheme.typography.bodyLarge)
            EqCurve(S.combined(S.correction(ctx, car), shown), on)
            Text(stringResource(R.string.sound_layers_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // 1. the measurement: what corrects the car's speakers
        Section(stringResource(R.string.sound_section_measure)) {
            Text(stringResource(R.string.sound_measure_layer_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            @Composable fun row(id: Long, title: String, sub: String?, onDelete: (() -> Unit)?) {
                Row(Modifier.fillMaxWidth().clickable { S.useMeasure(ctx, car, id); changed() }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.RadioButton(selected = active == id, onClick = { S.useMeasure(ctx, car, id); changed() })
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.bodyLarge)
                        sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    onDelete?.let { d -> androidx.compose.material3.TextButton(onClick = d) { Text(stringResource(R.string.sound_measure_delete)) } }
                }
            }
            row(0, stringResource(R.string.sound_measure_none), null, null)
            val targets = mapOf("neutral" to R.string.sound_target_neutral, "warm" to R.string.sound_target_warm, "bass" to R.string.sound_target_bass)
            measures.forEach { m ->
                row(m.id, m.name.ifBlank { dateFmt.format(java.util.Date(m.id)) },
                    stringResource(R.string.sound_measure_row, stringResource(targets[m.target] ?: R.string.sound_target_neutral),
                        m.gains.joinToString(" ") { val v = it.toInt(); if (v > 0) "+$v" else "$v" })) { S.deleteMeasure(ctx, car, m.id); changed() }
            }
            if (measures.size > 1) Text(stringResource(R.string.sound_measure_compare), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            MeasureSection { measured, target -> S.addMeasure(ctx, car, measured, target); if (!on) { on = true; settings.setEq(car, true, settings.eqGains(car)) }; changed() }
        }
        // 2. the preset: the taste, by the kind of app
        Section(stringResource(R.string.sound_section_preset)) {
            Text(stringResource(R.string.sound_preset_layer_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Choices(stringResource(R.string.sound_kind_for), listOf(SoundKind.MUSIC.key to stringResource(R.string.sound_kind_music),
                SoundKind.PODCAST.key to stringResource(R.string.sound_kind_podcast), SoundKind.BOOK.key to stringResource(R.string.sound_kind_book),
                SoundKind.FILM.key to stringResource(R.string.sound_kind_film)), kind.key) {
                kind = SoundKind.of(it) ?: SoundKind.MUSIC }
            Spacer(Modifier.height(8.dp))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                presets.forEach { p ->
                    androidx.compose.material3.FilterChip(selected = draft == null && p.key == presetKey, onClick = { S.setPreset(ctx, kind, p.key); changed() },
                        label = { Text(presetName(p)) })
                }
            }
            Spacer(Modifier.height(8.dp))
            CarEq.BANDS.forEachIndexed { i, f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (f >= 1000) "${f / 1000} kHz" else "$f Hz", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(64.dp))
                    androidx.compose.material3.Slider(
                        value = shown[i], enabled = on,
                        onValueChange = { v -> draft = shown.copyOf().also { it[i] = Math.round(v * 2f) / 2f } },
                        valueRange = CarEq.MIN_DB.toFloat()..CarEq.MAX_DB.toFloat(),
                        modifier = Modifier.weight(1f),
                    )
                    val g = CarEq.bandLabel(shown[i], androidx.compose.ui.platform.LocalConfiguration.current.locales[0])
                    Text("$g dB", style = MaterialTheme.typography.bodyMedium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.width(72.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (draft != null) {
                    androidx.compose.material3.Button(onClick = { naming = true }) { Text(stringResource(R.string.sound_preset_save)) }
                    androidx.compose.material3.OutlinedButton(onClick = { draft = null }) { Text(stringResource(R.string.sound_measure_discard)) }
                } else presets.firstOrNull { it.key == presetKey && it.own }?.let { p ->
                    androidx.compose.material3.OutlinedButton(onClick = { S.deleteOwn(ctx, p.key); changed() }) { Text(stringResource(R.string.sound_preset_delete)) }
                }
            }
            Text(stringResource(R.string.sound_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // which kind each app is (E-006): found by Mate, changeable by hand
        Section(stringResource(R.string.sound_section_kinds)) {
            Text(stringResource(R.string.sound_kinds_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val apps by produceState<List<net.prototux.aare.host.PhoneApp>?>(null) {
                value = withContext(Dispatchers.IO) { net.prototux.aare.host.AndroidAutoApps.mediaApps(ctx) }
            }
            val list = apps
            if (list == null) Text(stringResource(R.string.setup_app_list_loading), style = MaterialTheme.typography.bodyMedium)
            else remember(list, version) { list.groupBy { S.kind(ctx, it.packageName) } }.toSortedMap(compareBy { it.ordinal }).forEach { (k, inKind) ->
                Spacer(Modifier.height(8.dp))
                Text(stringResource(when (k) { SoundKind.MUSIC -> R.string.sound_kind_music; SoundKind.BOOK -> R.string.sound_kind_book
                    SoundKind.PODCAST -> R.string.sound_kind_podcast; SoundKind.NAVI -> R.string.sound_kind_navi; SoundKind.FILM -> R.string.sound_kind_film }),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                inKind.sortedBy { it.label.lowercase() }.forEach { app ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(app.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        val auto = S.autoKind(ctx, app.packageName)
                        listOf(SoundKind.MUSIC to R.string.sound_kind_music, SoundKind.PODCAST to R.string.sound_kind_podcast,
                            SoundKind.BOOK to R.string.sound_kind_book, SoundKind.FILM to R.string.sound_kind_film, SoundKind.NAVI to R.string.sound_kind_navi).forEach { (kk, label) ->
                            androidx.compose.material3.FilterChip(selected = k == kk, modifier = Modifier.padding(start = 4.dp),
                                onClick = { S.setKind(ctx, app.packageName, if (kk == auto) null else kk); changed() },
                                label = { Text(if (kk == auto) stringResource(R.string.sound_kind_auto, stringResource(label)) else stringResource(label)) })
                        }
                    }
                }
            }
            Text(stringResource(R.string.sound_kinds_auto), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (naming) {
        var name by remember { mutableStateOf("") }
        androidx.compose.material3.AlertDialog(onDismissRequest = { naming = false },
            title = { Text(stringResource(R.string.sound_preset_save)) },
            text = { androidx.compose.material3.OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.sound_preset_name)) }, singleLine = true) },
            confirmButton = { androidx.compose.material3.TextButton(enabled = name.isNotBlank(), onClick = {
                draft?.let { d -> val key = S.saveOwn(ctx, name, d); S.setPreset(ctx, kind, key) }
                naming = false; changed() }) { Text(stringResource(R.string.common_ok)) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { naming = false }) { Text(stringResource(R.string.common_cancel)) } })
    }
}
/** Measuring the car with the phone's microphone (O50, stage 2): pink noise through the car, the bands from what was heard. */
@Composable
private fun MeasureSection(apply: (FloatArray, String) -> Unit) {
    val ctx = LocalContext.current
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var phase by remember { mutableStateOf<CarEqMeasure.Phase?>(null) }
    var result by remember { mutableStateOf<CarEqAnalysis.Result?>(null) }
    var run by remember { mutableStateOf<CarEqMeasure?>(null) }
    var linked by remember { mutableStateOf(CarEq.mediaLinked) }
    var driving by remember { mutableStateOf(CarEq.carDriving) }
    val targetPrefs = remember { ctx.getSharedPreferences("mate_sound", android.content.Context.MODE_PRIVATE) }
    var target by remember { mutableStateOf(targetPrefs.getString("target", "neutral") ?: "neutral") }
    LaunchedEffect(Unit) {
        while (true) { linked = CarEq.mediaLinked; driving = CarEq.carDriving; kotlinx.coroutines.delay(1000) }
    }
    DisposableEffect(Unit) { onDispose { run?.cancel() } }
    fun start() {
        result = null
        run = CarEqMeasure(ctx.applicationContext).also { m ->
            m.run(CarEqAnalysis.TARGETS.firstOrNull { it.first == target }?.second ?: FloatArray(10), { p -> main.post { phase = p } }) { r -> main.post { result = r; phase = null; run = null } }
        }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) start() }
    Section(stringResource(R.string.sound_measure_title)) {
        Text(stringResource(R.string.sound_measure_steps), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.sound_measure_mic), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        val r = result
        val g = r?.gains
        when {
            run != null -> {
                Text(stringResource(when (phase) { CarEqMeasure.Phase.SWEEP -> R.string.sound_measure_sweep; else -> R.string.sound_measure_quiet }),
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                androidx.compose.material3.OutlinedButton(onClick = { run?.cancel() }) { Text(stringResource(R.string.sound_measure_cancel)) }
            }
            g != null -> {
                Text(stringResource(R.string.sound_measure_result), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(8.dp))
                EqCurve(g, true)
                Text(g.joinToString("  ") { val v = it.toInt(); if (v > 0) "+$v" else "$v" } + " dB",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Button(onClick = { apply(g, target); result = null }) { Text(stringResource(R.string.sound_measure_apply)) }
                    androidx.compose.material3.OutlinedButton(onClick = { result = null }) { Text(stringResource(R.string.sound_measure_discard)) }
                }
            }
            else -> {
                if (r != null) Text(stringResource(if (r.error == "quiet") R.string.sound_measure_too_quiet else R.string.sound_measure_failed),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                val why = when { driving -> R.string.sound_measure_parked_only; !linked -> R.string.sound_measure_no_car; else -> null }
                val targetNames = mapOf("neutral" to R.string.sound_target_neutral, "warm" to R.string.sound_target_warm, "bass" to R.string.sound_target_bass)
                Choices(stringResource(R.string.sound_target), CarEqAnalysis.TARGETS.map { it.first to stringResource(targetNames.getValue(it.first)) }, target) {
                    target = it; targetPrefs.edit().putString("target", it).apply()
                }
                Text(stringResource(R.string.sound_target_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                if (why != null) Text(stringResource(why), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                androidx.compose.material3.Button(enabled = why == null, onClick = {
                    if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) start()
                    else mic.launch(android.Manifest.permission.RECORD_AUDIO)
                }) { Text(stringResource(R.string.sound_measure_start)) }
            }
        }
    }
}
/** The filter's effect from 20 Hz to 20 kHz (log scale), with the 0 dB line; dimmed while the filter is off. */
@Composable
private fun EqCurve(gains: FloatArray, on: Boolean) {
    val line = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    val grid = MaterialTheme.colorScheme.outlineVariant
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val lo = CarEq.MIN_DB - 6f; val hi = CarEq.MAX_DB + 6f
        fun y(dB: Double) = (size.height * (hi - dB) / (hi - lo)).toFloat().coerceIn(0f, size.height)
        drawLine(grid, androidx.compose.ui.geometry.Offset(0f, y(0.0)), androidx.compose.ui.geometry.Offset(size.width, y(0.0)), strokeWidth = 2f)
        for (f in CarEq.BANDS) {
            val x = (size.width * Math.log10(f / 20.0) / 3).toFloat()
            drawLine(grid, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), strokeWidth = 1f)
        }
        val path = androidx.compose.ui.graphics.Path()
        val n = 120
        for (k in 0..n) {
            val f = 20.0 * Math.pow(1000.0, k / n.toDouble())
            val px = size.width * k / n
            val py = y(CarEq.responseDb(gains, f))
            if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, line, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 5f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}
/**
 * The same loudness for everything (N-039: from the page Musik to Klang): Mate's music levelled to a target, and on
 * wish the other apps and the prompts too.
 */
@Composable
internal fun LevelCard(settings: Settings) {
    Section(stringResource(R.string.sound_level_section)) {
        var level by remember { mutableStateOf(settings.musicLevel) }
        Toggle(stringResource(R.string.music_level_title), stringResource(R.string.music_level_hint), level) { level = it; settings.musicLevel = it }
        if (level) {
            var boost by remember { mutableStateOf(settings.musicLevelBoostDb) }
            Text(stringResource(R.string.music_level_boost, -18 + boost, boost), style = MaterialTheme.typography.bodyLarge)
            androidx.compose.material3.Slider(
                value = boost.toFloat(), valueRange = 0f..10f, steps = 9,
                onValueChange = { boost = Math.round(it) }, onValueChangeFinished = { settings.musicLevelBoostDb = boost },
            )
            Text(stringResource(R.string.music_level_boost_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // 18.11.2026 ("alle anderen System-Apps sollten dann auch leiser gemacht werden und dem Zielpegel von der
            // Musik-App angepasst sein"): the same target for audio books, podcasts, other music apps and prompts
            var all by remember { mutableStateOf(settings.levelAll) }
            Toggle(stringResource(R.string.music_level_all), stringResource(R.string.music_level_all_hint), all) { all = it; settings.levelAll = it }
        }
    }
}
@Composable
internal fun MessageSettings(settings: Settings, refresh: Int) {
    val ctx = LocalContext.current
    var banners by remember { mutableStateOf(settings.messageBanners) }
    var bannerSeconds by remember { mutableStateOf(settings.messageBannerSeconds) }
    var preview by remember { mutableStateOf(settings.messagePreview) }
    var groups by remember { mutableStateOf(settings.groupMessages) }
    var aloud by remember { mutableStateOf(settings.readMessagesAloud) }
    var dnd by remember { mutableStateOf(settings.dndWhileDriving) }
    var autoReply by remember { mutableStateOf(settings.autoReply) }
    var replyText by remember { mutableStateOf(settings.autoReplyText) }
    @Suppress("UNUSED_EXPRESSION") refresh
    val access = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Section(stringResource(R.string.msg_settings_title)) {
        if (!access) Check(stringResource(R.string.setup_check_notification_access_title), stringResource(R.string.msg_check_notification_access_subtitle), false) {
            ctx.startSafely(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS), appDetails(ctx))
        }
        Toggle(stringResource(R.string.msg_toggle_banners_title), stringResource(R.string.msg_toggle_banners_subtitle), banners) { banners = it; settings.messageBanners = it }
        if (banners) {
            Text(stringResource(R.string.msg_banner_seconds, bannerSeconds), style = MaterialTheme.typography.bodyLarge)
            androidx.compose.material3.Slider(
                value = bannerSeconds.toFloat(), valueRange = 1f..15f, steps = 13,
                onValueChange = { bannerSeconds = Math.round(it) }, onValueChangeFinished = { settings.messageBannerSeconds = bannerSeconds },
            )
            Toggle(stringResource(R.string.msg_toggle_preview_title), stringResource(R.string.msg_toggle_preview_subtitle), preview) { preview = it; settings.messagePreview = it }
        }
        Toggle(stringResource(R.string.msg_toggle_group_title), stringResource(R.string.msg_toggle_group_subtitle), groups) { groups = it; settings.groupMessages = it }
        Toggle(stringResource(R.string.msg_toggle_read_aloud_title), stringResource(R.string.msg_toggle_read_aloud_subtitle), aloud) { aloud = it; settings.readMessagesAloud = it }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.msg_hint_apps),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Section(stringResource(R.string.msg_section_while_driving)) {
        Toggle(stringResource(R.string.msg_toggle_dnd_title), stringResource(R.string.msg_toggle_dnd_subtitle), dnd) {
            dnd = it; settings.dndWhileDriving = it
        }
        if (dnd) Check(stringResource(R.string.msg_check_dnd_access_title), stringResource(R.string.msg_check_dnd_access_subtitle), DrivingMode.accessGranted(ctx)) {
            ctx.startSafely(Intent(AndroidSettings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), appDetails(ctx))
        }
        Toggle(stringResource(R.string.msg_toggle_autoreply_title), stringResource(R.string.msg_toggle_autoreply_subtitle), autoReply) {
            autoReply = it; settings.autoReply = it
        }
        if (autoReply) OutlinedTextField(replyText, { replyText = it; settings.autoReplyText = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
            label = { Text(stringResource(R.string.msg_autoreply_field_label)) }, singleLine = true)
    }
    }
}
/**
 * System I-157, O-043 (29.11.2026: "das als Einstellung im Telefonmenü … anders ist es, wenn der Benutzer einen Daily Driver
 * als Spendergerät nutzt"): calls while no car is there - the ring muted, a call going on ended when the car goes. Both on
 * for a device that lives in the car; off for one's everyday phone.
 */
@Composable
internal fun WithoutCarSection(settings: net.prototux.aare.Settings) = Section(stringResource(R.string.without_car_title)) {
    val ctx = LocalContext.current
    var mute by remember { mutableStateOf(settings.muteCallsWithoutCar) }
    var end by remember { mutableStateOf(settings.endCallWhenCarGone) }
    Text(stringResource(R.string.without_car_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Toggle(stringResource(R.string.without_car_mute_title), stringResource(R.string.without_car_mute_sub), mute) { mute = it; settings.muteCallsWithoutCar = it }
    if (mute) Check(stringResource(R.string.msg_check_dnd_access_title), stringResource(R.string.msg_check_dnd_access_subtitle),
        QuietWithoutCar.accessGranted(ctx)) {
        ctx.startSafely(Intent(AndroidSettings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), appDetails(ctx))
    }
    Toggle(stringResource(R.string.without_car_end_title), stringResource(R.string.without_car_end_sub), end) { end = it; settings.endCallWhenCarGone = it }
}
/** Car audio: the capture methods, best first, and what each needs. */
@Composable
internal fun AudioSettings(settings: Settings, state: ProjectionService.State, refresh: Int, recheck: () -> Unit) {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(settings.carAudio) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK && r.data != null) ProjectionService.giveAudioConsent(ctx, r.resultCode, r.data!!)
        recheck()
    }
    DisposableEffect(Unit) {
        val l = Shizuku.OnRequestPermissionResultListener { _, _ -> recheck() }
        runCatching { Shizuku.addRequestPermissionResultListener(l) }
        onDispose { runCatching { Shizuku.removeRequestPermissionResultListener(l) } }
    }
    @Suppress("UNUSED_EXPRESSION") refresh
    // what the system way needs, explained here instead of on a web page
    var policyInfo by remember { mutableStateOf(false) }
    if (policyInfo) AlertDialog(
        onDismissRequest = { policyInfo = false },
        title = { Text(stringResource(R.string.audio_policy_info_title)) },
        text = { Text(stringResource(R.string.audio_policy_info_text)) },
        confirmButton = { TextButton(onClick = { policyInfo = false }) { Text(stringResource(android.R.string.ok)) } },
    )
    val policy = CaptureMethods.audioPolicyAvailable(ctx)
    val shizuku = CaptureMethods.shizukuAvailable()
    val shizukuAsk = CaptureMethods.shizukuNeedsPermission()
    val best = when {
        policy -> CaptureMethod.AUDIO_POLICY
        shizuku -> CaptureMethod.SHIZUKU_POLICY
        state.audioCapture -> CaptureMethod.PLAYBACK_CAPTURE
        else -> null
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Section(stringResource(R.string.audio_settings_title)) {
            Toggle(stringResource(R.string.audio_toggle_enable_title), stringResource(R.string.audio_toggle_enable_subtitle), enabled) {
                enabled = it; settings.carAudio = it
            }
            Spacer(Modifier.height(4.dp))
            Text(best?.let { stringResource(R.string.audio_using_method, methodLabel(it)) } ?: stringResource(R.string.audio_no_method),
                style = MaterialTheme.typography.bodyMedium, color = if (best == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        }
        // the speech engine of the device (test drive B14) is chosen under Stimmen only (N-039: it was here twice)
        Section(stringResource(R.string.audio_section_methods)) {
            Check(methodLabel(CaptureMethod.AUDIO_POLICY),
                if (policy) stringResource(R.string.audio_policy_ready)
                else stringResource(R.string.audio_policy_not_ready),
                policy) { policyInfo = true }
            Check(methodLabel(if (shizuku) CaptureMethod.SHIZUKU_POLICY else CaptureMethod.SHIZUKU),
                when {
                    shizuku -> stringResource(R.string.audio_shizuku_ready)
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> stringResource(R.string.audio_shizuku_needs_android12)
                    shizukuAsk -> stringResource(R.string.audio_shizuku_tap_allow)
                    CaptureMethods.shizukuInstalled(ctx) && SelfAdb.paired(ctx) -> stringResource(R.string.self_adb_check_start)
                    CaptureMethods.shizukuInstalled(ctx) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> stringResource(R.string.self_adb_check_pair)
                    CaptureMethods.shizukuInstalled(ctx) -> stringResource(R.string.audio_shizuku_not_running)
                    else -> stringResource(R.string.audio_shizuku_install_hint)
                },
                shizuku) {
                when {
                    shizukuAsk -> runCatching { Shizuku.requestPermission(SHIZUKU_REQUEST) }
                    shizuku -> Unit
                    // installed but not started (after every restart): open Shizuku to start it - the download
                    // page only when it is missing (17.11.2026: "öffnet immer den Browser, obwohl installiert")
                    // System L-063: Mate starts Shizuku itself - paired once over wireless debugging
                    CaptureMethods.shizukuInstalled(ctx) && SelfAdb.paired(ctx) ->
                        SelfAdb.startByHand(ctx)
                    CaptureMethods.shizukuInstalled(ctx) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                        SelfAdb.startPairing(ctx)
                        ctx.startSafely(Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                    }
                    CaptureMethods.shizukuInstalled(ctx) ->
                        ctx.packageManager.getLaunchIntentForPackage(CaptureMethods.SHIZUKU_PACKAGE)?.let { ctx.startSafely(it) }
                    else -> ctx.startSafely(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
                }
            }
            Check(methodLabel(CaptureMethod.PLAYBACK_CAPTURE),
                if (state.audioCapture) stringResource(R.string.audio_playback_ready)
                else stringResource(R.string.audio_playback_not_ready),
                state.audioCapture) {
                val mpm = ctx.getSystemService(MediaProjectionManager::class.java)
                consent.launch(if (Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                    else mpm.createScreenCaptureIntent())
            }
        }
    }
}
/** "Klingelton im Auto": which ring Mate plays in the car while a call comes in, how loud; a tap plays it briefly. */
@Composable
internal fun RingtoneSection(settings: net.prototux.aare.Settings) = Section(stringResource(R.string.ringtone_title)) {
    val ctx = LocalContext.current
    var tone by remember { mutableStateOf(settings.carRingtone) }
    var vol by remember { mutableStateOf(settings.carRingtoneVolume.toString()) }
    fun sample() = CarRingtone.start(ctx, CarRingtone.tone(tone), vol.toInt() / 100f, sample = true)
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { CarRingtone.stop(null) } }
    Text(stringResource(R.string.ringtone_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(10.dp))
    Choices(stringResource(R.string.ringtone_tone), listOf("marimba" to stringResource(R.string.ringtone_marimba), "classic" to stringResource(R.string.ringtone_classic),
        "bell" to stringResource(R.string.ringtone_bell), "soft" to stringResource(R.string.ringtone_soft)), tone) { tone = it; settings.carRingtone = it; sample() }
    Spacer(Modifier.height(8.dp))
    Choices("", listOf("tablet" to stringResource(R.string.ringtone_tablet), "off" to stringResource(R.string.ringtone_off)), tone) {
        tone = it; settings.carRingtone = it; if (it == "off") CarRingtone.stop(null) else sample() }
    if (tone != "off") {
        Spacer(Modifier.height(12.dp))
        Choices(stringResource(R.string.ringtone_volume), listOf("40", "70", "100").map { it to "$it %" }, vol) { vol = it; settings.carRingtoneVolume = it.toInt(); sample() }
    }
}
/**
 * Music under Mate's prompts and warning tones (System L-106, 26.11.2026: "Bei Warntönen und Navi-Ansagen läuft Musik
 * leiser weiter (z. B. 20 %). Podcasts und Hörbücher werden wie bisher angehalten und zurückgespult. In den Einstellungen
 * frei wählbar: Lautstärke beim Leiserstellen (z. B. 0/10/20/30 % oder frei), Verhalten je Art (Musik, Podcast, Hörbuch)."):
 * the level, and per kind of app lowered or paused.
 */
@Composable
internal fun PromptDuckSection(settings: Settings) = Section(stringResource(R.string.prompt_duck_section)) {
    var level by remember { mutableIntStateOf(settings.promptDuckPercent) }
    fun keep(v: Int) { level = v; settings.promptDuckPercent = v; MediaFade.low = v / 100.0 }
    Text(stringResource(R.string.prompt_duck_level, level), style = MaterialTheme.typography.bodyLarge)
    Choices("", listOf(0, 10, 20, 30).map { "$it" to "$it %" }, "$level") { keep(it.toInt()) }
    androidx.compose.material3.Slider(
        value = level.toFloat(), valueRange = 0f..60f, steps = 11,
        onValueChange = { level = Math.round(it / 5f) * 5 }, onValueChangeFinished = { keep(level) },
    )
    Spacer(Modifier.height(8.dp))
    listOf(SoundKind.MUSIC to R.string.sound_kind_music, SoundKind.PODCAST to R.string.sound_kind_podcast, SoundKind.BOOK to R.string.sound_kind_book,
        SoundKind.FILM to R.string.sound_kind_film).forEach { (k, name) ->
        var pause by remember { mutableStateOf(settings.promptPauses(k)) }
        Choices(stringResource(name), listOf("duck" to stringResource(R.string.prompt_way_duck), "pause" to stringResource(R.string.prompt_way_pause)),
            if (pause) "pause" else "duck") { pause = it == "pause"; settings.setPromptPauses(k, pause) }
        Spacer(Modifier.height(8.dp))
    }
    Text(stringResource(R.string.prompt_duck_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
/**
 * How far the music steps back for a voice (also when "read aloud" is tapped in the car) - N-039: from the page
 * Messenger to Ton im Auto, where the sound is.
 */
@Composable
internal fun DuckSection(settings: Settings) = Section(stringResource(R.string.duck_section)) {
    var duck by remember { mutableStateOf(settings.voiceDuckPercent) }
    Text(stringResource(R.string.msg_duck_percent, duck), style = MaterialTheme.typography.bodyLarge)
    androidx.compose.material3.Slider(
        value = duck.toFloat(), valueRange = 0f..20f, steps = 3,
        onValueChange = { duck = (Math.round(it / 5f) * 5) }, onValueChangeFinished = { settings.voiceDuckPercent = duck },
    )
    Text(stringResource(R.string.msg_duck_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
