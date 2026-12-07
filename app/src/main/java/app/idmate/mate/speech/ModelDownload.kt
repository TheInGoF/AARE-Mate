// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.speech

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import app.idmate.mate.core.Storage
import app.idmate.mate.language.Language
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Loads the speech packages into the app's folder: Whisper models (O56) and voices (O110, O224), file by file from
 * their public repositories - no archive to unpack. A file is written under a temporary name first and the
 * pronunciation rules into a temporary folder, so a broken download never looks like a package (I-187).
 */
object ModelDownload {
    /**
     * Whisper sizes offered for the device language, with their download size in MB (Language.speech; 18.11.2026: "das
     * große Whisper-Modell mit 160 MB funktioniert ganz gut, das nehmen wir als Standard"); small is too slow on the S6 Lite.
     */
    val OFFERED: Map<String, Int> get() = Language.speech().whisper

    /** key (Whisper size or voice id) -> progress 0..1 while loading, -1 after a failure. */
    val progress = mutableStateMapOf<String, Float>()

    /** key -> MB still to free, when the last attempt stopped for lack of space (I-187). */
    val short = mutableStateMapOf<String, Long>()

    /** Key of the Piper voice Thorsten in [progress]; the other voices go by their id. */
    const val VOICE = "piper"
    private const val VOICE_REPO = "csukuangfj/vits-piper-de_DE-thorsten-medium"
    private const val RULES = "espeak-ng-data/"
    private const val MB = 1024L * 1024L
    /** Room left over after a download, for the app's own files. */
    private const val SPARE = 20 * MB

    /** Where the files come from; a local server in tests. */
    internal var host = "https://huggingface.co"
    /** Free space in a folder; replaced in tests. */
    internal var free: (File) -> Long = { it.usableSpace }

    /** Loads a Whisper model: the three files of the sherpa-onnx conversion. */
    fun start(context: Context, size: String) = run(context, size) { app ->
        val repo = "csukuangfj/sherpa-onnx-whisper-$size"
        val dir = LocalAsr.dir(app, size)
        Plan(listing(repo).items(repo, listOf("$size-encoder.int8.onnx", "$size-decoder.int8.onnx", "$size-tokens.txt"), dir))
    }

    /**
     * Loads a voice from its repository (Kokoro: model, voice pack, tokens; Piper: model and tokens) and the shared
     * pronunciation rules unless the device has them complete.
     */
    fun startKokoro(context: Context, v: Voices.Voice) {
        val repo = v.repo ?: return
        run(context, v.id) { app ->
            val names = if (v.kind == Voices.Kind.PIPER) listOf(v.model, v.tokens) else listOf(v.model, v.voices, v.tokens)
            Plan(listing(repo).items(repo, names, Voices.dir(app, v)), rules(app))
        }
    }

    /** Loads the Piper voice Thorsten (O110): model, tokens and the pronunciation rules - some 360 files, 77 MB. */
    fun startVoice(context: Context) = run(context, VOICE) { app ->
        val files = listing(VOICE_REPO, recursive = true)
        val own = files.filter { (p, _) -> p.endsWith(".onnx") || p == "tokens.txt" }.map { it.first }
        Plan(files.items(VOICE_REPO, own, LocalTts.dir(app)), rules(app, files))
    }

    /** The failure line for [key] in the phone app: lack of space with the MB to free, else the general one. */
    fun failure(context: Context, key: String): String = short[key]
        ?.let { context.getString(net.prototux.aare.R.string.speech_no_space, it) }
        ?: context.getString(net.prototux.aare.R.string.speech_model_failed)

    private class Item(val url: String, val target: File, val size: Long)

    /** One download: its own files, then [rules] (into the temporary folder, moved in place once all are there). */
    private class Plan(val files: List<Item>, val rules: List<Item> = emptyList())

    private fun run(context: Context, key: String, plan: (Context) -> Plan) {
        if (progress[key]?.let { it in 0f..0.999f } == true) return
        progress[key] = 0f
        short.remove(key)
        val app = context.applicationContext
        Thread {
            runCatching {
                val p = plan(app)
                val total = (p.files + p.rules).sumOf { it.size }
                val dir = Storage.dir(app, Storage.SPEECH).apply { mkdirs() }
                val missing = total + SPARE - free(dir)
                if (missing > 0) { short[key] = (missing + MB - 1) / MB; throw IOException("no space for $key: ${missing / MB} MB short") }
                var done = 0L
                val count = { n: Long -> done += n; progress[key] = (done.toFloat() / total.coerceAtLeast(1L)).coerceAtMost(0.999f) }
                p.files.forEach { fetch(it, count) }
                if (p.rules.isNotEmpty()) placeRules(app, p.rules, count)
                progress[key] = 1f
            }.onFailure {
                android.util.Log.w("MateSpeech", "$key download failed", it)
                progress[key] = -1f
            }
        }.start()
    }

    /** The pronunciation rules to load, none when the device has them complete. */
    private fun rules(app: Context, listed: List<Pair<String, Long>>? = null): List<Item> {
        if (Voices.espeakComplete(Voices.espeak(app))) return emptyList()
        val staging = staging(app)
        return (listed ?: listing(VOICE_REPO, recursive = true)).filter { it.first.startsWith(RULES) }
            .map { (p, n) -> Item(url(VOICE_REPO, p), File(staging, p.removePrefix(RULES)), n) }
    }

    private fun staging(app: Context) = File(Voices.espeakShared(app).path + ".part")

    /** Two voices loading at once must not write the same files: one loads, the other finds them complete. */
    private val rulesLock = Any()

    private fun placeRules(app: Context, rules: List<Item>, count: (Long) -> Unit) = synchronized(rulesLock) {
        if (Voices.espeakComplete(Voices.espeak(app))) { count(rules.sumOf { it.size }); return@synchronized }
        val staging = staging(app).apply { deleteRecursively() }
        try {
            rules.forEach { fetch(it, count) }
            val into = Voices.espeakShared(app).apply { deleteRecursively() }
            // a folder broken off before I-187 in Thorsten's folder: never used again, its space goes
            File(LocalTts.dir(app), RULES.trimEnd('/')).takeIf { it.isDirectory && !Voices.espeakComplete(it) }?.deleteRecursively()
            check(staging.renameTo(into)) { "rename ${staging.name}" }
        } catch (e: Throwable) {
            staging.deleteRecursively()
            throw e
        }
    }

    /** Loads one file under a temporary name; a broken one leaves nothing behind (I-187: up to 160 MB stayed). */
    private fun fetch(item: Item, count: (Long) -> Unit) {
        item.target.parentFile?.mkdirs()
        val part = File(item.target.path + ".part")
        try {
            val c = open(item.url)
            var got = 0L
            c.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        count(n.toLong())
                    }
                }
            }
            // a body broken off can end without an error: then it is not the file
            val length = c.contentLengthLong
            if (length >= 0 && got != length) throw IOException("${item.target.name}: $got of $length bytes")
            check(part.renameTo(item.target)) { "rename ${item.target.name}" }
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    /** The repository's files with their sizes: one request instead of one per file. */
    private fun listing(repo: String, recursive: Boolean = false): List<Pair<String, Long>> {
        val text = open("$host/api/models/$repo/tree/main" + if (recursive) "?recursive=true" else "")
            .inputStream.bufferedReader().use { it.readText() }
        val a = org.json.JSONArray(text)
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("type") == "file" }
            .map { it.getString("path") to it.optLong("size") }
    }

    private fun List<Pair<String, Long>>.items(repo: String, names: List<String>, dir: File): List<Item> {
        val sizes = toMap()
        return names.map { Item(url(repo, it), File(dir, it), sizes[it] ?: throw IOException("$it missing in $repo")) }
    }

    private fun url(repo: String, path: String) = "$host/$repo/resolve/main/$path"

    /** Every request with time limits: without them a network lost mid-request left the download at 0 % for good. */
    private fun open(u: String) = (URL(u).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = true
        connectTimeout = 15_000
        readTimeout = 30_000
    }
}
