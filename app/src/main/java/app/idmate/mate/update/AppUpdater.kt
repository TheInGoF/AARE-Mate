// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.update

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import net.prototux.aare.BuildConfig
import net.prototux.aare.DiagLog
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * System L-144: Mate updates itself from the car's settings (06.12.2026: "wenn ich da einfach sagen kann, ich möchte die
 * App aktualisieren. Dass ich nicht jedes Mal das über Android machen muss"). Looks for the newest release, downloads its
 * APK and installs it without anybody touching the tablet. The work runs here, not in the screen: leaving the settings
 * page does not stop a download.
 */
object AppUpdater {
    /** Where the update stands; the row in the car's settings draws it. */
    sealed interface State {
        data object Idle : State
        data object Checking : State
        /** Nothing newer than the installed version; [latest] is what the releases offer. */
        data class Current(val latest: String) : State
        data class Available(val release: AppRelease) : State
        data class Downloading(val release: AppRelease, val percent: Int) : State
        data class Installing(val release: AppRelease) : State
        /** Android wants the installation confirmed on the tablet's own screen. */
        data class Confirm(val release: AppRelease) : State
        /** [step] failed with [detail]; [release] is the one that can be tried again, when there is one. */
        data class Failed(val step: Step, val detail: String, val release: AppRelease?) : State
    }
    enum class Step { CHECK, DOWNLOAD, INSTALL }

    private const val AREA = "APP"
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean(false)

    /** The installed version, as the build names it. */
    val installed: String get() = BuildConfig.VERSION_NAME

    // a client of its own: the one of the map server carries Mate's map token and its traffic budget, neither belongs here
    private val ownHttp by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    /** System L-147: the tests' client with fixed answers (null: Mate's own). */
    @androidx.annotation.VisibleForTesting
    internal var testHttp: OkHttpClient? = null
    private val http: OkHttpClient get() = testHttp ?: ownHttp

    /** System L-147: each test starts with nothing asked and nothing on its way. */
    @androidx.annotation.VisibleForTesting
    internal fun reset() { _state.value = State.Idle; busy.set(false) }

    /**
     * System L-147 V4: a newer version found earlier, kept on the device - the dot on the settings' tile and the row at
     * the top come again after a restart, not only after the next day's look. Only while nothing else is shown.
     */
    fun restore(context: Context) {
        if (_state.value != State.Idle) return
        val p = prefs(context)
        val v = p.getString("available", null) ?: return
        val release = AppRelease(v, p.getString("available_url", null) ?: return, p.getLong("available_size", 0L))
        if (AppReleases.isNewer(release.version, installed)) _state.value = State.Available(release)
        else p.edit().remove("available").apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("mate_update", Context.MODE_PRIVATE)

    /**
     * Asks the releases for the newest version. [quiet] (System L-147 V4, the daily look of its own): a failure is only
     * logged - nobody asked, so no error stands in the settings. True when the look started.
     */
    fun check(context: Context, quiet: Boolean = false): Boolean {
        val app = context.applicationContext
        if (!busy.compareAndSet(false, true)) return false
        val before = _state.value
        // The installer can still be waiting for Android's answer after the download worker returned.
        if (before is State.Installing || (quiet && before is State.Confirm)) {
            busy.set(false)
            return false
        }
        _state.value = State.Checking
        scope.launch {
            try {
                clean(app)
                val req = Request.Builder().url(AppReleases.LATEST).header("Accept", "application/vnd.github+json").build()
                val text = http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    r.body.string()
                }
                val release = AppReleases.parse(text) ?: throw IOException("no version with an APK in the answer")
                val newer = AppReleases.isNewer(release.version, installed)
                DiagLog.add("update: check${if (quiet) " (daily)" else ""} - installed $installed, latest ${release.version}, ${if (newer) "newer" else "nothing new"}", area = AREA)
                prefs(app).edit().apply {
                    if (newer) putString("available", release.version).putString("available_url", release.apkUrl).putLong("available_size", release.size)
                    else remove("available")
                    putLong(AppUpdateDaily.CHECKED_AT, AppUpdateDaily.now())
                }.apply()
                _state.value = if (newer) State.Available(release) else State.Current(release.version)
            } catch (e: Exception) {
                DiagLog.add("update: check${if (quiet) " (daily)" else ""} failed - ${say(e)}", area = AREA)
                _state.value = if (quiet) before else State.Failed(Step.CHECK, say(e), null)
            } finally { busy.set(false) }
        }
        return true
    }

    /** Downloads [release] and installs it. */
    fun install(context: Context, release: AppRelease) {
        val app = context.applicationContext
        if (!busy.compareAndSet(false, true)) return
        _state.value = State.Downloading(release, 0)
        scope.launch {
            try {
                val apk = try { download(app, release) } catch (e: Exception) {
                    DiagLog.add("update: download failed - ${say(e)}", area = AREA)
                    clean(app)
                    _state.value = State.Failed(Step.DOWNLOAD, say(e), release)
                    return@launch
                }
                _state.value = State.Installing(release)
                // a success is not seen from here: Android ends Mate as soon as the new version is in
                val problem = try { AppInstaller.install(app, apk, release) } catch (e: Exception) { say(e) }
                if (problem != null) {
                    DiagLog.add("update: install failed - $problem", area = AREA)
                    clean(app)
                    _state.value = State.Failed(Step.INSTALL, problem, release)
                }
            } finally { busy.set(false) }
        }
    }

    /** From the installer's answer (the way through Android's own installer answers later, by broadcast). */
    internal fun installAnswered(context: Context, release: AppRelease?, confirm: Boolean, problem: String?) {
        val now = _state.value
        val r = release ?: (now as? State.Installing)?.release ?: (now as? State.Confirm)?.release
        when {
            confirm && r != null -> _state.value = State.Confirm(r)
            problem != null -> { clean(context.applicationContext); _state.value = State.Failed(Step.INSTALL, problem, r) }
        }
    }

    private fun dir(context: Context) = File(context.cacheDir, "update")

    /** Old downloads away: before a new one, after a failed one and after the new version has started. */
    fun clean(context: Context) { runCatching { dir(context).listFiles()?.forEach { it.delete() } } }

    private fun download(context: Context, release: AppRelease): File {
        clean(context)
        val dir = dir(context).apply { mkdirs() }
        val apk = File(dir, "mate-${release.version.filter { it.isLetterOrDigit() || it == '.' || it == '-' }}.apk")
        DiagLog.add("update: download of ${release.version} starts, ${mb(release.size)}", area = AREA)
        val t0 = SystemClock.elapsedRealtime()
        http.newCall(Request.Builder().url(release.apkUrl).header("Accept", "application/octet-stream").build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val total = r.body.contentLength().takeIf { it > 0 } ?: release.size
            val free = dir.usableSpace
            // the APK lies in the cache and is copied once more while it is installed
            if (total > 0 && free in 1 until total * 2 + 50_000_000L) throw IOException("not enough free memory (${mb(free)})")
            var done = 0L; var shown = 0
            r.body.byteStream().use { input -> apk.outputStream().use { out ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    val p = AppReleases.percent(done, total)
                    if (p != shown) { shown = p; _state.value = State.Downloading(release, p) }
                }
            } }
            if (done == 0L || (total > 0 && done != total)) throw IOException("incomplete: ${mb(done)} of ${mb(total)}")
        }
        if (release.size > 0 && apk.length() != release.size) throw IOException("wrong size: ${apk.length()} instead of ${release.size} bytes")
        DiagLog.add("update: download finished, ${mb(apk.length())} in ${(SystemClock.elapsedRealtime() - t0) / 1000} s", area = AREA)
        return apk
    }

    private fun mb(bytes: Long) = if (bytes <= 0) "size unknown" else String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    private fun say(e: Throwable) = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
}
