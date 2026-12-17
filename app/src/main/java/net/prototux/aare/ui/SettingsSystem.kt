// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.ui

import androidx.compose.ui.platform.LocalResources
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.idmate.mate.debug.LogScrub
import app.idmate.mate.debug.Recorder
import app.idmate.mate.debug.SessionAapLog
import app.idmate.mate.music.Offline
import app.idmate.mate.navi.search.Places
import app.idmate.mate.phone.MateTransfer
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.aare.DiagLog
import net.prototux.aare.R
import net.prototux.aare.Settings
import rikka.shizuku.Shizuku

// Tablet app: test recording, the log, about and licences, moving the settings to another device.

/**
 * Test recording (O98): shown when a task has been left (files/pruef/aufgabe.txt) or a recording runs. The user
 * records what the task asks for on the car screen, with a photo after each step.
 */
@Composable
internal fun RecorderCard() {
    val ctx = LocalContext.current
    var task by remember { mutableStateOf(Recorder.task(ctx)) }
    LaunchedEffect(Unit) { while (true) { task = Recorder.task(ctx); kotlinx.coroutines.delay(2000) } }
    val on = Recorder.on
    val t = task ?: if (on) "" else return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(if (on) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.4f)))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(if (on) R.string.rec_title_on else R.string.rec_title), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        if (t.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(t, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!on) androidx.compose.material3.Button(onClick = { Recorder.start(ctx) }) { Text(stringResource(R.string.rec_start)) }
            else {
                androidx.compose.material3.Button(onClick = { Recorder.photo() }) {
                    Text(stringResource(R.string.rec_photo, Recorder.photos + 1))
                }
                androidx.compose.material3.OutlinedButton(onClick = { Recorder.stop() }) { Text(stringResource(R.string.rec_stop)) }
            }
        }
        Text(stringResource(R.string.rec_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f), modifier = Modifier.padding(top = 8.dp))
    }
}
/** Mate Navi's frame rate (O174): an even 30 by default, the video's rate for tests. */
@Composable
internal fun NaviFpsCard(settings: Settings) {
    Section(stringResource(R.string.navi_fps_title)) {
        var fps by remember { mutableStateOf(settings.naviFps) }
        Choices("", listOf("30" to stringResource(R.string.navi_fps_30), "video" to stringResource(R.string.navi_fps_video)), fps) {
            fps = it; settings.naviFps = it }
        Text(stringResource(R.string.navi_fps_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable
internal fun LogCard() {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val settings = remember { Settings(ctx) }
    val log by DiagLog.lines.collectAsState()
    val title = stringResource(R.string.setup_section_connection_log)
    // Saves the log as a file the user picks (20.11.2026: "Die teilen Funktion für den log kann raus ... bei android kann
    // man darüber gar nicht kopieren. Nicht mal speichern ... der herkömmliche Weg über speichern. Dann kann Kopie ganz
    // raus."): the version for reading through (DiagLog.digest); the issue log is the same without private data (LogScrub)
    // kept over a turn of the device or a day/night change while the save dialog is open (I-188: the issue log came out
    // unfiltered, with positions and Wi-Fi names, and moved the mark)
    var issue by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // System L-109 (26.11.2026: "standardmäßig nur … vom letzten Speichern bis zu diesem Speichern … Den Full Log … nur …,
    // wenn man sagt, ich will den Full Log downloaden"): "Log speichern" takes what is new since the last save, "Ganzes Log"
    // everything kept; either one sets the mark for the next
    var whole by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var savedAt by remember { mutableStateOf(DiagLog.savedAt()) }
    val fresh = remember(log, savedAt) { DiagLog.sinceSaved() }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val lines = if (whole) DiagLog.lines.value else DiagLog.sinceSaved()
            val since = DiagLog.savedAt()
            val part = if (whole || since == 0L || lines.size == DiagLog.lines.value.size) "the whole kept log"
                else "new since the last save (" + java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.ROOT).format(java.util.Date(since)) + ")"
            val text = if (issue) {
                val known = privateValues(ctx)
                DiagLog.digest(lines, net.prototux.aare.BuildConfig.VERSION_NAME, { LogScrub.scrub(it, known) }, part)
            } else DiagLog.digest(lines, net.prototux.aare.BuildConfig.VERSION_NAME, part = part)
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
            // the issue log (a public report) leaves the mark where it is
            if (!issue) { DiagLog.saved(lines); savedAt = DiagLog.savedAt() }
        }.onFailure { Toast.makeText(ctx, resources.getString(R.string.file_save_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_SHORT).show() }
    }
    fun saveAs(asIssue: Boolean, all: Boolean = false) {
        issue = asIssue
        whole = all
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.ROOT).format(java.util.Date())
        save.launch(if (asIssue) "mate-issue-log-$stamp.txt" else if (all) "mate-log-full-$stamp.txt" else "mate-log-$stamp.txt")
    }
    Section(title) {
        // Always shown, so the trace can be turned on before connecting.
        var verbose by remember { mutableStateOf(settings.verboseProtocolLog) }
        Toggle(stringResource(R.string.setup_toggle_verbose_log_title), stringResource(R.string.setup_toggle_verbose_log_subtitle), verbose) {
            verbose = it; settings.verboseProtocolLog = it; SessionAapLog.verbose = it
        }
        if (log.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            // System L-147 V7: saving first, where it is seen at once; the lines below
            Text(if (savedAt == 0L) stringResource(R.string.setup_log_new_never, fresh.size)
                else stringResource(R.string.setup_log_new_since, fresh.size,
                    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(savedAt))),
                style = MaterialTheme.typography.bodyMedium)
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.FilledTonalButton(onClick = { saveAs(false) }, enabled = fresh.isNotEmpty()) { Text(stringResource(R.string.setup_log_save_file)) }
                androidx.compose.material3.OutlinedButton(onClick = { saveAs(false, all = true) }) { Text(stringResource(R.string.setup_log_save_full)) }
                androidx.compose.material3.OutlinedButton(onClick = { saveAs(true) }, enabled = fresh.isNotEmpty()) { Text(stringResource(R.string.setup_log_save_issue)) }
            }
            Text(stringResource(R.string.setup_log_save_issue_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(12.dp))
            // by level and area (19.11.2026: "... damit man die besser überblicken kann ... zum Filtern nach Problemen ...
            // Audio-Tags, Navi-Tags, damit man danach suchen kann"): all, the problems (warnings and errors), or one area
            val entries = remember(log) { log.map(DiagLog::parse) }
            val areas = remember(entries) { entries.map { it.area }.distinct().sorted() }
            var filter by remember { mutableStateOf<String?>(null) }   // null: all, "!": problems, else an area
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                androidx.compose.material3.FilterChip(filter == null, { filter = null }, { Text(stringResource(R.string.setup_log_filter_all)) })
                androidx.compose.material3.FilterChip(filter == "!", { filter = "!" }, { Text(stringResource(R.string.setup_log_filter_problems,
                    entries.count { it.level != DiagLog.Level.INFO })) })
                areas.forEach { a -> androidx.compose.material3.FilterChip(filter == a, { filter = a }, { Text(a) }) }
            }
            val shown = entries.filter { e -> when (filter) { null -> true; "!" -> e.level != DiagLog.Level.INFO; else -> e.area == filter } }
            shown.takeLast(60).forEach { e ->
                Text("${e.stamp}${e.level.tag} ${e.area.padEnd(6)} ${e.text}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = when (e.level) { DiagLog.Level.ERROR -> MaterialTheme.colorScheme.error
                        DiagLog.Level.WARN -> androidx.compose.ui.graphics.Color(0xFFB26A00)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant })
            }
            Row {
                TextButton(onClick = { DiagLog.clear() }) { Text(stringResource(R.string.common_clear)) }
            }
        }
    }
}
/**
 * System L-128 (02.12.2026: "die Modelldaten downloadbar machen ... die Datenanalyse nachvollziehen ... damit schärfen wir
 * das Modell"): below the page "Mein Fahrzeug", the models' data saved as one file through the system's save dialog -
 * the tablet's part and, fetched with the vehicle's access, IDmate's (ModelExport). No places, no addresses.
 */
@Composable
internal fun ModelDataCard() {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val counts by androidx.compose.runtime.produceState(emptyMap<String, Int>(), busy) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            app.idmate.mate.debug.ModelBook.flush(); app.idmate.mate.debug.ModelBook.counts() }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; note = resources.getString(R.string.vehicle_data_working)
        scope.launch {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching {
                val known = privateValues(ctx)
                val mate = app.idmate.mate.navi.vehicle.ModelExport.build(app.idmate.mate.navi.vehicle.ModelExport.collect(ctx,
                    net.prototux.aare.BuildConfig.VERSION_NAME) { LogScrub.scrub(it, known) })
                val (server, why) = app.idmate.mate.navi.vehicle.ModelExport.server(ctx)
                // "wt": a file chosen again is written anew, not over its longer old text
                (ctx.contentResolver.openOutputStream(uri, "wt") ?: error("the file could not be opened"))
                    .use { app.idmate.mate.navi.vehicle.ModelExport.write(it, mate, server, why) }
                server != null
            } }
            busy = false
            note = result.fold({ withServer -> resources.getString(if (withServer) R.string.vehicle_data_saved else R.string.vehicle_data_saved_without_server) },
                { resources.getString(R.string.file_save_failed, it.message ?: it.javaClass.simpleName) })
        }
    }
    Section(stringResource(R.string.vehicle_data_title)) {
        Text(stringResource(R.string.vehicle_data_text), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.vehicle_data_counts, counts[app.idmate.mate.debug.ModelBook.STRETCHES] ?: 0, counts[app.idmate.mate.debug.ModelBook.HEATINGS] ?: 0),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        androidx.compose.material3.FilledTonalButton(onClick = {
            save.launch("mate-modell-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.ROOT).format(java.util.Date()) + ".json")
        }, enabled = !busy, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.vehicle_data_save)) }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
    }
}

/** Values Mate knows to be private, taken out of the issue log word for word (LogScrub). */
private fun privateValues(ctx: android.content.Context): List<String> {
    val s = Settings(ctx)
    val own = listOf(s.mapServer, s.mapToken, s.mapDevice, s.phoneBluetoothAddress, s.browserUrl, s.autoReplyText, s.instanceId)
    val places = runCatching { Places.load(ctx).places.flatMap { listOf(it.name, it.address) } }.getOrDefault(emptyList())
    return (own + places + places.flatMap { it.split(',') }.map { it.trim() }).filter { it.isNotBlank() }.distinct()
}
@Composable
internal fun About() {
    Column(Modifier.fillMaxWidth().padding(8.dp)) {
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))
        // both versions (18.11.2026: "unten die AARE-Version und unsere Version. Beide in der App unten angezeigt. Dass man
        // dann auch, wenn AARE eine neue Version rausbringt, das irgendwie auf einen Stand hält")
        Text(stringResource(R.string.setup_about_versions, net.prototux.aare.BuildConfig.VERSION_NAME,
            net.prototux.aare.BuildConfig.AARE_BASE, net.prototux.aare.BuildConfig.AARE_SEEN),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.setup_about_text, net.prototux.aare.BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 20.11.2026, before the repository went public: the licences of everything Mate uses, and that it is AARE's fork
        var licences by remember { mutableStateOf(false) }
        TextButton(onClick = { licences = true }) { Text(stringResource(R.string.licences_open)) }
        if (licences) LicencesDialog { licences = false }
    }
}
/**
 * One line of [LICENCES]: proper names and licence ids in code, the describing words as resources with the name or the
 * licence id as their %1$s.
 */
private class LicenceRow(val name: String, val licence: String, val nameRes: Int? = null, val licenceRes: Int? = null)
/** What Mate takes from others, with its licence (the same as THIRD_PARTY.md in the repository). */
private val LICENCES: List<Pair<Int, List<LicenceRow>>> = listOf(
    R.string.licences_code to listOf(
        LicenceRow("AARE (prototux and contributors)", "GPL-3.0-or-later", R.string.licences_row_fork),
        LicenceRow("aasdk protocol definitions (f1x.studio, OpenCarDev)", "GPL-3.0-or-later")),
    R.string.licences_libraries to listOf(
        LicenceRow("Ferrostar (Stadia Maps)", "BSD-3-Clause"),
        LicenceRow("MapLibre Native", "BSD-2-Clause"),
        LicenceRow("MapLibre Compose", "BSD-3-Clause"),
        LicenceRow("MapLibre spatial-k", "MIT"),
        LicenceRow("MapLibre Android GeoJSON", "Apache-2.0"),
        LicenceRow("AndroidX, Jetpack Compose, Car App Library, Media3", "Apache-2.0"),
        LicenceRow("Kotlin, kotlinx.coroutines", "Apache-2.0"),
        LicenceRow("Protocol Buffers", "BSD-3-Clause"),
        LicenceRow("OkHttp", "Apache-2.0"),
        LicenceRow("ZXing Android Embedded", "Apache-2.0"),
        LicenceRow("Shizuku API (RikkaApps)", "MIT"),
        LicenceRow("libadb-android (Muntashir Al-Islam)", "GPL-3.0-or-later"),
        LicenceRow("spake2-java (Muntashir Al-Islam)", "LGPL-3.0"),
        LicenceRow("Conscrypt", "Apache-2.0"),
        LicenceRow("Bouncy Castle", "MIT"),
        LicenceRow("HiddenApiBypass (LSPosed)", "Apache-2.0"),
        LicenceRow("sherpa-onnx (k2-fsa), ONNX Runtime", "Apache-2.0, MIT")),
    R.string.licences_downloaded to listOf(
        LicenceRow("(OpenAI)", "MIT", R.string.licences_row_whisper),
        LicenceRow("Thorsten (Thorsten Müller)", "CC0-1.0", R.string.licences_row_piper_voice),
        LicenceRow("Kerstin, Karlsson (rhasspy)", "CC0-1.0", R.string.licences_row_piper_voices),
        LicenceRow("Eva, Ramona (M-AILABS)", "M-AILABS", R.string.licences_row_piper_voices, R.string.licences_lic_bsd_style),
        LicenceRow("Dii, Miro (OpenVoiceOS), Ryan, HFC (US)", "CC BY-NC-SA 4.0", R.string.licences_row_piper_voices, R.string.licences_lic_private),
        LicenceRow("Lessac (US, Blizzard 2013)", "Blizzard 2013", R.string.licences_row_piper_voice, R.string.licences_lic_noncommercial),
        LicenceRow("Cori (GB), LJSpeech (US)", "", R.string.licences_row_piper_voices, R.string.licences_lic_public_domain),
        LicenceRow("Alba (GB)", "CC BY 4.0", R.string.licences_row_piper_voice),
        LicenceRow("Northern English (GB, OpenSLR 83)", "CC BY-SA 4.0", R.string.licences_row_piper_voice),
        LicenceRow("(Kokoro-82M)", "Apache-2.0", R.string.licences_row_kokoro),
        LicenceRow("espeak-ng", "GPL-3.0", R.string.licences_row_espeak)),
    R.string.licences_data to listOf(
        LicenceRow("Noto Sans", "SIL OFL 1.1", R.string.licences_row_noto),
        LicenceRow("© OpenStreetMap contributors", "ODbL 1.0", R.string.licences_row_osm),
        LicenceRow("Protomaps basemaps", "CC0-1.0, BSD-3-Clause", R.string.licences_row_protomaps),
        LicenceRow("Open-Meteo", "CC BY 4.0", R.string.licences_row_open_meteo),
        LicenceRow("Deutscher Wetterdienst", "GeoNutzV", R.string.licences_row_dwd),
        LicenceRow("RainViewer", "RainViewer", R.string.licences_row_rainviewer, R.string.licences_lic_terms),
        LicenceRow("USGS 3DEP, SRTM, GMTED2010; NOAA ETOPO1; Copernicus EU-DEM (EU)", "", R.string.licences_row_heights, R.string.licences_lic_public),
        LicenceRow("TomTom", "TomTom", R.string.licences_row_tomtom, R.string.licences_lic_terms),
        LicenceRow("Valhalla", "MIT", R.string.licences_row_valhalla)),
)
@Composable
private fun LicencesDialog(onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.common_close)) } },
        title = { Text(stringResource(R.string.licences_title)) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn {
                item { Text(stringResource(R.string.licences_intro), style = MaterialTheme.typography.bodyMedium) }
                LICENCES.forEach { (head, rows) ->
                    item { Spacer(Modifier.height(12.dp)); Text(stringResource(head), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                    rows.forEach { row -> item {
                        val what = row.nameRes?.let { stringResource(it, row.name) } ?: row.name
                        val licence = row.licenceRes?.let { stringResource(it, row.licence) } ?: row.licence
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(what, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Text(licence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } }
                }
            }
        })
}
/** Einstellungen übertragen: save all of Mate's settings to a file and take them in again (MateTransfer). */
@Composable
internal fun TransferPage() {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    // what is restored right now (17.11.2026: "Wäre gut zu sehen, was er gerade entpackt")
    var current by remember { mutableStateOf<String?>(null) }
    val mapsBytes = remember { MateTransfer.mapsBytes(ctx) }
    var withMaps by remember { mutableStateOf(mapsBytes > 0) }
    val voicesBytes = remember { MateTransfer.voicesBytes(ctx) }
    var withVoices by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun mb(b: Long) = "%.0f MB".format(b / 1_048_576.0)
    // on a worker thread with the bytes so far: the offline maps are gigabytes
    fun run(work: ((Long) -> Unit) -> Int, done: (Int) -> String) {
        busy = ""; note = null
        scope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { work { b -> scope.launch { busy = mb(b) } } }
            }
            busy = null; current = null
            note = r.map(done).getOrElse { resources.getString(R.string.transfer_failed, app.idmate.mate.core.ShownFailure.text(ctx, it)) }
        }
    }
    val save = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) run({ p -> MateTransfer.export(ctx, uri, withMaps, p, withVoices) }) { resources.getString(R.string.transfer_saved, it) }
    }
    val load = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run({ p -> MateTransfer.import(ctx, uri, p) { w -> scope.launch { current = w } } }) { resources.getString(R.string.transfer_loaded, it) }
    }
    androidx.compose.foundation.layout.Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.transfer_intro), style = MaterialTheme.typography.bodyMedium)
        // the offline maps too (the user's wish of 17.11.2026: "Offline Karten wäre auch gut")
        if (mapsBytes > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(withMaps, { withMaps = it })
            Text(stringResource(R.string.transfer_maps, mb(mapsBytes)), style = MaterialTheme.typography.bodyLarge)
        }
        if (voicesBytes > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(withVoices, { withVoices = it })
            Text(stringResource(R.string.transfer_voices, mb(voicesBytes)), style = MaterialTheme.typography.bodyLarge)
        }
        androidx.compose.material3.Button(enabled = busy == null, onClick = { save.launch("mate-einstellungen-" + java.time.LocalDate.now() + ".zip") }) { Text(stringResource(R.string.transfer_save)) }
        busy?.let { Text(stringResource(R.string.transfer_busy, it), style = MaterialTheme.typography.bodyLarge) }
        current?.let { Text(stringResource(R.string.transfer_now, it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
        androidx.compose.material3.OutlinedButton(enabled = busy == null, onClick = { load.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text(stringResource(R.string.transfer_load)) }
        Text(stringResource(R.string.transfer_secret_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        note?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary) }
        if (note != null && note!!.startsWith(resources.getString(R.string.transfer_loaded_prefix))) androidx.compose.material3.Button(onClick = {
            restartMate(ctx)
        }) { Text(stringResource(R.string.transfer_restart)) }
    }
}
