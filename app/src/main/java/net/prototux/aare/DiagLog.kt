// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare

import android.content.Context
import android.util.Log
import app.idmate.mate.core.Memory
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The connection log shown in the app. Kept on disk, so what happened in the car (a wireless
 * attempt, a refused certificate…) can still be read on the phone afterwards. Thread-safe.
 */
object DiagLog {
    private const val TAG = "Aare"
    // several days of driving (18.11.2026: "Wie viele Zeilen bräuchten wir realistisch, wenn ich 8 Stunden auf der Autobahn
    // bin? Oder wenn ich mehrere Tage loggen möchte"): about 170 lines an hour in town, fewer on the motorway - eight hours
    // are some 1000-1400, a few days fit in 5000 (about 500 KB). 600 were about three hours, a third of them pings.
    private const val MAX_LINES = 5000
    /** The file is cut back to the kept lines once it has grown past this (not with every line). */
    private const val FILE_MAX = 1_500_000L

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    /** The file is written on a thread of its own, in the order of the lines: [add] is called from the main thread too. */
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mate-diaglog").apply { isDaemon = true } }
    val lines: StateFlow<List<String>> = _lines
    private var file: File? = null
    private var prefs: android.content.SharedPreferences? = null

    /** Loads the saved log. Called by [AareApp]; lines added before go to logcat only. */
    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val f = File(context.filesDir, "connection.log")
        file = f
        prefs = context.getSharedPreferences("diaglog", Context.MODE_PRIVATE)
        _lines.value = runCatching { f.readLines() }.getOrDefault(emptyList()).takeLast(MAX_LINES)
    }

    /** How bad a line is (19.11.2026: "Vielleicht sollten die Tags bekommen, also Warn, Error, Info"). */
    enum class Level(val tag: String) { INFO("INFO "), WARN("WARN "), ERROR("ERROR") }

    /**
     * A line into the log, with its level and area in front (19.11.2026: "... damit man die besser überblicken kann ...
     * zum Filtern nach Problemen ... Audio-Tags, Navi-Tags, damit man danach suchen kann"): "dd/MM HH:mm:ss  WARN  AUDIO  ...".
     * Without a [level] it is read from the words (failed, refused → ERROR; tight, lost, not ready → WARN), without an
     * [area] from how the line begins ([area]).
     */
    @JvmOverloads @JvmStatic @Synchronized
    fun add(text: String, level: Level? = null, area: String? = null) {
        // one entry, one line in the file (I-188: an error's text over several lines fell apart after a restart)
        val line = text.replace(LINE_BREAKS, " ")
        val lv = level ?: levelOf(line)
        val ar = area ?: area(line)
        when (lv) { Level.ERROR -> Log.e(TAG, "[$ar] $line"); Level.WARN -> Log.w(TAG, "[$ar] $line"); Level.INFO -> Log.i(TAG, "[$ar] $line") }
        val stamp = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date())
        val entry = "$stamp  ${lv.tag} ${ar.padEnd(AREA_WIDTH)} $line"
        val all = (_lines.value + entry).takeLast(MAX_LINES)
        _lines.value = all
        val f = file ?: return
        writer.execute {
            runCatching {
                // Rewrite now and then to drop old lines; append otherwise.
                // (only once the file has grown well past what is kept: at 64 KB the kept 600 lines alone could be larger,
                // and the whole file was then written anew with every single line)
                if (all.size == MAX_LINES && f.length() > FILE_MAX) f.writeText(all.joinToString("\n", postfix = "\n"))
                else f.appendText("$entry\n")
            }
        }
    }
    fun warn(line: String, area: String? = null) = add(line, Level.WARN, area)

    /**
     * Waits until the lines added so far are in the file, at most [waitMs]: before an end that may come any moment
     * (System I-196: the screen's thread held for seconds, Android about to end Mate).
     */
    fun flush(waitMs: Long = 1_000) {
        runCatching { writer.submit {}.get(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
    }

    /**
     * A Wi-Fi as the log names it: a short mark in place of its name (I-188: the car's Wi-Fi name stood in every saved
     * log); the same network gets the same mark, so a changed name still shows.
     */
    fun wifi(ssid: String): String = "Wi-Fi #%04x".format(Locale.ROOT, ssid.hashCode() and 0xffff)
    fun error(line: String, area: String? = null) = add(line, Level.ERROR, area)

    /** The level a line without one is given, by its words. */
    fun levelOf(text: String): Level {
        val t = text.lowercase(Locale.ROOT)
        return when {
            ERROR_WORDS.any { it in t } -> Level.ERROR
            WARN_WORDS.any { it in t } -> Level.WARN
            else -> Level.INFO
        }
    }
    private val ERROR_WORDS = listOf("failed", "error", "exception", "refused", "crash", "ended for memory", "last end of mate", "could not")
    private val WARN_WORDS = listOf("tight", "lost", "not ready", "falls short", "still low", "stayed low", "disconnected", "dropped",
        "timed out", "not in ", "no route", "may be slowed", "throttling", "too long", "late by", "missing", "gave up", "without charging", "broken off")

    /** A stored line taken apart: its time, level and area (read from the words for lines from before 19.11.2026), its words. */
    class Entry(val stamp: String, val level: Level, val area: String, val text: String)

    private val TAGGED = Regex("""^(INFO|WARN|ERROR) +([A-Z]+) +(.*)$""")

    fun parse(line: String): Entry {
        val stamp = line.take(STAMP)
        val rest = line.drop(STAMP).trim()
        val m = TAGGED.find(rest)
        return if (m != null) Entry(stamp, Level.valueOf(m.groupValues[1]), m.groupValues[2], m.groupValues[3])
        else Entry(stamp, levelOf(rest), area(rest), rest)
    }

    /**
     * The log made for reading it through (18.11.2026: "Gibt es eigentlich eine Gesamtgröße für den Log ... Oder macht es
     * Sinn, den Log als JSON zu exportieren, wo dann alle Log-Einträge nach Kategorie sortiert sind, damit das
     * Aufschlüsseln der Probleme einfacher ist?"): a summary on top - the time it covers, how many lines of each area, the
     * drops, the fault marks with what was said - then every line in the order it happened, its area in front, without
     * the protocol's minute-by-minute pings. In time order on purpose: what came just before a fault tells most.
     */
    fun digest(lines: List<String>, version: String, clean: ((String) -> String)? = null, part: String? = null): String {
        val kept = lines.filterNot { NOISE.containsMatchIn(it) }
        val entries = kept.map(::parse).let { all -> if (clean == null) all else all.map { Entry(it.stamp, it.level, it.area, clean(it.text)) } }
        val out = StringBuilder()
        out.append("Mate ").append(version).append(if (clean == null) " · Diagnostic log" else " · Issue log (anonymised)")
        if (kept.isNotEmpty()) out.append(" ").append(kept.first().take(STAMP - 2)).append(" to ").append(kept.last().take(STAMP - 2))
        out.append(" · ").append(kept.size).append(" lines")
        // the pings no longer reach the log (SessionAapLog); only an older log still has them
        if (lines.size > kept.size) out.append(" (").append(lines.size - kept.size).append(" pings left out)")
        // which part of the kept log this is (System L-109): new since the last save, or the whole
        if (part != null) out.append(" · ").append(part)
        out.append("\n")
        out.append("Levels: ").append(Level.values().joinToString { lv -> "${lv.name} ${entries.count { it.level == lv }}" }).append("\n")
        out.append("Areas: ").append(entries.groupingBy { it.area }.eachCount().entries.sortedByDescending { it.value }
            .joinToString { "${it.key} ${it.value}" }).append("\n")
        // a link lost with the car in P is the car switched off, no drop (System I-197)
        val drops = kept.count { "session failed" in it && app.idmate.mate.debug.LinkEnd.SUFFIX !in it }
        val tight = kept.count { "memory: tight" in it }
        val ends = kept.count { "last end of Mate" in it }
        out.append("Drops ").append(drops).append(" · Memory tight ").append(tight).append(" · Mate ended ").append(ends).append("\n")
        entries.filter { it.text.startsWith("fault of ") }.forEach { out.append("Fault mark ").append(it.text.removePrefix("fault of ")).append("\n") }
        // the problems first, to find them at a glance - each still in its place below
        val problems = entries.filter { it.level == Level.ERROR || it.level == Level.WARN }
        if (problems.isNotEmpty()) {
            out.append("\nProblems (").append(problems.size).append(if (problems.size > MAX_PROBLEMS) ", the last $MAX_PROBLEMS" else "").append("):\n")
            problems.takeLast(MAX_PROBLEMS).forEach { out.append(line(it)).append("\n") }
        }
        out.append("\nAll lines:\n")
        entries.forEach { out.append(line(it)).append("\n") }
        return out.toString()
    }

    private fun line(e: Entry) = "${e.stamp}${e.level.tag} ${e.area.padEnd(AREA_WIDTH)} ${e.text}"
    private const val MAX_PROBLEMS = 150
    private const val AREA_WIDTH = 6

    /** "dd/MM HH:mm:ss  " in front of every line. */
    private const val STAMP = 16
    /** The protocol's pings, in logs from before 18.11.2026. */
    private val NOISE = Regex("""rx AapMessage\(ch=0, id=0xb\b""")
    private val LINE_BREAKS = Regex("""\s*[\r\n]+\s*""")

    /** The area a line belongs to, by what it says: a short tag to filter by. */
    fun area(text: String): String = when {
        text.startsWith("fault") -> "FAULT"
        text.startsWith("memory") || text.startsWith("last end of Mate") -> "MEM"
        text.startsWith("power") -> "POWER"
        text.startsWith("dashboard") -> "DASH"
        text.startsWith("maps") -> "MAPS"
        text.startsWith("car bluetooth") || text.startsWith("car call") || text.startsWith("call") || text.startsWith("ringtone") -> "PHONE"
        text.startsWith("wireless") || text.startsWith("car Wi-Fi") || text.startsWith("car internet") || text.startsWith("internet") -> "NET"
        text.startsWith("charging") || text.startsWith("charge ") -> "CHARGE"
        text.startsWith("turn to the car") || text.startsWith("arrived") || text.startsWith("speed limit") || text.startsWith("nav focus") ||
            text.startsWith("head-up display") || text.startsWith("route") || text.startsWith("reroute") || text.startsWith("closures") || text.startsWith("strip") ||
            text.startsWith("stops ") || text.startsWith("trip") || text.startsWith("map source") || text.startsWith("navi") ||
            text.startsWith("eta") || text.startsWith("guidance ended") -> "NAVI"
        text.startsWith("voice") || text.startsWith("speech") -> "VOICE"
        text.startsWith("audio") || text.startsWith("guidance focus") || text.startsWith("music") || text.startsWith("navigation sound") ||
            text.startsWith("level") || text.startsWith("car audio") || text.startsWith("resume music") || text.startsWith("sound") -> "AUDIO"
        text.startsWith("apps") -> "APPS"
        text.startsWith("parked") || text.startsWith("driving") || text.startsWith("car location") || text.startsWith("cinema") -> "CAR"
        else -> "CONN"
    }

    /*
     * Only what is new (System L-109, 26.11.2026: "standardmäßig nur ausgibt vom letzten Speichern bis zu diesem Speichern.
     * Dass der Log nicht riesig wird. Den Full Log … nur …, wenn man sagt, ich will den Full Log downloaden"): the last line
     * of each save is kept; the next save starts after it.
     */

    /** The lines after the last save; all of them when nothing was saved yet, or that line is gone from the kept ones. */
    fun sinceSaved(): List<String> = since(_lines.value, prefs?.getString("saved_line", null))

    internal fun since(all: List<String>, mark: String?): List<String> {
        if (mark == null) return all
        val i = all.lastIndexOf(mark)
        return if (i < 0) all else all.drop(i + 1)
    }

    /** When the last save was (System.currentTimeMillis), 0 never. */
    fun savedAt(): Long = prefs?.getLong("saved_at", 0L) ?: 0L

    /** [lines] were saved: the next save starts after their last one. */
    @Synchronized
    fun saved(lines: List<String>) {
        val last = lines.lastOrNull() ?: return
        prefs?.edit()?.putString("saved_line", last)?.putLong("saved_at", System.currentTimeMillis())?.apply()
    }

    /** Synchronized with [add] (I-188: a line added meanwhile brought the cleared log back on the screen). */
    @Synchronized
    fun clear() {
        prefs?.edit()?.remove("saved_line")?.apply()
        _lines.value = emptyList()
        file?.let { f -> writer.execute { runCatching { f.writeText("") } } }
    }
}
