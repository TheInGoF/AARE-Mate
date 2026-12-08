// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare

import android.app.Application
import app.idmate.mate.carlink.CarInternet
import app.idmate.mate.carlink.CarWifiForget
import app.idmate.mate.carlink.SelfAdb
import app.idmate.mate.carlink.ShizukuStartJob
import app.idmate.mate.core.Memory
import app.idmate.mate.core.MovedComponents
import app.idmate.mate.link.DashData
import app.idmate.mate.music.MusicSyncJob
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.sound.AudioTrials
import app.idmate.mate.speech.Dictation
import app.idmate.mate.speech.LocalTts
import app.idmate.mate.theme.Mate

class AareApp : Application() {
    // System I-175: Android says memory runs short while Mate is not the app in front (an app of the tablet shown in the
    // car) - what Mate can do without goes at once, not at the next look ten seconds later
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return
        val freed = Memory.shed()
        if (freed.isNotEmpty()) DiagLog.add("memory: Android asks for memory (level $level); given back: " + freed.joinToString())
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        // System I-162: what ends Mate is written down as it happens; the login page's process (PortalPage) needs nothing else
        val process = (if (android.os.Build.VERSION.SDK_INT >= 28) getProcessName() else packageName).removePrefix(packageName).trimStart(':').ifEmpty { "main" }
        app.idmate.mate.debug.CrashNote.install(filesDir, process)
        if (process == "portal") return
        DiagLog.init(this)
        app.idmate.mate.debug.ModelBook.init(java.io.File(filesDir, "model"))      // System L-128: what the car's models see, kept
        // Mate's colours are read by screens outside IdmateShell too
        Mate.init(this)
        Mate.pick(Settings(this).mateAccent)
        AudioTrials.load(this)
        // which Mate runs, once per start (System L-075: bugs reported against an older version stay recognisable)
        val mainProcess = android.os.Build.VERSION.SDK_INT < 28 || getProcessName() == packageName
        // with the tablet's time since its start: a start of the tablet itself shows (System N-040, I-136)
        if (mainProcess) DiagLog.add("Mate started: ${versionLine()}, tablet up ${android.os.SystemClock.elapsedRealtime() / 60_000} min")
        if (mainProcess) readyAfterRestart()
        // the region packages and the map's colours read ahead of the first map (System I-153)
        // and the list of fast chargers (System I-180)
        if (mainProcess) { app.idmate.mate.navi.map.RegionPacks.warm(this); app.idmate.mate.navi.charge.ChargerIndex.warm(this); Thread({ runCatching { app.idmate.mate.navi.map.warmMapStyle(this) } }, "mate-map-style").start() }
        // System L-126: settings and jobs saved under the class names before 2.5.38
        if (mainProcess) Thread {
            MovedComponents.migrate(this, reschedule = mapOf(
                MusicSyncJob::class.java.name to { c: android.content.Context -> MusicSyncJob.schedule(c) },
                ShizukuStartJob::class.java.name to { c: android.content.Context -> ShizukuStartJob.schedule(c); Unit },
            ))
        }.start()
        lastExit()
        // what Mate gives back when the tablet's memory is tight (Memory)
        Memory.givers += { if (DashData.dropParkedStage()) "the dashboard's page kept behind another area" else null }
        Memory.givers += { if (Dictation.Model.release()) "the speech recognition" else null }
        // System I-175: the voice too - some 100 MB, loaded again with the next sentence (the queue lets a sentence end first)
        // I-177: not ahead of an app in the car while a route is guided - the guidance loaded it again within seconds
        Memory.givers += { if (Memory.gentle && NaviKeep.guiding.value) null
            else app.idmate.mate.speech.LocalTts.inMemory?.let { app.idmate.mate.speech.LocalTts.release(); "the voice $it" } }
        Memory.holders += { if (Dictation.Model.inMemory) "the speech recognition" else null }
        Memory.holders += { LocalTts.inMemory?.let { "the voice $it" } }
        Memory.holders += { if (NaviKeep.guiding.value) "a route being guided" else null }
        // the car's position as the phone's, left behind by an earlier run of Mate: the phone's own GPS again
        net.prototux.aare.car.PhoneLocationFeed.clearLeftovers(this)
        // a Wi-Fi network coming later starts Shizuku too (E-045)
        if (mainProcess) SelfAdb.watchWifi(this)
        val once = getSharedPreferences("mate_once", MODE_PRIVATE)
        // the car's Wi-Fi left out (System I-131, 26.11.2026): wireless Android Auto never got through on the tablet, and a
        // car Wi-Fi without internet kept the other apps offline - mobile data only, switched off once per installation
        if (mainProcess && !once.getBoolean("car_wifi_off", false)) {
            Settings(this).wireless = false
            Settings(this).carInternet = false
            runCatching { CarInternet.withdraw(this) }
            once.edit().putBoolean("car_wifi_off", true).apply()
            DiagLog.add("car Wi-Fi: left out - wireless Android Auto and the car's internet off, mobile data only (can be switched on again)", area = "NET")
        }
        // System I-158: every Wi-Fi suggestion of Mate taken back for good (the one above was taken back by rebuilding it, which
        // removes nothing when a detail differs) - while the car's Wi-Fi is not wanted
        if (mainProcess && !once.getBoolean("car_wifi_off_2", false)) {
            if (CarWifiForget.wanted(this)) runCatching { CarWifiForget.withdrawAll(this) }
            once.edit().putBoolean("car_wifi_off_2", true).apply()
        }
        // the wallpaper of the Android Auto style, left behind since the style went (E-044): looked for once per installation
        if (!once.getBoolean("wallpaper_gone", false)) Thread {
            runCatching { java.io.File(filesDir, "wallpaper.jpg").takeIf { it.exists() }?.let { if (it.delete()) DiagLog.add("old wallpaper removed") } }
            once.edit().putBoolean("wallpaper_gone", true).apply()
        }.start()
    }

    /**
     * Whether the tablet comes up by itself after a restart (System L-108, 26.11.2026: "Strom an → startet von selbst →
     * Internet → Mate läuft"): a screen lock keeps every app, Mate too, from running until it is unlocked, and a SIM PIN
     * keeps mobile data off. Said in the log when one of them stands in the way.
     */
    private fun readyAfterRestart() = runCatching {
        val lock = getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true
        val sim = getSystemService(android.telephony.TelephonyManager::class.java)?.simState
        val pin = sim == android.telephony.TelephonyManager.SIM_STATE_PIN_REQUIRED || sim == android.telephony.TelephonyManager.SIM_STATE_PUK_REQUIRED
        if (lock || pin) DiagLog.add("after a restart: " + listOfNotNull(
            if (lock) "the tablet has a screen lock (PIN, pattern or password) - Mate only runs once it is unlocked" else null,
            if (pin) "the SIM card waits for its PIN - no mobile data until it is typed" else null).joinToString("; "), area = "POWER")
    }

    /**
     * Why Mate ended last time, into the log (18.11.2026: "Testsätze sprechen - auf dem Gerät ist die App abgestürzt";
     * the log had nothing of it). A crash of Kotlin/Java, a native one (speech models), memory, an ANR: with the
     * first lines of the trace where Android keeps one. Each end is written once.
     */
    private fun lastExit() {
        // System I-162: the crash as Mate wrote it down itself (Android keeps no trace of a Kotlin/Java crash)
        app.idmate.mate.debug.CrashNote.take(filesDir).forEach { (at, what) ->
            DiagLog.add("last crash of Mate at ${java.text.SimpleDateFormat("dd.MM. HH:mm:ss", java.util.Locale.GERMANY).format(java.util.Date(at))}: $what", DiagLog.Level.ERROR, "MEM")
        }
        if (android.os.Build.VERSION.SDK_INT < 30) return
        runCatching {
            val am = getSystemService(android.app.ActivityManager::class.java)
            val prefs = getSharedPreferences("mate_exit", MODE_PRIVATE)
            val seen = prefs.getLong("seen", 0)
            val bad = setOf(android.app.ApplicationExitInfo.REASON_CRASH, android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY, android.app.ApplicationExitInfo.REASON_ANR,
                android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE)
            val ends = am.getHistoricalProcessExitReasons(packageName, 0, 5).filter { it.timestamp > seen }
            for (e in ends.reversed()) {
                if (e.reason !in bad && !(e.reason == android.app.ApplicationExitInfo.REASON_SIGNALED && e.importance <= 125)) continue
                val why = when (e.reason) {
                    android.app.ApplicationExitInfo.REASON_CRASH -> "crash"
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
                    android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "ended for memory"
                    android.app.ApplicationExitInfo.REASON_ANR -> "not responding"
                    android.app.ApplicationExitInfo.REASON_SIGNALED -> "killed by signal ${e.status} in front"
                    else -> "ended (${e.reason})"
                }
                val trace = runCatching {
                    e.traceInputStream?.bufferedReader()?.useLines { l ->
                        // not responding: where the screen's thread stood (System I-194), not only the report's head
                        if (e.reason == android.app.ApplicationExitInfo.REASON_ANR) app.idmate.mate.debug.AnrTrace.summary(l).ifEmpty { null }
                        else l.filter { it.isNotBlank() }.take(12).toList().joinToString(" | ") { it.trim().take(160) }
                    }
                }.getOrNull()
                // the dashboard's browser part (WebView renderer, its own process): Mate itself ran on, the page was rebuilt
                // (18.11.2026: such lines read as if Mate had ended)
                val renderer = e.processName.contains("webview", ignoreCase = true) || e.processName.contains("sandboxed_process")
                if (renderer) {
                    DiagLog.add("dashboard page: its browser part was $why at ${java.text.SimpleDateFormat("dd.MM. HH:mm:ss", java.util.Locale.GERMANY).format(java.util.Date(e.timestamp))}, " +
                        "%d MB in use - Mate ran on, the page was built anew".format(java.util.Locale.ROOT, maxOf(e.pss, e.rss) / 1024))
                    continue
                }
                DiagLog.add("last end of Mate: $why at ${java.text.SimpleDateFormat("dd.MM. HH:mm:ss", java.util.Locale.GERMANY).format(java.util.Date(e.timestamp))}, " +
                    // which of Mate's processes it was and how much it held (the system often has no number for one it ended itself)
                    "process ${e.processName.removePrefix(packageName).ifEmpty { "main" }}, %d MB in use, importance %d".format(java.util.Locale.ROOT, maxOf(e.pss, e.rss) / 1024, e.importance) + (e.description?.let { " - ${it.take(200)}" } ?: "") + (trace?.let { " - $it" } ?: ""))
            }
            ends.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong("seen", it).apply() }
        }
    }

    companion object {
        lateinit var instance: AareApp
            private set

        /** Mate's version for the log: name, code, debug build, Android (System L-075). */
        fun versionLine(): String = "version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}" +
            (if (BuildConfig.DEBUG) ", debug build" else "") + "), Android ${android.os.Build.VERSION.RELEASE}"
    }
}
