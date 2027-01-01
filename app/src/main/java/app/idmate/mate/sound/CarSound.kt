// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.sound

import android.content.Context
import android.content.SharedPreferences
import net.prototux.aare.eqGains
import net.prototux.aare.eqOn
import net.prototux.aare.knownCars
import net.prototux.aare.setEq
import org.json.JSONArray
import org.json.JSONObject

/**
 * The car's sound in two layers (System L-007, I-011: "Ein Preset überschreibt die Einmessung"):
 *  - below, the **measurement** of the car's speakers (a correction, per car), kept until measured anew; several
 *    measurements are kept and one of them is in use (L-006);
 *  - above, the **preset** for the taste - by the kind of app that plays (L-009, E-006: music, audio book), built-in
 *    ones and the driver's own (L-008).
 * The filter ([CarEq]) gets the sum of both. Choosing or switching off a preset never touches the measurement.
 * Stored in its own preferences ("mate_sound"); the old single curve per car (Settings.eqGains) is taken over once.
 */
object CarSound {
    private const val PREFS = "mate_sound"
    private const val TAG = "MateSound"

    /**
     * The kinds of app a preset follows (E-006); [NAVI]'s prompts stay unfiltered, its other sound counts as music. [PODCAST]
     * apart from [BOOK] since System L-106 (26.11.2026: "Verhalten je Art (Musik, Podcast, Hörbuch)"), with its
     * own default preset. [FILM] for the cinema apps since System L-146 (06.12.2026: "YouTube ist keine
     * Telefon- oder Podcast-App. YouTube sollte eine ganz normale Audio-Kennlinie haben. Genauso wie alle anderen Kino-Apps
     * auch. Also vielleicht sollte man Kino-Apps eine extra Rubrik einräumen für den Equalizer ... Oder eben, wie gesagt,
     * eine komplett flache Equalizer-Kennlinie als Standard für die Kino-Apps."), flat unless one is chosen for it.
     */
    enum class Kind(val key: String) { MUSIC("music"), BOOK("book"), PODCAST("podcast"), NAVI("navi"), FILM("film");
        companion object { fun of(k: String?) = entries.firstOrNull { it.key == k } }
    }

    /** A preset: [key] "flat", "bass", … or "own:<n>" for the driver's own, its [name] only for own ones. */
    class Preset(val key: String, val gains: FloatArray, val name: String? = null) {
        val own get() = key.startsWith("own:")
    }

    /** Ready-made presets (L-008: "neben Flach, Bass, Höhen und Sprache auch z. B. Jazz, Rock, Pop, Klassik, Hörbuch"). */
    val BUILT_IN: List<Preset> = listOf(
        Preset("flat", FloatArray(10)),
        Preset("bass", floatArrayOf(5f, 4f, 3f, 1f, 0f, 0f, 0f, 0f, 0f, 0f)),
        Preset("treble", floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 1f, 2f, 3f, 3f)),
        Preset("voice", floatArrayOf(-4f, -3f, -1f, 0f, 1f, 2f, 3f, 2f, 0f, -1f)),
        Preset("jazz", floatArrayOf(3f, 2f, 1f, 2f, -1f, -1f, 0f, 1f, 2f, 3f)),
        Preset("rock", floatArrayOf(4f, 3f, 2f, 0f, -1f, -1f, 1f, 2f, 3f, 3f)),
        Preset("pop", floatArrayOf(-1f, 1f, 2f, 3f, 2f, 0f, -1f, -1f, 0f, 1f)),
        Preset("classic", floatArrayOf(3f, 2f, 1f, 0f, 0f, 0f, 0f, 1f, 2f, 2f)),
        Preset("book", floatArrayOf(-5f, -4f, -2f, 0f, 1f, 2f, 3f, 2f, -1f, -3f)),
        // Less rumble and sibilance without stacking boosts around 2 kHz on a loud voice.
        Preset("podcast", floatArrayOf(-5f, -4f, -2f, -1f, 0f, 0f, 0f, -1.5f, -3f, -4f)),
    )

    /** A kept measurement of a car (L-006): when, the correction, the target it was measured for. */
    class Measure(val id: Long, val gains: FloatArray, val target: String, val name: String = "")

    private fun prefs(c: Context): SharedPreferences = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun carKey(car: String) = car.ifBlank { "-" }

    /** The car was forgotten in the settings: its measured curves go too (System I-172). */
    fun forget(c: Context, car: String) {
        if (car.isBlank()) return
        prefs(c).edit().remove("measures:$car").remove("measure_on:$car").remove("migrated:$car").apply()
    }
    private fun parse(s: String?): FloatArray? = s?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 10 }?.toFloatArray()
    private fun text(g: FloatArray) = g.joinToString(",") { if (it % 1f == 0f) it.toInt().toString() else it.toString() }
    private fun json(g: FloatArray) = JSONArray().apply { g.forEach { put(it.toDouble()) } }
    private fun gains(a: JSONArray?) = a?.takeIf { it.length() == 10 }?.let { FloatArray(10) { i -> it.optDouble(i, 0.0).toFloat() } }

    // ---------------------------------------------------------------- measurement (below)

    /** The measurements kept for [car], newest first. */
    fun measures(c: Context, car: String): List<Measure> {
        migrate(c, car)
        val a = runCatching { JSONArray(prefs(c).getString("measures:${carKey(car)}", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o ->
            gains(o.optJSONArray("g"))?.let { Measure(o.optLong("id"), it, o.optString("target", "neutral"), o.optString("name")) } } }
            .sortedByDescending { it.id }
    }

    private fun saveMeasures(c: Context, car: String, list: List<Measure>) {
        val a = JSONArray()
        list.forEach { m -> a.put(JSONObject().put("id", m.id).put("g", json(m.gains)).put("target", m.target).put("name", m.name)) }
        prefs(c).edit().putString("measures:${carKey(car)}", a.toString()).apply()
    }

    /** Keeps a new measurement (at most [KEEP_MEASURES]) and uses it at once. */
    fun addMeasure(c: Context, car: String, gains: FloatArray, target: String): Measure {
        val m = Measure(System.currentTimeMillis(), gains.copyOf(), target)
        saveMeasures(c, car, (listOf(m) + measures(c, car)).take(KEEP_MEASURES))
        useMeasure(c, car, m.id)
        return m
    }

    fun renameMeasure(c: Context, car: String, id: Long, name: String) =
        saveMeasures(c, car, measures(c, car).map { if (it.id == id) Measure(it.id, it.gains, it.target, name.trim()) else it })

    fun deleteMeasure(c: Context, car: String, id: Long) {
        saveMeasures(c, car, measures(c, car).filter { it.id != id })
        if (activeMeasure(c, car) == id) useMeasure(c, car, 0)
    }

    /** The measurement in use ([id] 0: none - the car's speakers uncorrected). */
    fun useMeasure(c: Context, car: String, id: Long) {
        prefs(c).edit().putLong("measure_on:${carKey(car)}", id).apply()
        apply(c, car)
    }

    fun activeMeasure(c: Context, car: String): Long { migrate(c, car); return prefs(c).getLong("measure_on:${carKey(car)}", 0) }

    /** The correction in use for [car], zeros without one. */
    fun correction(c: Context, car: String): FloatArray {
        val id = activeMeasure(c, car)
        return measures(c, car).firstOrNull { it.id == id }?.gains ?: FloatArray(10)
    }

    // ---------------------------------------------------------------- presets (above)

    fun ownPresets(c: Context): List<Preset> {
        val a = runCatching { JSONArray(prefs(c).getString("own_presets", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o ->
            gains(o.optJSONArray("g"))?.let { Preset(o.optString("key"), it, o.optString("name")) } } }
    }

    fun presets(c: Context): List<Preset> = BUILT_IN + ownPresets(c)
    fun preset(c: Context, key: String?): Preset = presets(c).firstOrNull { it.key == key } ?: BUILT_IN.first()

    /** Saves [gains] as the driver's own preset [name] (one of that name is replaced); its key. */
    fun saveOwn(c: Context, name: String, gains: FloatArray): String {
        val list = ownPresets(c)
        val same = list.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
        val key = same?.key ?: "own:" + System.currentTimeMillis()
        val all = list.filter { it.key != key } + Preset(key, gains.copyOf(), name.trim())
        val a = JSONArray(); all.forEach { p -> a.put(JSONObject().put("key", p.key).put("name", p.name).put("g", json(p.gains))) }
        prefs(c).edit().putString("own_presets", a.toString()).apply()
        return key
    }

    fun deleteOwn(c: Context, key: String) {
        val a = JSONArray(); ownPresets(c).filter { it.key != key }.forEach { p -> a.put(JSONObject().put("key", p.key).put("name", p.name).put("g", json(p.gains))) }
        prefs(c).edit().putString("own_presets", a.toString()).apply()
        Kind.entries.filter { presetKey(c, it) == key }.forEach { setPreset(c, it, "flat") }
    }

    /**
     * The preset for a kind of app (L-009): music flat, audio books the audio book preset unless chosen otherwise; films
     * flat (System L-146), not the old single curve.
     */
    fun presetKey(c: Context, kind: Kind): String = prefs(c).getString("preset:${kind.key}", null) ?: when (kind) {
        Kind.BOOK -> "book"
        Kind.PODCAST -> "podcast"
        Kind.FILM -> "flat"
        else -> prefs(c).getString("legacy_preset", null) ?: "flat"
    }

    fun setPreset(c: Context, kind: Kind, key: String) { prefs(c).edit().putString("preset:${kind.key}", key).apply(); apply(c, lastCar) }

    // ---------------------------------------------------------------- kinds of app

    private val BOOK_APPS = Regex("audible|audiobook|h(ö|oe)rb(u|ü|ue)ch|storytel|bookbeat|librivox|nextory|bookmate", RegexOption.IGNORE_CASE)
    private val PODCAST_APPS = Regex("podcast|podimo|pocketcast|antennapod|castbox|podbean|spreaker|overcast|castro|podcastaddict", RegexOption.IGNORE_CASE)
    /** System L-146: well-known film and video apps by package or label (YouTube Music is kept out by [MUSIC_NAMES]). */
    private val FILM_APPS = Regex("youtube|netflix|prime ?video|amazon\\.(avod|amazonvideo)|disney|joyn|zdf|mediathek|rtl ?(\\+|plus)|magentatv|waipu|" +
        "de\\.sky\\.|skygo|sky go|paramount|dazn|smart ?tube", RegexOption.IGNORE_CASE)
    /** A name that says music is never a film app, whatever else it says ("com.google.android.apps.youtube.music"). */
    private val MUSIC_NAMES = Regex("musi[ck]", RegexOption.IGNORE_CASE)

    /** The kind by a name alone (package or label): audio book, podcast, film (System L-146), or null. */
    internal fun kindOfName(name: String): Kind? = when {
        BOOK_APPS.containsMatchIn(name) -> Kind.BOOK
        PODCAST_APPS.containsMatchIn(name) -> Kind.PODCAST
        FILM_APPS.containsMatchIn(name) && !MUSIC_NAMES.containsMatchIn(name) -> Kind.FILM
        else -> null
    }

    /**
     * The kind Mate sees in an app from what is known of it ([category]: ApplicationInfo.category; [cinema]: chosen for
     * the cinema): an audio book, podcast or film app by its package name, a map app by its category, the same by its
     * label; a video app or a cinema app is a film app (System L-146) unless its name says music; else music.
     */
    internal fun autoKindOf(pkg: String, label: String, category: Int, cinema: Boolean): Kind {
        kindOfName(pkg)?.let { return it }
        if (category == android.content.pm.ApplicationInfo.CATEGORY_MAPS) return Kind.NAVI
        kindOfName(label)?.let { return it }
        val music = MUSIC_NAMES.containsMatchIn(pkg) || MUSIC_NAMES.containsMatchIn(label)
        return if (!music && (category == android.content.pm.ApplicationInfo.CATEGORY_VIDEO || cinema)) Kind.FILM else Kind.MUSIC
    }

    /** The kind Mate sees in [pkg] ([autoKindOf]); the cinema's apps are the phone apps chosen for it, not those for driving. */
    fun autoKind(c: Context, pkg: String): Kind {
        kindOfName(pkg)?.let { return it }
        val pm = c.packageManager
        val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
        val label = info?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() }.orEmpty()
        val cinema = pkg in net.prototux.aare.Settings(c).standaloneAppPackages && !app.idmate.mate.shell.DrivingApps.allowed(pkg)
        return autoKindOf(pkg, label, info?.category ?: android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED, cinema)
    }

    /** The kind of [pkg]: the driver's choice for it (E-006: "jede App lässt sich von Hand einer anderen Art zuweisen"), else [autoKind]. */
    fun kind(c: Context, pkg: String): Kind {
        migrateFilm(c)
        return Kind.of(prefs(c).getString("kind:$pkg", null)) ?: autoKind(c, pkg)
    }
    fun setKind(c: Context, pkg: String, kind: Kind?) {
        prefs(c).edit().apply { if (kind == null) remove("kind:$pkg") else putString("kind:$pkg", kind.key) }.apply()
        if (pkg == playing) apply(c, lastCar)
    }

    // ---------------------------------------------------------------- the filter

    /** The app whose sound plays now (from the media hub), for the preset of its kind. */
    @Volatile var playing: String? = null
        private set
    @Volatile private var lastCar = ""
    /** The last state put into the log. */
    @Volatile private var said: String? = null

    /** The media hub's "now playing" moved to [pkg]: its kind's preset, if that is another. */
    fun follow(c: Context, pkg: String?) {
        if (pkg == null || pkg == playing) return
        playing = pkg
        // System L-118, E-056: a kind switched by hand holds until the next app that plays
        handKind = null
        apply(c, lastCar)
    }

    // ---------------------------------------------------------------- Mate EQ (System L-118)

    /**
     * The kind switched by hand in Mate EQ (E-056: "gilt bis zur nächsten erkannten Quelle"): what plays now goes by it,
     * the automatic choice for the app stays as it is; the next app that plays ends it.
     */
    @Volatile var handKind: Kind? = null
        private set
    /** Bands being shaped in Mate EQ, heard at once before they are saved; null: the preset's. */
    private class Preview(val kind: Kind, val key: String, val gains: FloatArray)
    @Volatile private var preview: Preview? = null
    val trial: FloatArray? get() = preview?.gains

    /** The kind the sound goes by now: by hand, else the playing app's, else music. */
    fun kindNow(c: Context): Kind = handKind ?: playing?.let { kind(c, it) } ?: Kind.MUSIC

    fun setHandKind(c: Context, k: Kind?) { handKind = k; preview = null; apply(c, lastCar) }
    fun tryGains(c: Context, g: FloatArray?) {
        preview = g?.let {
            val kind = kindNow(c)
            Preview(kind, presetKey(c, kind), it.copyOf())
        }
        apply(c, lastCar)
    }

    /** The filter switch of the car connected last (as the phone app's sound page). */
    fun filterOn(c: Context): Boolean = net.prototux.aare.Settings(c).eqOn(lastCar)
    fun setFilter(c: Context, on: Boolean) {
        val s = net.prototux.aare.Settings(c)
        s.setEq(lastCar, on, s.eqGains(lastCar))
        apply(c, lastCar)
    }

    /** Sets [CarEq] for [car]: the filter switch (Settings.eqOn) and correction + preset of what plays. */
    fun apply(c: Context, car0: String) {
        // System I-123 (log 24.11.2026, 19:40:39): at a new connection the car's name comes a moment later - meanwhile the
        // measurement "any car" (an old, different curve) was taken, and stayed when the connection broke right then. Mate
        // knows one car: without a name the last one it was connected to.
        val car = car0.ifBlank { net.prototux.aare.Settings(c).knownCars.maxByOrNull { it.value }?.key.orEmpty() }
        lastCar = car
        val on = net.prototux.aare.Settings(c).eqOn(car)
        val kind = kindNow(c)
        val key = presetKey(c, kind)
        // The screen keeps its draft only for this kind and preset, including across apps of the same kind.
        preview?.let { if (it.kind != kind || it.key != key) preview = null }
        val sum = combined(correction(c, car), trial ?: preset(c, key).gains)
        CarEq.set(on, sum)
        // System L-104: the bass lift for music only (an audio book's voice needs none)
        CarEq.bassLevel = net.prototux.aare.Settings(c).bassLevel && kind == Kind.MUSIC
        // into the kept log once it changes (24.11.2026: whether a preset sticks after a prompt could not be seen)
        val line = "sound for ${car.ifBlank { "any car" }}: filter ${if (on) "on" else "off"}, ${kind.key} preset $key " +
            "(${text(sum)} dB), measurement ${activeMeasure(c, car)}, bass lift ${if (CarEq.bassLevel) "on" else "off"}, playing ${playing ?: "-"}" +
            (if (handKind != null) ", kind by hand" else "")
        // while the bands are being shaped in Mate EQ: no line for each move (the saved preset gets its line)
        if (line != said && trial == null) { said = line; net.prototux.aare.DiagLog.add(line, area = "AUDIO") }
    }

    /** The two layers added, band by band, within the filter's range. */
    fun combined(correction: FloatArray, preset: FloatArray): FloatArray =
        FloatArray(10) { i -> (correction.getOrElse(i) { 0f } + preset.getOrElse(i) { 0f }).coerceIn(CarEq.MIN_DB.toFloat(), CarEq.MAX_DB.toFloat()) }

    /**
     * The old single curve per car (before the two layers): equal to a preset it was that preset, otherwise it was a
     * measurement (or set by hand) and is kept as one. Once per car.
     */
    private fun migrate(c: Context, car: String) {
        val p = prefs(c)
        val k = carKey(car)
        if (p.getBoolean("migrated:$k", false)) return
        p.edit().putBoolean("migrated:$k", true).apply()
        val old = net.prototux.aare.Settings(c).eqGains(car)
        if (old.all { it == 0f }) return
        // Only presets available in the legacy format can be recognised here.
        val preset = BUILT_IN.firstOrNull { it.key != "podcast" && it.gains.contentEquals(old) }
        if (preset != null) { if (!p.contains("legacy_preset")) p.edit().putString("legacy_preset", preset.key).apply(); return }
        val m = Measure(System.currentTimeMillis(), old.copyOf(), p.getString("target", "neutral") ?: "neutral")
        val a = JSONArray().put(JSONObject().put("id", m.id).put("g", json(m.gains)).put("target", m.target).put("name", ""))
        p.edit().putString("measures:$k", a.toString()).putLong("measure_on:$k", m.id).apply()
        android.util.Log.i(TAG, "old curve of ${car.ifBlank { "any car" }} kept as a measurement: ${text(old)}")
    }

    /**
     * System L-146, once: YouTube went by the audio book's curve (log 06.12.2026: "book preset own:… playing
     * com.google.android.youtube") - put to audio book by hand, as no rule could find it. An app Mate now sees as a film app
     * loses a choice of audio book or podcast by hand; a choice of music stays, as does any choice made later.
     */
    private fun migrateFilm(c: Context) {
        val p = prefs(c)
        if (p.getBoolean(FILM_MIGRATED, false)) return
        synchronized(this) {
            if (p.getBoolean(FILM_MIGRATED, false)) return
            val e = p.edit().putBoolean(FILM_MIGRATED, true)
            p.all.forEach { (key, value) ->
                if (!key.startsWith("kind:") || (value != Kind.BOOK.key && value != Kind.PODCAST.key)) return@forEach
                val pkg = key.removePrefix("kind:")
                if (autoKind(c, pkg) != Kind.FILM) return@forEach
                e.remove(key)
                net.prototux.aare.DiagLog.add("sound: $pkg is a film app now, its kind $value chosen by hand is removed", area = "AUDIO")
            }
            e.apply()
        }
    }

    private const val FILM_MIGRATED = "film_migrated"
    const val KEEP_MEASURES = 10
}
