// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember

/** The combustion switch of the phone app (O99), followed while the car screen is on. */
@Composable
internal fun produceCombustion(context: Context): androidx.compose.runtime.State<Boolean> {
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val state = remember { mutableStateOf(prefs.getBoolean("combustion", false)) }
    androidx.compose.runtime.DisposableEffect(prefs) {
        val l = android.content.SharedPreferences.OnSharedPreferenceChangeListener { p, k -> if (k == "combustion") state.value = p.getBoolean(k, false) }
        prefs.registerOnSharedPreferenceChangeListener(l)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(l) }
    }
    return state
}
