// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host

import android.content.Context

/**
 * The apps that refused this host (they accept Google's Android Auto only). [packages]: those of this run, observable,
 * so a shell can step over them when it picks the app of an area. [remember]/[refused]: kept across runs for the phone
 * app. An app that completes the handshake later (a later system lets us through) is taken off both ([forget]).
 */
object HostRejections {
    val packages = androidx.compose.runtime.mutableStateListOf<String>()

    /**
     * System I-013: the apps that refused Mate as their host (they let only Google's Android Auto in), kept, so the
     * phone app can say so beside them in the app list - before, they just did not open in the car.
     */
    fun remember(context: android.content.Context, pkg: String) {
        val p = context.getSharedPreferences("mate_apps", android.content.Context.MODE_PRIVATE)
        p.edit().putStringSet("refused", (p.getStringSet("refused", emptySet()).orEmpty() + pkg)).apply()
    }
    /** The app accepted this host: off the list of this run and the kept one. */
    fun forget(context: android.content.Context, pkg: String) {
        packages.remove(pkg)
        val p = context.getSharedPreferences("mate_apps", android.content.Context.MODE_PRIVATE)
        val kept = p.getStringSet("refused", emptySet()).orEmpty()
        if (pkg in kept) p.edit().putStringSet("refused", kept - pkg).apply()
    }
    fun refused(context: android.content.Context): Set<String> =
        context.getSharedPreferences("mate_apps", android.content.Context.MODE_PRIVATE).getStringSet("refused", emptySet()).orEmpty()

}
