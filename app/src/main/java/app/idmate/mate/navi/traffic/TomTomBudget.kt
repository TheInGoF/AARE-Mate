// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import android.content.Context
import androidx.core.content.edit
import okhttp3.Interceptor

/**
 * The day's budget of TomTom calls (17.11.2026: "Wir müssen auch die TomTom Daten begrenzen, dass wir nicht über die 2500
 * Aufrufe pro Tag kommen"). Every request to the gate's TomTom paths (/verkehr/traffic/...) that goes out to the net is
 * counted per calendar day; from the limit on none goes out until midnight - the map shows no traffic then and the
 * planning does without it. Answers are kept [KEEP_S] s (the HTTP cache), so the same tile or question does not go out
 * twice.
 *
 * Navi L-088 (02.01.2027: "TomTom so weit wie möglich aufbauen, aber eben auch die Token nicht überlasten"): TomTom has
 * two free allowances a day, 50,000 tiles and 2,500 other calls. Both were counted against the 2,500 together, and most
 * of it went to the flow's tiles - counted apart now, each with a reserve of its own ([Kind.limit]).
 */
internal object TomTomBudget {
    enum class Kind(val limit: Int) {
        /** The reports (jams, closures, works): one call for 60 km of road. */
        MESSAGES(2_000),
        /** The flow's tiles: the colours on the map, the slow stretches of the next km. */
        TILES(10_000),
    }

    /** From this many reports calls on the day is nearly spent: the whole way is asked less often ([tight]). */
    const val TIGHT = 1_500
    private const val KEEP_S = 180
    private const val PATH = "/verkehr/traffic/"

    /** What a request to the gate's TomTom path [path] counts as. */
    fun kindOf(path: String): Kind = if ("/tile/" in path) Kind.TILES else Kind.MESSAGES

    private fun prefs(c: Context) = c.getSharedPreferences("tomtom_budget", Context.MODE_PRIVATE)
    private fun today() = java.time.LocalDate.now().toString()

    /** The calls of [kind] gone out today. */
    fun usedToday(c: Context, kind: Kind): Int = prefs(c).let { if (it.getString("day", "") == today()) it.getInt(kind.name, 0) else 0 }
    fun exhausted(c: Context, kind: Kind) = usedToday(c, kind) >= kind.limit
    /** Whether the reports are to be asked for sparingly for the rest of the day. */
    fun tight(c: Context) = usedToday(c, Kind.MESSAGES) >= TIGHT

    /** The day's calls in one line, for the settings. */
    fun line(c: Context): String {
        val m = usedToday(c, Kind.MESSAGES); val t = usedToday(c, Kind.TILES)
        val text = when {
            m >= Kind.MESSAGES.limit -> net.prototux.aare.R.string.navi_traffic_budget_out
            t >= Kind.TILES.limit -> net.prototux.aare.R.string.navi_traffic_budget_tiles_out
            else -> net.prototux.aare.R.string.navi_traffic_budget
        }
        return c.getString(text, m, Kind.MESSAGES.limit, t, Kind.TILES.limit)
    }

    @Synchronized internal fun count(c: Context, kind: Kind) {
        val p = prefs(c); val d = today()
        val sameDay = p.getString("day", "") == d
        val n = if (sameDay) p.getInt(kind.name, 0) + 1 else 1
        p.edit { if (!sameDay) clear(); putString("day", d); putInt(kind.name, n) }
        if (n == kind.limit) net.prototux.aare.DiagLog.add("TomTom: the day's ${kind.limit} ${kind.name.lowercase(java.util.Locale.ROOT)} are used up - none until midnight", area = "NAVI")
    }

    /** Before the cache: over the budget, a TomTom request is not answered from the net (a cached answer still is). */
    fun gate(c: Context) = Interceptor { chain ->
        val r = chain.request(); val path = r.url.encodedPath
        if (PATH !in path || !exhausted(c, kindOf(path))) chain.proceed(r)
        else chain.proceed(r.newBuilder().cacheControl(okhttp3.CacheControl.FORCE_CACHE).build())  // 504 without a cached answer
    }

    /** On the network: counts what really goes out, and keeps TomTom's answers [KEEP_S] s. */
    fun counter(c: Context) = Interceptor { chain ->
        val r = chain.request(); val path = r.url.encodedPath
        if (PATH !in path) return@Interceptor chain.proceed(r)
        count(c, kindOf(path))
        chain.proceed(r).newBuilder().removeHeader("Pragma").header("Cache-Control", "public, max-age=$KEEP_S").build()
    }
}
