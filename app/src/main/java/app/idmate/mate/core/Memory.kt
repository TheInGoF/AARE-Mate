// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import net.prototux.aare.DiagLog

/**
 * The tablet's memory (18.11.2026: "Die App läuft aktuell auch ziemlich unperformant"; the drive's log of that day:
 * "last end of Mate: ended for memory" eight times, five of them within 17 s after "Fehler markieren" had loaded the
 * speech recognition beside the map, the dashboard's page and the voice). The system does not tell a running app any
 * more that memory runs short, so Mate looks itself every 10 s and, when it is tight, gives back what it can do
 * without: the dashboard's page kept behind another area, a speech recognition not in use. What it found is in the
 * diagnosis log.
 */
object Memory {
    private const val TAG = "MateMemory"
    private const val MB = 1024 * 1024L
    private var saidAt = 0L
    private var first = true

    /** What is given back when memory is tight; each says what it freed, or null. Set by the parts that hold it. */
    val givers = java.util.concurrent.CopyOnWriteArrayList<() -> String?>()

    class State(val freeMb: Long, val totalMb: Long, val limitMb: Long, val low: Boolean) {
        /** Tight: the system calls it low, or less than twice its limit (at the limit it begins to end apps) is free. */
        val tight: Boolean get() = low || freeMb < 2 * limitMb
    }

    fun state(context: Context): State? = runCatching {
        val mi = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(mi)
        State(mi.availMem / MB, mi.totalMem / MB, mi.threshold / MB, mi.lowMemory)
    }.getOrNull()

    private fun own(): String {
        val rt = Runtime.getRuntime()
        return "Mate holds %d MB in Java and %d MB beside it".format((rt.totalMemory() - rt.freeMemory()) / MB, android.os.Debug.getNativeHeapAllocatedSize() / MB) + held()
    }

    /**
     * What large is loaded right now (18.11.2026: after the fault note some 490 MB stayed "beside" Java with the speech
     * recognition given back - which part holds them was not to be told from the log).
     */
    private fun held(): String {
        val parts = holders.mapNotNull { h -> runCatching { h() }.getOrNull() }
        return if (parts.isEmpty()) "" else " (loaded: ${parts.joinToString()})"
    }

    /** What large a part holds right now ("the voice …"), or null. Set by the app with the parts (core knows none of them, System L-126). */
    val holders = java.util.concurrent.CopyOnWriteArrayList<() -> String?>()

    /**
     * System I-177 (06.12.2026: "Finde heraus, warum Mate auf 747 MB wächst"): the logs had Mate's own figure only at its
     * start and once memory was tight - 181 MB at 07:23, 560 MB two minutes later, and nothing to tell what took them.
     * Every step of [STEP_MB] up or down is said, with how Android splits it (native heap: what the libraries allocate;
     * graphics: what the maps and pictures hold on the graphics chip) and what is alive right now ([live]): the lines
     * around it in the log name what happened in that time.
     */
    private var saidNativeMb = -1L
    private var saidNativeAt = 0L
    internal fun step(wasMb: Long, nowMb: Long): Boolean = wasMb < 0 || kotlin.math.abs(nowMb - wasMb) >= STEP_MB
    private fun grown(now: Long) {
        val mb = android.os.Debug.getNativeHeapAllocatedSize() / MB
        if (saidNativeMb < 0) { saidNativeMb = mb; saidNativeAt = now; return }
        if (!step(saidNativeMb, mb)) return
        val mi = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }
        fun stat(k: String) = (mi.getMemoryStat(k)?.toLongOrNull() ?: 0L) / 1024
        val alive = live.entries.filter { it.value.get() > 0 }.joinToString { "${it.value.get()} ${it.key}" }.ifEmpty { "none" }
        DiagLog.add("memory: Mate's own %+d MB in %d s, now %d MB beside Java - native heap %d, graphics %d, Java %d, code %d, other %d MB; maps alive: %s%s".format(
            mb - saidNativeMb, (now - saidNativeAt) / 1000, mb, stat("summary.native-heap"), stat("summary.graphics"), stat("summary.java-heap"),
            stat("summary.code"), stat("summary.private-other"), alive, held()))
        saidNativeMb = mb; saidNativeAt = now
    }
    private const val STEP_MB = 50L

    /** What is alive right now, by name (the maps count themselves here: [alive]). */
    val live = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    fun alive(what: String, on: Boolean) { live.getOrPut(what) { java.util.concurrent.atomic.AtomicInteger() }.addAndGet(if (on) 1 else -1) }

    /** Looked at every 10 s while Mate runs in the car. */
    fun check(context: Context, now: Long = android.os.SystemClock.elapsedRealtime()) {
        val s = state(context) ?: return
        grown(now)
        if (first) { first = false; DiagLog.add("memory: ${s.freeMb} of ${s.totalMb} MB free (the system's limit ${s.limitMb} MB), ${own()}") }
        if (!s.tight) return
        val freed = shed()
        // said once a minute at most, and whenever something was given back
        if (freed.isNotEmpty() || now - saidAt > 60_000L) {
            saidAt = now
            DiagLog.add("memory: tight - ${s.freeMb} of ${s.totalMb} MB free (limit ${s.limitMb} MB), ${own()}" +
                if (freed.isEmpty()) "; nothing left to give back" else "; given back: " + freed.joinToString())
        }
    }

    /**
     * System I-175 (06.12.2026: "wenn ich aus den Android-Apps … rausgehe, also Claude und YouTube, dann ist die Navigation
     * weg … er muss neu berechnen"; the log of 04.12. has Mate ended for memory while guiding, 747 MB beside Java): an app
     * of the tablet shown in the car is in front of Mate for Android - Mate is then among the first to be ended when memory
     * runs short. Before [what] opens, Mate gives back what it can, tight or not, and the log keeps the figures.
     */
    fun before(context: Context, what: String) {
        val s = state(context) ?: return
        val freed = try { gentle = true; shed() } finally { gentle = false }
        DiagLog.add("memory: before $what - ${s.freeMb} of ${s.totalMb} MB free (limit ${s.limitMb} MB), ${own()}" +
            if (freed.isEmpty()) "" else "; given back: " + freed.joinToString())
    }

    /** The figures as they are, for the log ([what]: when). */
    fun note(context: Context, what: String) {
        val s = state(context) ?: return
        DiagLog.add("memory: $what - ${s.freeMb} of ${s.totalMb} MB free (limit ${s.limitMb} MB), ${own()}${held()}")
    }

    /**
     * System I-177 (log 06.12.2026): true while giving back ahead of an app shown in the car ([before]) - not under
     * Android's pressure. The voice was given back then and loaded again 10 s later for the guidance (-248, +180 MB):
     * what is needed again at once stays ([givers] look at this).
     */
    @Volatile var gentle = false

    /** Gives back what Mate can do without right now; what was freed. Also before something large is loaded. */
    fun shed(): List<String> = givers.mapNotNull { g -> runCatching { g() }.onFailure { Log.w(TAG, "giving back failed", it) }.getOrNull() }

    /** Before loading something large ([what]): when memory is tight already, room is made first. */
    fun makeRoom(context: Context, what: String) {
        val s = state(context) ?: return
        if (!s.tight) return
        val freed = shed()
        DiagLog.add("memory: tight before loading $what - ${s.freeMb} of ${s.totalMb} MB free" + if (freed.isEmpty()) "" else "; given back: " + freed.joinToString())
    }
}
