// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.ui

import androidx.compose.ui.platform.LocalResources
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.idmate.mate.core.startSafely
import app.idmate.mate.speech.GoogleAsr
import app.idmate.mate.speech.LocalAsr
import app.idmate.mate.speech.LocalTts
import app.idmate.mate.speech.ModelDownload
import app.idmate.mate.speech.SpeechBench
import app.idmate.mate.speech.Voices
import kotlinx.coroutines.launch
import net.prototux.aare.R
import net.prototux.aare.Settings

// Tablet app: the voices and the speech recognition.

/**
 * The voice messages are read with: the voices the system's speech engine has for this language, best first.
 * Some are computed on the device, some by the engine's server (those need the internet). A tap on "Probe" lets
 * one be heard here on the device.
 */
@Composable
internal fun VoiceCard(settings: Settings) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    PiperChoice(settings)
    var voices by remember { mutableStateOf<List<android.speech.tts.Voice>>(emptyList()) }
    var chosen by remember { mutableStateOf(settings.ttsVoice) }
    val engine = remember { arrayOfNulls<android.speech.tts.TextToSpeech>(1) }
    DisposableEffect(Unit) {
        var t: android.speech.tts.TextToSpeech? = null
        t = android.speech.tts.TextToSpeech(ctx) { status ->
            if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                val lang = java.util.Locale.getDefault().language
                voices = runCatching {
                    t!!.voices.orEmpty().filter { it.locale.language == lang && "notInstalled" !in it.features.orEmpty() }
                        .sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.isNetworkConnectionRequired }.thenBy { it.name })
                }.getOrDefault(emptyList())
            }
        }
        engine[0] = t
        onDispose { runCatching { t.shutdown() } }
    }
    var chosenLocal by remember { mutableStateOf(settings.ttsVoiceLocal) }
    @Composable
    fun list(title: String, all: List<android.speech.tts.Voice>, picked: String?, pick: (String?) -> Unit) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 14.dp))
        Row(Modifier.fillMaxWidth().clickable { pick(null) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.RadioButton(selected = picked == null, onClick = { pick(null) })
            Text(stringResource(R.string.voice_default), style = MaterialTheme.typography.bodyLarge)
        }
        all.forEach { v ->
            Row(Modifier.fillMaxWidth().clickable { pick(v.name) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(selected = picked == v.name, onClick = { pick(v.name) })
                Column(Modifier.weight(1f)) {
                    // the same number in both lists: a voice keeps its name
                    Text(stringResource(R.string.voice_number, voices.indexOf(v) + 1), style = MaterialTheme.typography.bodyLarge)
                    val where = stringResource(if (v.isNetworkConnectionRequired) R.string.voice_needs_internet else R.string.voice_on_device)
                    Text("$where · ${v.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.material3.TextButton(onClick = {
                    engine[0]?.let { t ->
                        runCatching { t.voice = v }
                        t.speak(resources.getString(R.string.voice_sample), android.speech.tts.TextToSpeech.QUEUE_FLUSH, android.os.Bundle(), "probe")
                    }
                }) { Text(stringResource(R.string.voice_try)) }
            }
        }
    }
    Section(stringResource(R.string.voice_title)) {
        Text(stringResource(R.string.voice_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        list(stringResource(R.string.voice_online), voices, chosen) { chosen = it; settings.ttsVoice = it }
        list(stringResource(R.string.voice_offline), voices.filter { !it.isNetworkConnectionRequired }, chosenLocal) { chosenLocal = it; settings.ttsVoiceLocal = it }
    }
}
/** Speech recognition on the device (O56): which Whisper sizes are there, how fast they are here, and a try with your own voice. */
@Composable
internal fun SpeechCard() {
    val ctx = LocalContext.current
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    // read again whenever a download moves on or ends
    val sizes = remember(ModelDownload.progress.values.toList()) { LocalAsr.installed(ctx) }
    var busy by remember { mutableStateOf<String?>(null) }
    var rows by remember { mutableStateOf<List<SpeechBench.Row>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SpeechEngine()
        Section(stringResource(R.string.speech_section_models)) {
            Text(if (sizes.isEmpty()) stringResource(R.string.speech_no_models) else stringResource(R.string.speech_models, sizes.joinToString(", ") { "Whisper $it" }),
                style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.speech_models_where), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // the storage place is shared with the offline maps and chosen there (N-039)
            Text(stringResource(R.string.speech_models_storage), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // load a model here instead of copying it over (O56); the language's alternatives side by side, one chosen
            val offered = ModelDownload.OFFERED
            var chosen by remember(sizes) { mutableStateOf(LocalAsr.chosen(ctx)) }
            if (offered.size > 1) Text(stringResource(R.string.speech_model_choose), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            offered.forEach { (size, mb) ->
                val p = ModelDownload.progress[size]
                val there = (p == 1f) || size in LocalAsr.installed(ctx)
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (offered.size > 1) androidx.compose.material3.RadioButton(chosen == size,
                        { if (there) { net.prototux.aare.Settings(ctx).asrModel = size; chosen = size } }, enabled = there)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.speech_model_row, size, mb), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(if (size.endsWith(".en")) R.string.speech_model_english_only else R.string.speech_model_multilingual),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (!there && p == -1f) ModelDownload.failure(ctx, size) else stringResource(when { there -> R.string.speech_model_there
                            p != null -> R.string.speech_model_loading; else -> R.string.speech_model_absent }),
                            style = MaterialTheme.typography.bodySmall, color = if (p == -1f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        if (p != null && p in 0f..0.999f) androidx.compose.material3.LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                    if (!there && (p == null || p == -1f)) androidx.compose.material3.OutlinedButton(onClick = { ModelDownload.start(ctx, size) }) {
                        Text(stringResource(R.string.speech_model_load))
                    }
                }
            }
        }
        // 18.11.2026: Mate's recognition offered to the system - chosen there as the voice input
        Section(stringResource(R.string.speech_system_title)) {
            Text(stringResource(R.string.speech_system_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.FilledTonalButton(onClick = {
                ctx.startSafely(Intent(AndroidSettings.ACTION_VOICE_INPUT_SETTINGS), Intent(AndroidSettings.ACTION_SETTINGS))
            }) { Text(stringResource(R.string.speech_system_open)) }
        }
        Section(stringResource(R.string.speech_section_bench)) {
            Text(stringResource(R.string.speech_bench_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            val b = busy
            if (b != null) {
                Text(b, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
            } else androidx.compose.material3.Button(enabled = sizes.isNotEmpty(), onClick = {
                busy = ""; failed = false
                Thread {
                    val r = runCatching { SpeechBench.run(ctx.applicationContext) { p -> main.post { busy = p } } }
                    main.post { busy = null; r.onSuccess { rows = it }.onFailure { failed = true; android.util.Log.w("MateAsr", "bench failed", it) } }
                }.start()
            }) { Text(stringResource(R.string.speech_bench_start)) }
            if (failed) Text(stringResource(R.string.speech_bench_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            rows.groupBy { it.size to it.threads }.forEach { (key, list) ->
                Spacer(Modifier.height(10.dp))
                val avg = list.sumOf { it.ms } / 1000.0 / list.sumOf { it.seconds }
                Text(stringResource(R.string.speech_bench_row, key.first, key.second, "%.2f".format(avg), "%.1f".format(list.first().loadMs / 1000.0)),
                    style = MaterialTheme.typography.bodyLarge)
                list.forEach { r ->
                    Text("„${r.text}“  (${"%.1f".format(r.ms / 1000.0)} s)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (sizes.isNotEmpty()) SpeechTry(sizes)
    }
}
/** Whisper or Android's own recognition (Q-064), and a try of Android's with your own voice. */
@Composable
private fun SpeechEngine() {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val settings = remember { Settings(ctx) }
    val usable = remember { GoogleAsr.usable(ctx) }
    val label = remember { GoogleAsr.label(ctx) }
    var engine by remember { mutableStateOf(settings.asrEngine) }
    var state by remember { mutableStateOf<String?>(null) }
    var heard by remember { mutableStateOf<String?>(null) }
    fun go() {
        state = resources.getString(R.string.speech_try_listening); heard = null
        Thread {
            val r = runCatching {
                // Android's recognizer listens itself and ends at the pause; the time is from the end of speaking
                var end = 0L
                val said = GoogleAsr.Live(ctx.applicationContext).run({
                    end = android.os.SystemClock.elapsedRealtime(); main.post { state = resources.getString(R.string.speech_try_thinking) }
                }) ?: error("system recognition failed")
                val s = if (end > 0) (android.os.SystemClock.elapsedRealtime() - end) / 1000.0 else 0.0
                if (said.isEmpty()) resources.getString(R.string.speech_engine_nothing) else "„${said.first()}“  (${"%.1f".format(s)} s)"
            }
            main.post { state = null; heard = r.getOrElse { resources.getString(R.string.speech_bench_failed) } }
        }.start()
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) go() }
    Section(stringResource(R.string.speech_engine_title)) {
        listOf(GoogleAsr.WHISPER to R.string.speech_engine_whisper, GoogleAsr.SYSTEM to R.string.speech_engine_system).forEach { (key, text) ->
            val enabled = key == GoogleAsr.WHISPER || usable
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(engine == key, { settings.asrEngine = key; engine = key }, enabled = enabled)
                Text(stringResource(text), style = MaterialTheme.typography.bodyLarge,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(if (usable && label != null) stringResource(R.string.speech_engine_found, label) else stringResource(R.string.speech_engine_missing),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.speech_engine_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (usable) {
            Spacer(Modifier.height(8.dp))
            val s = state
            if (s != null) {
                Text(s, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
            } else androidx.compose.material3.OutlinedButton(onClick = {
                if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) go()
                else mic.launch(android.Manifest.permission.RECORD_AUDIO)
            }) { Text(stringResource(R.string.speech_engine_try)) }
            heard?.let { Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp)) }
        }
    }
}
/** Five seconds from the tablet's microphone, 16 kHz mono. */
@android.annotation.SuppressLint("MissingPermission")
private fun recordFive(): ShortArray {
    val rate = 16000
    val min = android.media.AudioRecord.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
    val rec = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
        android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate))
    val pcm = ShortArray(rate * 5)
    try {
        rec.startRecording()
        var got = 0
        while (got < pcm.size) { val n = rec.read(pcm, got, pcm.size - got); if (n <= 0) error("mic $n"); got += n }
    } finally { rec.release() }
    return pcm
}
/** Five seconds of your own voice, recognized with the chosen size. */
@Composable
private fun SpeechTry(sizes: List<String>) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var size by remember { mutableStateOf(sizes.first()) }
    var state by remember { mutableStateOf<String?>(null) }
    var heard by remember { mutableStateOf<String?>(null) }
    fun go() {
        state = resources.getString(R.string.speech_try_listening); heard = null
        Thread {
            val r = runCatching {
                val rate = 16000
                val pcm = recordFive()
                main.post { state = resources.getString(R.string.speech_try_thinking) }
                val asr = LocalAsr.load(ctx, size, 4)
                try {
                    val t = android.os.SystemClock.elapsedRealtime()
                    val text = LocalAsr.recognize(asr, FloatArray(pcm.size) { pcm[it] / 32768f }, rate)
                    "„$text“  (${"%.1f".format((android.os.SystemClock.elapsedRealtime() - t) / 1000.0)} s)"
                } finally { asr.release() }
            }
            main.post { state = null; heard = r.getOrElse { resources.getString(R.string.speech_bench_failed) } }
        }.start()
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) go() }
    Section(stringResource(R.string.speech_section_try)) {
        if (sizes.size > 1) Choices(stringResource(R.string.speech_try_size), sizes.map { it to it }, size) { size = it }
        Spacer(Modifier.height(8.dp))
        val s = state
        if (s != null) {
            Text(s, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
            androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
        } else androidx.compose.material3.Button(onClick = {
            if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) go()
            else mic.launch(android.Manifest.permission.RECORD_AUDIO)
        }) { Text(stringResource(R.string.speech_try_start)) }
        heard?.let { Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp)) }
    }
}
/**
 * The voice Mate reads with (O110, O224): the system's, or one computed on the device - Thorsten (Piper) or the German
 * Kokoro voices. Each can be loaded here, heard and chosen.
 */
@Composable
private fun PiperChoice(settings: Settings) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    var engine by remember { mutableStateOf(settings.ttsEngine) }
    // bumped after a delete, so the voices are looked up on the device again
    var deleted by remember { mutableStateOf(0) }
    val voices = Voices.offered(ctx)
    Section(stringResource(R.string.voice_engine_section)) {
        Text(stringResource(R.string.voice_engine_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // the chosen voice for every app (ABRP, Google Maps ...): Mate as the tablet's preferred speech engine
        Text(stringResource(R.string.voice_all_apps_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp))
        androidx.compose.material3.OutlinedButton(modifier = Modifier.padding(top = 4.dp), onClick = {
            ctx.startSafely(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }) { Text(stringResource(R.string.voice_all_apps_open)) }
        // the chosen voice is not on the device (I-068: gone with a new install, the setting still naming it): said
        // plainly, since Mate and every app using Mate's engine fall silent or back to the phone's voice until it is loaded
        val missing = Voices.byId(engine)?.takeIf { v ->
            ModelDownload.progress[v.id].let { it == null || it !in 0f..0.999f } &&
                !Voices.available(ctx, v)
        }
        if (missing != null) Text(stringResource(R.string.voice_chosen_missing, missing.name), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        // the system's voice
        Row(Modifier.fillMaxWidth().padding(top = 6.dp).clickable { engine = "system"; settings.ttsEngine = "system" }, verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.RadioButton(engine == "system", { engine = "system"; settings.ttsEngine = "system" })
            Text(stringResource(R.string.voice_engine_system), style = MaterialTheme.typography.bodyLarge)
        }
        voices.forEach { v ->
            val loading = ModelDownload.progress[v.id]
            val there = remember(loading, deleted) { Voices.available(ctx, v) }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(engine == v.id, { if (there) { engine = v.id; settings.ttsEngine = v.id } }, enabled = there)
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                    Text(v.name, style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(if (v.female) R.string.voice_female else R.string.voice_male) + " · " +
                        (if (v.kind == Voices.Kind.KOKORO) "Kokoro" else "Piper") + " · ${v.sizeMb} MB",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!there && loading == -1f) Text(ModelDownload.failure(ctx, v.id), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
                when {
                    loading != null && loading in 0f..0.999f -> androidx.compose.material3.CircularProgressIndicator(progress = { loading }, modifier = Modifier.size(28.dp))
                    !there -> androidx.compose.material3.OutlinedButton(onClick = {
                        if (v.id == "piper") ModelDownload.startVoice(ctx)
                        else ModelDownload.startKokoro(ctx, v)
                    }) { Text(stringResource(if (loading == -1f) R.string.voice_engine_retry else R.string.voice_engine_load)) }
                    else -> Row {
                        androidx.compose.material3.TextButton(onClick = {
                            // heard in this voice; the chosen one stays as it is
                            LocalTts.sample(ctx, resources.getString(R.string.voice_engine_sample, v.name), v)
                        }) { Text(stringResource(R.string.voice_engine_try)) }
                        // frees its space; one that cannot be downloaded again only from a saved settings file
                        androidx.compose.material3.TextButton(onClick = {
                            Voices.delete(ctx, v); engine = settings.ttsEngine
                            ModelDownload.progress.remove(v.id); deleted++
                        }) { Text(stringResource(R.string.voice_engine_delete)) }
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(16.dp))
}
