// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * System L-147 V3 (06.12.2026: "jede Bedienung in höchstens 3–5 Taps"): the playlists and albums of Mate Musik heard
 * last, newest first, kept on the device. The car screen offers them above its audio tile (a swipe up), one tap plays
 * one again - three taps instead of six through the lists. Only Mate Musik's own lists: other apps tell nothing
 * reliable about what was heard.
 */
object MusicRecent {
    /** One list heard: its id in Mate Musik's tree ("pl:<key>" a playlist, "al:<key>" an album) and its name. */
    data class Item(val id: String, val title: String) {
        val album: Boolean get() = id.startsWith("al:")

        /** What plays it: a playlist mixed (as its "Zufällige Wiedergabe"), an album from its start (as a wish by voice). */
        val playId: String get() = if (album) "at:" + id.substring(3) + ":0" else "sh:" + id.substring(3)
    }

    /** How many are kept; the car screen shows [SHOWN] of them. */
    const val KEPT = 5
    const val SHOWN = 4
    private const val PREFS = "mate_music_recent"

    private val _lists = MutableStateFlow<List<Item>>(emptyList())
    private var loaded = false

    /** The lists heard last, newest first (read from the device the first time). */
    fun lists(context: Context): StateFlow<List<Item>> {
        if (!loaded) { loaded = true; _lists.value = read(context) }
        return _lists
    }

    /**
     * The list or album an id of Mate Musik's tree belongs to: a playlist for its mix, one of its titles or itself
     * ("sh:", "tr:", "pl:"), an album for one of its titles or itself ("at:", "al:"); null for anything else (an artist's
     * mix, a genre, a search, the statistics).
     */
    @JvmStatic
    fun listIdOf(id: String): String? {
        val p = id.split(':')
        if (p.size < 2 || p[1].isBlank()) return null
        return when (p[0]) {
            "sh", "tr", "pl" -> "pl:" + p[1]
            "at", "al" -> "al:" + p[1]
            else -> null
        }
    }

    /** [listId] was heard: it comes first, once; the oldest beyond [KEPT] go. */
    @JvmStatic
    fun played(context: Context, listId: String, title: String?) {
        if (title.isNullOrBlank() || listIdOf(listId) != listId) return
        val now = listOf(Item(listId, title.trim())) + lists(context).value.filter { it.id != listId }
        _lists.value = now.take(KEPT)
        write(context, _lists.value)
    }

    /** Plays [item] in Mate Musik: false when Mate Musik does not run yet (it is started by opening it). */
    @VisibleForTesting
    internal var player: (String) -> Boolean = { MusicService.playList(it) }

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /**
     * Plays [item] again. Mate Musik running: the screen stays as it is, the bar names what plays. Not running yet: it is
     * opened ([openMusic]) and plays as soon as it is there, as a wish by voice does.
     */
    fun play(context: Context, item: Item, openMusic: () -> Unit) {
        played(context, item.id, item.title)
        if (player(item.playId)) return
        openMusic()
        main.postDelayed({ player(item.playId) }, 2500)
    }

    @VisibleForTesting
    internal fun clear(context: Context) {
        _lists.value = emptyList()
        loaded = true
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun read(context: Context): List<Item> = runCatching {
        val a = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lists", "[]"))
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val id = o.optString("id"); val title = o.optString("title")
            if (listIdOf(id) == id && title.isNotBlank()) Item(id, title) else null
        }.take(KEPT)
    }.getOrDefault(emptyList())

    private fun write(context: Context, list: List<Item>) {
        val a = JSONArray(list.map { JSONObject().put("id", it.id).put("title", it.title) })
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lists", a.toString()).apply()
    }
}
