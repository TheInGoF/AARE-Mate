// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.phone

import android.content.Context
import android.net.Uri
import app.idmate.mate.core.MovedComponents
import app.idmate.mate.core.PendingPreferences
import app.idmate.mate.core.StagedFiles
import app.idmate.mate.core.Storage
import app.idmate.mate.phone.TransferArchive.Companion.invalid
import java.io.ByteArrayOutputStream
import app.idmate.mate.core.TokenVault
import app.idmate.mate.speech.Voices
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import net.prototux.aare.R
import org.json.JSONArray
import org.json.JSONObject

/**
 * Mate's settings into one file and back (17.11.2026: "Kannst du die alten App-Einstellungen portieren?" - the first
 * release is signed with a new key, so Mate is installed afresh and its data would be gone). A ZIP with the app's
 * preferences as JSON (each value with its type), the files that belong to the driver (places, the car's certificates)
 * and the secrets kept in the Keystore - in plain text, because the key belongs to the old installation: the phone app
 * says so and asks to delete the file after the import. Caches and logs stay out. Offline regions and own voices are optional.
 */
internal object MateTransfer {
    /** Preferences not taken: the web view's and the map library's own, the day's TomTom count, a trip in progress. */
    private val SKIP_PREFS = setOf("AwOriginVisitLoggerPrefs", "MapboxSharedPreferences", "WebViewChromiumPrefs", "tomtom_budget", "navi_resume", "storage",
        app.idmate.mate.link.send.SendConfig.PREFS, app.idmate.mate.link.obd.ObdModule.PREFS)
    /** Preference keys bound to this device: asked permissions, root granted here (not true on a new device). */
    private val SKIP_KEYS = setOf("requested_permissions", "root_audio")
    /** Files and folders taken from the app's files directory. */
    private val FILES = listOf("places.json", "certs")
    /** Secrets of TokenVault, by name. */
    private val SECRETS = listOf("map_token")
    /** The offline region packages (optional, large). */
    private const val MAPS = Storage.MAPS

    /** Voices on the device that are not offered for download (their files exist only here). */
    private fun ownVoices(c: Context) = Voices.ALL.filter { it.repo == null && Voices.available(c, it) }
        .map { it to Voices.dir(c, it) }

    private fun backupFiles(root: File) = root.walkTopDown().onFail { _, e -> throw e }
        .filter { it.isFile && !it.name.startsWith(".mate-") && !it.name.endsWith(".part") }

    /** Bytes the offline maps take now. */
    fun mapsBytes(context: Context): Long = Storage.dir(context, MAPS).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Bytes the own voices (Kokoro, not downloadable) take now. */
    fun voicesBytes(context: Context): Long = ownVoices(context).sumOf { (_, d) -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    /**
     * [withVoices]: the own Kokoro voices too (17.11.2026: "alle Kokoro-Stimmen standardmäßig raus ... spart Platz und
     * für das Tablet hier leider nicht zu gebrauchen") - off unless ticked.
     */
    fun export(context: Context, to: Uri, withMaps: Boolean = false, progress: (Long) -> Unit = {}, withVoices: Boolean = false): Int {
        val app = context.applicationContext
        var count = 0
        app.contentResolver.openOutputStream(to)!!.use { os -> ZipOutputStream(os).use { zip ->
            val archive = TransferArchive()
            zip.putNextEntry(ZipEntry(TransferArchive.START))
            zip.closeEntry()
            val prefsDir = File(app.applicationInfo.dataDir, "shared_prefs")
            val prefs = JSONObject()
            prefsDir.listFiles().orEmpty().filter { it.name.endsWith(".xml") }.map { it.name.removeSuffix(".xml") }
                .filter { it !in SKIP_PREFS }.forEach { name ->
                    val o = JSONObject()
                    app.getSharedPreferences(name, Context.MODE_PRIVATE).all.forEach { (k, v) ->
                        // the encrypted secrets are carried in plain text below
                        if (k.endsWith("_enc") || k in SKIP_KEYS) return@forEach
                        o.put(k, when (v) {
                            is Boolean -> JSONObject().put("t", "b").put("v", v)
                            is Int -> JSONObject().put("t", "i").put("v", v)
                            is Long -> JSONObject().put("t", "l").put("v", v)
                            is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
                            is String -> JSONObject().put("t", "s").put("v", v)
                            is Set<*> -> JSONObject().put("t", "set").put("v", JSONArray(v.map { it.toString() }))
                            else -> return@forEach
                        }); count++
                    }
                    prefs.put(name, o)
                }
            archive.write(zip, "prefs.json", prefs)
            // the voices that cannot be downloaded again (converted at the build PC): only when wanted
            val own = if (withVoices) ownVoices(app) else emptyList()
            own.forEach { (v, dir) -> backupFiles(dir).forEach { file ->
                zip.setLevel(0)
                archive.write(zip, "voices/${v.id}/" + file.relativeTo(dir).path, file)
                count++
            } }
            // and their pronunciation rules: they lay in the Piper voice's folder and were lost with a new install
            // (17.11.2026 - the voices came over, but none could speak)
            if (own.isNotEmpty()) Voices.espeak(app).takeIf { it.isDirectory }?.let { es ->
                backupFiles(es).forEach { file ->
                    zip.setLevel(0)
                    archive.write(zip, "voices/espeak-ng-data/" + file.relativeTo(es).path, file)
                    count++
                }
            }
            zip.setLevel(java.util.zip.Deflater.DEFAULT_COMPRESSION)
            val secrets = JSONObject()
            SECRETS.forEach { n -> TokenVault(app, n).read().takeIf { it.isNotEmpty() }?.let { secrets.put(n, it); count++ } }
            archive.write(zip, "secrets.json", secrets)
            val files = app.filesDir
            var done = 0L
            // the maps may lie on a memory card (Storage, L-080): in the file always as files/regionen/…
            val maps = Storage.dir(app, MAPS)
            (FILES.map { File(files, it) } + if (withMaps) listOf(maps) else emptyList()).filter { it.exists() }.forEach { f ->
                backupFiles(f).forEach { file ->
                    val isMap = f == maps
                    // the map packages are compressed already: stored as they are (level 0), much faster
                    zip.setLevel(if (isMap) 0 else java.util.zip.Deflater.DEFAULT_COMPRESSION)
                    val rel = if (isMap) "$MAPS/" + file.relativeTo(maps).path else file.relativeTo(files).path
                    archive.write(zip, "files/$rel", file) { n -> done += n; progress(done) }
                    count++
                }
            }
            if (count == 0) invalid()
            archive.finish(zip)
        } }
        return count
    }

    /** Read preferences, files and secrets without changing the live installation. Large maps
     * go straight to temporary files on the selected volume. Publish only after the final check. */
    fun import(context: Context, from: Uri, progress: (Long) -> Unit = {}, item: (String) -> Unit = {}): Int {
        val app = context.applicationContext
        return try {
            StagedFiles().use { batch ->
                val archive = TransferArchive()
                val staged = linkedMapOf<String, File>()
                val changes = PendingPreferences()
                val secrets = mutableListOf<TokenVault>()
                var count = 0
                var done = 0L
                var first = true
                var modern = false
                var manifest: JSONObject? = null
                var lastItem = ""
                val input = BackupInput(app.contentResolver.openInputStream(from) ?: invalid())
                ZipInputStream(input).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val name = entry.name
                        if (manifest != null) invalid()
                        val atStart = first
                        first = false
                        if (name == TransferArchive.START) {
                            if (!atStart || zip.read() != -1) invalid()
                            modern = true
                            continue
                        }
                        if (name == TransferArchive.END) {
                            manifest = JSONObject(String(zip.readBytes()))
                            continue
                        }
                        if (entry.isDirectory) continue
                        val what = itemName(app, name)
                        if (what != lastItem) { lastItem = what; item(what) }
                        if (name == "prefs.json" || name == "secrets.json") {
                            val bytes = ByteArrayOutputStream()
                            archive.copy(name, zip, bytes)
                            val json = JSONObject(bytes.toString("UTF-8"))
                            if (name == "prefs.json") {
                                count += preparePreferences(app, json, changes)
                            } else {
                                for (key in SECRETS) if (json.has(key)) {
                                    val vault = TokenVault(app, key)
                                    vault.prepare(changes, json.getString(key))
                                    secrets += vault
                                    count++
                                }
                            }
                            continue
                        }
                        val target = destination(app, name)
                        if (target == null) {
                            // Include even a voice from an older release in the integrity check.
                            archive.copy(name, zip, discard)
                            continue
                        }
                        val file = batch.stage(target)
                        file.outputStream().use { out ->
                            archive.copy(name, zip, out) { n -> done += n; progress(done) }
                            out.fd.sync()
                        }
                        staged[name] = file
                        count++
                    }
                    input.verifyEnd()
                }
                archive.verify(modern, manifest, staged)
                if (count == 0) invalid()
                batch.publish { changes.commit() }
                secrets.forEach { it.invalidate() }
                count
            }
        } catch (_: java.util.zip.ZipException) {
            invalid()
        } catch (_: java.io.EOFException) {
            invalid()
        } catch (_: org.json.JSONException) {
            invalid()
        }
    }

    private val discard = object : java.io.OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }

    private fun itemName(app: Context, name: String): String = when {
        name.startsWith("files/$MAPS/") -> app.getString(R.string.transfer_item_map, name.substringAfterLast('/'))
        name.startsWith("voices/espeak-ng-data/") -> app.getString(R.string.transfer_item_rules)
        name.startsWith("voices/") -> {
            val id = name.removePrefix("voices/").substringBefore('/')
            app.getString(R.string.transfer_item_voice, Voices.byId(id)?.name ?: id)
        }
        name == "prefs.json" -> app.getString(R.string.transfer_item_settings)
        else -> name.substringAfterLast('/')
    }

    private fun destination(app: Context, name: String): File? {
        if (name.split('/').any { it.isBlank() || it == "." || it == ".." }) invalid()
        return when {
            name.startsWith("files/$MAPS/") -> {
                if (name.endsWith(".part")) return null
                File(Storage.dir(app, MAPS), name.removePrefix("files/$MAPS/"))
            }
            name.startsWith("voices/") -> {
                val rest = name.removePrefix("voices/")
                val id = rest.substringBefore('/')
                if ('/' !in rest) invalid()
                val dir = if (id == "espeak-ng-data") Voices.espeakShared(app)
                    else Voices.byId(id)?.let { Voices.dir(app, it) } ?: return null
                File(dir, rest.substringAfter('/'))
            }
            name == "files/places.json" || name.startsWith("files/certs/") ->
                File(app.filesDir, name.removePrefix("files/"))
            else -> null
        }
    }

    private fun preparePreferences(app: Context, all: JSONObject, changes: PendingPreferences): Int {
        var count = 0
        for (name in all.keys()) {
            if (name in SKIP_PREFS) continue
            val obj = all.getJSONObject(name)
            val prefs = app.getSharedPreferences(name, Context.MODE_PRIVATE)
            for (key in obj.keys()) {
                if (key in SKIP_KEYS || key.endsWith("_enc")) continue
                val v = obj.getJSONObject(key)
                // Backups before 2.5.38 hold the old component names (System L-126).
                val value: Any = when (v.getString("t")) {
                    "b" -> v.getBoolean("v")
                    "i" -> v.getInt("v")
                    "l" -> v.getLong("v")
                    "f" -> v.getDouble("v").toFloat()
                    "s" -> MovedComponents.rewrite(v.getString("v"))
                    "set" -> v.getJSONArray("v").let { a -> (0 until a.length()).map { MovedComponents.rewrite(a.getString(it)) }.toSet() }
                    else -> invalid()
                }
                changes.put(prefs, MovedComponents.rewrite(key), value)
                count++
            }
        }
        return count
    }
}
