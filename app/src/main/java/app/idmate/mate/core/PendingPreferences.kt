// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import android.content.SharedPreferences
import java.io.IOException

/** Apply only after all files have been verified. A failed commit can already have changed the in-memory values. */
internal class PendingPreferences {
    private val edits = linkedMapOf<SharedPreferences, MutableMap<String, Any?>>()

    fun put(prefs: SharedPreferences, key: String, value: Any?) {
        edits.getOrPut(prefs) { linkedMapOf() }[key] = value
    }

    fun commit() {
        val previous = linkedMapOf<SharedPreferences, Map<String, Any?>>()
        try {
            for ((prefs, values) in edits) {
                val old = prefs.all
                previous[prefs] = values.keys.associateWith { old[it] }
                write(prefs, values)
            }
        } catch (failure: Throwable) {
            for ((prefs, values) in previous) {
                runCatching { write(prefs, values) }.onFailure { failure.addSuppressed(it) }
            }
            throw failure
        }
    }

    private fun write(prefs: SharedPreferences, values: Map<String, Any?>) {
        val editor = prefs.edit()
        for ((key, value) in values) when (value) {
            null -> editor.remove(key)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is String -> editor.putString(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> throw IOException("Unknown preference type")
        }
        if (!editor.commit()) throw IOException("Cannot save preferences")
    }
}
