// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.search

import android.content.Context
import app.idmate.mate.link.ReadApiCall
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * Mate's places for IDmate's route planner (Navi L-065, IDMate L-018, 02.12.2026: "die Adressen, die ich im Tablet
 * eingestellt habe"): home, the lists and their places go to the server through the read API (`POST /places`) when they
 * change, and at the start of the navigation when they differ from what was sent or that was a day ago - the route tab
 * offers them. Only with an IDmate access. Of the visits only how many lately leaves the device, not when.
 */
object PlacesToIdmate {
    private const val PREFS = "places_idmate"
    /** Changes in a row (a new place, then its list) go as one. */
    private const val DELAY_S = 5L
    private const val DAY_MS = 24 * 3600_000L
    private val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "places-idmate").apply { isDaemon = true } }
    private var pending: ScheduledFuture<*>? = null

    /** The places changed: sent a few seconds later, off the main thread. */
    @Synchronized
    fun soon(context: Context) {
        val app = context.applicationContext ?: context
        pending?.cancel(false)
        pending = worker.schedule({ send(app) }, DELAY_S, TimeUnit.SECONDS)
    }

    /** Sends when the places differ from what was sent last, or that was a day ago. Blocks - off the main thread. */
    fun send(context: Context) {
        val body = json(Places.load(context)).toString()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val hash = body.hashCode()
        val now = System.currentTimeMillis()
        if (prefs.getInt("hash", 0) == hash && now - prefs.getLong("at", 0L) < DAY_MS) return
        runCatching { ReadApiCall.call(context, "/places", body) }
            // null: no IDmate access, or a server without the planner's places (older than 1.2.363) - asked again next time
            .onSuccess { if (it != null) prefs.edit().putInt("hash", hash).putLong("at", now).apply() }
            .onFailure { android.util.Log.w("MateNavi", "places to IDmate: ${it.message}") }
    }

    /** What the server gets: the lists (id, name) and the places, with how often each was visited in the last 30 days. */
    fun json(book: Places.Book, nowMillis: Long = System.currentTimeMillis()): JSONObject {
        val since = nowMillis - Places.RECENT_DAYS * 24L * 3600_000L
        return JSONObject()
            .put("categories", JSONArray().apply { book.categories.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) } })
            .put("places", JSONArray().apply { book.places.forEach { p ->
                put(JSONObject().put("name", p.name).put("address", p.address).put("lat", p.lat).put("lon", p.lon)
                    .put("category", p.category).put("home", p.home).put("pinned", p.pinned).put("uses", p.visits.count { it >= since }))
            } })
    }
}
