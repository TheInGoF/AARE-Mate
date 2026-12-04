// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.music

import android.content.Context
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Every mix drawn anew, weighted by what was heard (System L-133, 04.12.2026: "Ich halte von dieser harten Sperre eigentlich
 * nichts, aber ... dann sollte er mal gucken, wie oft hat er welche Lieder vielleicht gespielt in letzter Zeit ... und die am
 * häufigst wiedergegebenen Lieder nicht ganz so oft untermischen ... Quasi wie ein Key-Generator, der bei jedem Mal einen
 * neuen Key generiert"). Before (I-145) each list had one round in a fixed order kept on the device: the song the last trip
 * ended in opened the next mix again, the lists of the statistics (favourites, moods, an artist, a genre) had no memory at
 * all, and nothing kept one band's songs apart.
 *
 * Now Mate keeps a history of the songs heard for each mix (a list, the favourites, an artist ...): when (counted in songs
 * heard in it since) and how often lately (a count that halves every [HALF_DAYS] days). What was heard elsewhere - another
 * list, an album, a song asked for - does not count against a song in this mix (System L-134, 04.12.2026: "wenn ich jetzt
 * 1, 2 Tote-Hosen- und Blink-182-Playlists höre, dann werden mir diese Bands in meiner Favoriten-Playlist nicht mehr
 * gezeigt ... Eher Richtung schlecht"); only the [NOW] songs heard last, wherever, do not come again at once. A mix is a weighted draw without putting back over the whole
 * list - a song's chance grows with the songs heard since it came, falls with how often it came lately and with how often it
 * is skipped; never heard counts as long ago. Only the songs heard just now (a tenth of the list's length) wait at the very
 * end. Then one artist's songs are moved apart.
 */
object MusicMix {
    private const val PREFS = "music_mix"
    private const val HALF_DAYS = 30.0
    /** Songs heard within this share of the list's length come at the very end of a mix. */
    private const val JUST = 0.1
    /** One artist's songs: this many others between them where the list allows, found among the next [LOOK]. */
    private const val APART = 6
    private const val LOOK = 30
    /** The songs heard last anywhere, kept from the front of every mix. */
    private const val NOW = 10

    class Song(val key: String, val artist: String?)

    /** A song as it was heard last: [seq] the count of songs heard up to it, [heat] how often lately as of [at] (ms). */
    class Past(val seq: Long, val heat: Double, val at: Long) {
        fun heatAt(now: Long): Double = heat * 0.5.pow(max(0L, now - at) / (HALF_DAYS * 86_400_000.0))
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also { if (!it.contains("seq")) fromRounds(c, it) }

    /**
     * [key] came - played, or skipped - in the mix [scope] (null: not in a mix): counted once however often it is told in a
     * row (half a minute in, then at its end).
     */
    @Synchronized @JvmOverloads
    fun heard(c: Context, scope: String?, key: String, now: Long = System.currentTimeMillis()) {
        val p = prefs(c)
        val e = p.edit()
        e.putString("now", (listOf(key) + (p.getString("now", null)?.split('\n').orEmpty() - key)).take(NOW).joinToString("\n"))
        if (scope != null && p.getString("last:$scope", null) != key) {
            val seq = p.getLong("seq:$scope", 0) + 1
            val heat = (past(p.getString("k:$scope $key", null))?.heatAt(now) ?: 0.0) + 1
            e.putLong("seq:$scope", seq).putString("last:$scope", key).putString("k:$scope $key", "$seq|$heat|$now")
        }
        e.apply()
    }

    /** [items] of the mix [scope] in a newly drawn order; those without a key, or a second time in the list, at the end. */
    @Synchronized @JvmOverloads
    fun <T> order(c: Context, scope: String, items: List<T>, key: (T) -> String?, artist: (T) -> String?,
                  rnd: java.util.Random = java.security.SecureRandom(), now: Long = System.currentTimeMillis()): List<T> {
        val p = prefs(c)
        val byKey = LinkedHashMap<String, T>()
        val rest = ArrayList<T>()
        for (m in items) { val k = key(m); if (k == null || byKey.containsKey(k)) rest += m else byKey[k] = m }
        val past = HashMap<String, Past>()
        for (k in byKey.keys) past(p.getString("k:$scope $k", null))?.let { past[k] = it }
        val songs = byKey.map { Song(it.key, artist(it.value)) }
        val justNow = p.getString("now", null)?.split('\n').orEmpty()
        return order(songs, past, p.getLong("seq:$scope", 0), now, { MusicStats.skipRate(c, it) }, rnd, justNow).map { byKey.getValue(it) } + rest
    }

    /**
     * The keys of [songs] in a newly drawn order; [seq] the count of songs heard in this mix so far, [skip] a song's share of
     * skips, [justNow] the songs heard last anywhere (newest first). Pure.
     */
    fun order(songs: List<Song>, past: Map<String, Past>, seq: Long, now: Long, skip: (String) -> Double, rnd: java.util.Random,
              justNow: List<String> = emptyList()): List<String> {
        val n = songs.size
        if (n == 0) return emptyList()
        val heat = songs.associate { it.key to (past[it.key]?.heatAt(now) ?: 0.0) }
        val mean = heat.values.average()
        val just = ArrayList<Song>()
        // heard just now elsewhere: after the drawn ones, the newest last - unless that is most of a short list
        val elsewhere = if (n > 3 * justNow.size) justNow.reversed() else emptyList()
        val late = ArrayList<Song>()
        val drawn = ArrayList<Pair<Double, Song>>()
        for (s in songs) {
            val was = past[s.key]
            // how long ago in songs, as a share of the list: 0 just now, 1 a whole list's length ago
            val ago = if (was == null) 1.0 else min(1.0, max(0L, seq - was.seq).toDouble() / n)
            if (ago < JUST && n > 2) { just += s; continue }
            if (s.key in elsewhere) { late += s; continue }
            val recent = if (was == null) 1.0 else max(0.0, (ago - JUST) / (1 - JUST)).pow(2)
            val often = ((1 + mean) / (1 + heat.getValue(s.key))).pow(0.7).coerceIn(0.3, 2.0)
            val w = max(1e-6, recent * often * (1 - 0.8 * skip(s.key).coerceIn(0.0, 1.0)))
            // weighted draw without putting back: the largest of u^(1/w) first
            drawn += ln(max(Double.MIN_VALUE, rnd.nextDouble())) / w to s
        }
        drawn.sortByDescending { it.first }
        just.sortBy { past.getValue(it.key).seq }
        late.sortBy { elsewhere.indexOf(it.key) }
        return (apart(drawn.map { it.second }) + late + just).map { it.key }
    }

    /** One artist's songs moved apart: the next song is the first of the coming [LOOK] whose artist did not just play. Pure. */
    fun apart(order: List<Song>): List<Song> {
        fun name(s: Song) = s.artist?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val gap = min(APART, order.mapNotNull { name(it) }.distinct().size - 1)
        if (gap < 1) return order
        val left = ArrayList(order)
        val out = ArrayList<Song>(order.size)
        val last = ArrayDeque<String?>()
        while (left.isNotEmpty()) {
            var at = 0
            for (i in 0 until min(LOOK, left.size)) { val a = name(left[i]); if (a == null || a !in last) { at = i; break } }
            val s = left.removeAt(at)
            out += s
            last.addLast(name(s)); if (last.size > gap) last.removeFirst()
        }
        return out
    }

    private fun past(v: String?): Past? = v?.split('|')?.takeIf { it.size == 3 }?.let {
        Past(it[0].toLongOrNull() ?: return null, it[1].toDoubleOrNull() ?: return null, it[2].toLongOrNull() ?: return null)
    }

    /** Once: what the rounds of before (I-145, "music_shuffle") knew as heard starts each list's history, the newest last. */
    private fun fromRounds(c: Context, p: android.content.SharedPreferences) {
        val old = c.getSharedPreferences("music_shuffle", Context.MODE_PRIVATE)
        fun strings(json: Any?): List<String> = runCatching {
            val a = org.json.JSONArray(json as String); (0 until a.length()).map { a.getString(it) }
        }.getOrDefault(emptyList())
        val newest = strings(old.all["recent"]).reversed()
        val now = System.currentTimeMillis()
        val e = p.edit().putBoolean("seq", true)
        for ((k, v) in old.all) {
            if (!k.startsWith("h:")) continue
            val heard = strings(v)
            val scope = "l:" + k.substring(2)
            var seq = 0L
            for (s in heard.filter { it !in newest } + newest.filter { it in heard }) e.putString("k:$scope $s", "${++seq}|1.0|$now")
            e.putLong("seq:$scope", seq)
        }
        e.apply()
        old.edit().clear().apply()
    }
}
