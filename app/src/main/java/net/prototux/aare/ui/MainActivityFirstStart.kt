// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.ui

import androidx.compose.ui.platform.LocalResources
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.idmate.mate.language.Language
import app.idmate.mate.phone.MateTransfer
import app.idmate.mate.speech.LocalAsr
import app.idmate.mate.speech.ModelDownload
import app.idmate.mate.speech.Voices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.aare.R
import net.prototux.aare.Settings

/**
 * The first start (18.11.2026: "Beim Einrichten der App, wenn sie vorher nicht installiert war, erfragen, ob eine alte App-
 * Datenbank wiederhergestellt werden soll ... alles andere wie Stimmen und Spracherkennung müsste er beim Erststart nachladen,
 * und das angezeigt wird: es werden noch Pakete heruntergeladen, damit die App in ihren Grundfunktionen funktioniert"):
 * on a fresh install first the question for a backup (the ZIP of "Einstellungen übertragen"), then the base packages - the
 * speech recognition and the voice - loaded with their progress. The base packages card also shows when one is missing later.
 */
@Composable
internal fun FirstStartCard() {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val prefs = remember { ctx.getSharedPreferences("mate_first_start", android.content.Context.MODE_PRIVATE) }
    val fresh = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { it.firstInstallTime == it.lastUpdateTime } }.getOrDefault(false)
    }
    var restoreAsked by remember { mutableStateOf(prefs.getBoolean("restore_asked", !fresh)) }
    var busy by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    // restored: the settings are read when the app starts - the way to start again (System I-100d)
    var restored by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = ""; note = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { MateTransfer.import(ctx, uri, {}) { w -> scope.launch { busy = w } } } }
            busy = null
            restored = r.isSuccess
            note = r.fold({ resources.getString(R.string.transfer_loaded, it) }, { resources.getString(R.string.first_restore_failed, app.idmate.mate.core.ShownFailure.text(ctx, it)) })
            if (restored) {
                restoreAsked = true
                prefs.edit().putBoolean("restore_asked", true).apply()
            }
        }
    }
    // which car (18.11.2026: "beim Einrichten gleich fragen, ob man ein EV oder einen Verbrenner fährt - vielleicht Spaceship
    // oder Dinosaurier - mit dem Hinweis, dass sich Dashboard und Navigation daraufhin anpassen"), then the note on the
    // car's connection (an OBD2 adapter that lets the car sleep)
    var carAsked by remember { mutableStateOf(prefs.getBoolean("car_asked", !fresh)) }
    var obdShown by remember { mutableStateOf(prefs.getBoolean("obd_shown", !fresh)) }
    if (restoreAsked && !carAsked) {
        val st = remember { Settings(ctx) }
        Section(stringResource(R.string.first_car_title)) {
            Text(stringResource(R.string.first_car_hint), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(false to stringResource(R.string.first_car_ev), true to stringResource(R.string.first_car_ice)).forEach { (ice, label) ->
                    androidx.compose.material3.OutlinedButton(onClick = {
                        st.combustion = ice  // Settings.evModelSource follows it
                        carAsked = true; prefs.edit().putBoolean("car_asked", true).apply()
                    }, modifier = Modifier.weight(1f).height(72.dp)) { Text(label, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.first_car_later), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    if (restoreAsked && carAsked && !obdShown) {
        Section(stringResource(R.string.first_obd_title)) {
            Text(stringResource(R.string.first_obd_hint), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.first_obd_warning), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
            androidx.compose.material3.Button(onClick = { obdShown = true; prefs.edit().putBoolean("obd_shown", true).apply() }) {
                Text(stringResource(R.string.first_obd_ok))
            }
        }
        return
    }
    if (!restoreAsked) {
        Section(stringResource(R.string.first_restore_title)) {
            Text(stringResource(R.string.first_restore_hint), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            note?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            val b = busy
            if (b != null) {
                Text(stringResource(R.string.transfer_now, b), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Button(onClick = { load.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text(stringResource(R.string.first_restore_pick)) }
                androidx.compose.material3.OutlinedButton(onClick = { note = null; restoreAsked = true; prefs.edit().putBoolean("restore_asked", true).apply() }) {
                    Text(stringResource(R.string.first_restore_new))
                }
            }
        }
        return
    }
    // the base packages: Whisper base and the voice Thorsten. 18.11.2026 (asked: "nur im WLAN oder nach Rückfrage?" -
    // "Nach Rückfrage"): Mate asks before it loads them - it loaded them by itself at every start, over mobile data too,
    // and a voice deleted on purpose came back. "Nicht laden" is kept: no more asking, they can be loaded under Sprache.
    val progress = ModelDownload.progress
    val asrKey = LocalAsr.STANDARD
    // the device language's first voice (Thorsten in German, Lessac in English)
    val firstVoice = Voices.standard()
    val voiceKey = if (firstVoice.id == "piper") ModelDownload.VOICE else firstVoice.id
    val asrThere = asrKey in LocalAsr.installed(ctx) || progress[asrKey] == 1f
    val voice = firstVoice
    // any voice of the device will do, not only Thorsten (18.11.2026: "ich habe eine Sprache installiert, das reicht mir
    // vollkommen aus")
    val voiceThere = Voices.ALL.filter { it.lang == Language.code }.any { runCatching { Voices.available(ctx, it) }.getOrDefault(false) } ||
        Voices.available(ctx, voice) || progress[voiceKey] == 1f
    var declined by remember { mutableStateOf(prefs.getStringSet("packages_declined", emptySet())?.toSet() ?: emptySet()) }
    fun load(key: String) {
        when {
            key != voiceKey -> ModelDownload.start(ctx, key)
            firstVoice.id == "piper" -> ModelDownload.startVoice(ctx)
            else -> ModelDownload.startKokoro(ctx, firstVoice)
        }
    }
    val packages = listOf(Triple(stringResource(R.string.first_packages_asr), asrKey, asrThere), Triple(stringResource(R.string.first_packages_voice), voiceKey, voiceThere))
    val missing = packages.filter { !it.third }
    // to ask for: missing, not refused, not loading (or failed) in this run
    // asked only while setting up a fresh install (18.11.2026: "das soll er eigentlich nur beim Einrichten anzeigen und
    // nicht dauerhaft darauf hinweisen"); later the packages are loaded under Sprache
    val toAsk = if (!fresh) emptyList() else missing.filter { it.second !in declined && progress[it.second] == null }
    val running = missing.filter { progress[it.second].let { p -> p != null && (p in 0f..1f || p == -1f) } }
    if (toAsk.isEmpty() && running.isEmpty() && note == null) return
    Section(stringResource(if (running.isNotEmpty()) R.string.first_packages_title else if (toAsk.isNotEmpty()) R.string.first_packages_ask_title else R.string.first_restore_done_title)) {
        note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary); Spacer(Modifier.height(8.dp)) }
        // not while packages load: starting again would break them off
        if (note != null && restored && running.isEmpty()) {
            androidx.compose.material3.Button(onClick = { restartMate(ctx) }) { Text(stringResource(R.string.transfer_restart)) }
            Spacer(Modifier.height(8.dp))
        }
        if (toAsk.isNotEmpty()) {
            Text(stringResource(R.string.first_packages_ask), style = MaterialTheme.typography.bodyMedium)
            toAsk.forEach { (label, _, _) -> Text("• $label", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp)) }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Button(onClick = { toAsk.forEach { load(it.second) } }) { Text(stringResource(R.string.first_packages_load)) }
                androidx.compose.material3.OutlinedButton(onClick = {
                    declined = declined + toAsk.map { it.second }
                    prefs.edit().putStringSet("packages_declined", declined).apply()
                }) { Text(stringResource(R.string.first_packages_skip)) }
            }
        }
        running.forEach { (label, key, _) ->
            val p = progress[key]
            Spacer(Modifier.height(10.dp))
            Text(label + " – " + when { p == -1f -> ModelDownload.failure(ctx, key); p != null -> "${(p * 100).toInt()} %"; else -> stringResource(R.string.first_packages_waiting) },
                style = MaterialTheme.typography.bodyLarge)
            if (p != null && p >= 0f) androidx.compose.material3.LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            if (p == -1f) androidx.compose.material3.TextButton(onClick = { load(key) }) { Text(stringResource(R.string.first_packages_retry)) }
        }
        if (toAsk.isEmpty() && running.isEmpty()) androidx.compose.material3.TextButton(onClick = { note = null }) { Text(stringResource(R.string.first_packages_ok)) }
    }
}
