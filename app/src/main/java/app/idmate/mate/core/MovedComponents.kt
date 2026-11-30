// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import android.app.job.JobScheduler
import android.content.Context
import net.prototux.aare.DiagLog
import java.io.File

/**
 * System L-126 (2.5.38): Mate's own code moved from net.prototux.aare to app.idmate.mate. Some classes are kept by name:
 * saved views and sources hold car apps and media apps as "app id/class", Android keeps the planned jobs and the chosen
 * speech recognizer. Once after the update (and after a restore of an older backup) the old names are written over.
 */
object MovedComponents {
    private const val OLD = "net.prototux.aare."
    private const val NEW = "app.idmate.mate."

    /** Old class name → new, for every class Android or a setting may hold by name (the components of the manifest). */
    val MOVED: Map<String, String> = listOf(
        "speech.MateTtsService" to "speech.MateTtsService",
        "speech.MateTtsSample" to "speech.MateTtsSample",
        "speech.MateTtsCheck" to "speech.MateTtsCheck",
        "speech.MateRecognitionService" to "speech.MateRecognitionService",
        "speech.MateVoiceActivity" to "speech.MateVoiceActivity",
        "car.PortalPage" to "carlink.PortalPage",
        "dash.SetupActivity" to "link.SetupActivity",
        "dash.ScanActivity" to "link.ScanActivity",
        "dash.IdmateCarService" to "link.IdmateCarService",
        "host.CarDataService" to "navi.vehicle.CarDataService",
        "music.MusicSetupActivity" to "music.MusicSetupActivity",
        "music.MusicDownload" to "music.MusicDownload",
        "music.MusicService" to "music.MusicService",
        "music.MusicSyncJob" to "music.MusicSyncJob",
        "service.ShizukuStartJob" to "carlink.ShizukuStartJob",
        "adb.SelfAdbCodeReceiver" to "carlink.SelfAdbCodeReceiver",
    ).associate { (o, n) -> OLD + o to NEW + n }

    private val COMPONENT = Regex("""([A-Za-z][\w.]*)/(net\.prototux\.aare\.[\w.]+)""")
    private val BARE = Regex("""(?<![\w./])net\.prototux\.aare\.[\w.]+""")

    /** [value] with every old "app id/class" (as Android writes it, short where the class lies under the app id) and every bare old class name replaced. */
    fun rewrite(value: String): String {
        if (!value.contains(OLD)) return value
        val out = COMPONENT.replace(value) { m ->
            val pkg = m.groupValues[1]
            val cls = MOVED[m.groupValues[2]] ?: return@replace m.value
            pkg + "/" + (if (cls.startsWith("$pkg.")) cls.substring(pkg.length) else cls)
        }
        return BARE.replace(out) { m -> MOVED[m.value] ?: m.value }
    }

    /**
     * Rewrites the saved settings once ([force]: again, after a restore), plans moved jobs anew through [reschedule]
     * (new class name → its schedule), and points the system's speech recognizer to the new name while it holds the old one.
     */
    fun migrate(context: Context, force: Boolean = false, reschedule: Map<String, (Context) -> Unit> = emptyMap()) {
        val app = context.applicationContext
        val mark = app.getSharedPreferences(MARK, Context.MODE_PRIVATE)
        if (force || !mark.getBoolean("done", false)) {
            val n = rewritePrefs(app)
            jobs(app, reschedule)
            mark.edit().putBoolean("done", true).commit()
            DiagLog.add("moved classes: $n saved values rewritten", area = "APP")
        }
        recognizer(app)
    }

    private fun rewritePrefs(app: Context): Int {
        var n = 0
        File(app.applicationInfo.dataDir, "shared_prefs").listFiles()?.filter { it.name.endsWith(".xml") }?.forEach { f ->
            val name = f.name.removeSuffix(".xml")
            if (name == MARK) return@forEach
            val sp = app.getSharedPreferences(name, Context.MODE_PRIVATE)
            val ed = sp.edit()
            var any = false
            for ((k, v) in sp.all) {
                val nk = rewrite(k)
                val nv: Any? = when (v) {
                    is String -> rewrite(v)
                    is Set<*> -> v.filterIsInstance<String>().map(::rewrite).toSet()
                    else -> v
                }
                if (nk == k && nv == v) continue
                if (nk != k) ed.remove(k)
                @Suppress("UNCHECKED_CAST")
                when (nv) {
                    is String -> ed.putString(nk, nv)
                    is Set<*> -> ed.putStringSet(nk, nv as Set<String>)
                    is Boolean -> ed.putBoolean(nk, nv)
                    is Int -> ed.putInt(nk, nv)
                    is Long -> ed.putLong(nk, nv)
                    is Float -> ed.putFloat(nk, nv)
                }
                any = true; n++
            }
            if (any) ed.commit()
        }
        return n
    }

    /** A job planned under an old class name would find no service: cancelled and planned again under the new one. */
    private fun jobs(app: Context, reschedule: Map<String, (Context) -> Unit>) = runCatching {
        val js = app.getSystemService(JobScheduler::class.java) ?: return@runCatching
        for (job in js.allPendingJobs) {
            val moved = MOVED[job.service.className] ?: continue
            js.cancel(job.id)
            reschedule[moved]?.invoke(app)
            DiagLog.add("moved classes: job ${job.service.className.substringAfterLast('.')} planned again", area = "APP")
        }
    }

    /** Android keeps the chosen speech recognizer by class name: Mate's own one gets its new name (through Shizuku, the shell may). */
    private fun recognizer(app: Context) {
        val cur = runCatching { android.provider.Settings.Secure.getString(app.contentResolver, "voice_recognition_service") }.getOrNull()
        if (cur == null || !cur.startsWith(app.packageName + "/") || !cur.contains(OLD)) return
        val now = rewrite(cur)
        val ok = ShizukuShell.ready() && runCatching { ShizukuShell.run(arrayOf("settings", "put", "secure", "voice_recognition_service", now)) }.isSuccess
        DiagLog.add(if (ok) "speech: system recognizer now $now" else "speech: system recognizer still under Mate's old name (Shizuku not ready) - tried again at the next start", area = "SPEECH")
    }

    private const val MARK = "moved_components"
}
