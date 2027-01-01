// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The map server's collecting point (kartenserver/sammeln): what drivers know better than the map, anonymous - the charge
 * ratings (Navi L-003), signs the map has wrong (L-027) and the speeds really driven (L-083).
 */
internal object CollectingPoint {
    const val RATING = "bewertung"
    const val SIGN = "schild"
    const val PACE = "tempo"
    /** Asked, not told: the times learned on the ways of a route (Navi L-085). */
    const val TIMES = "zeiten"

    /** Taken and stored. */
    const val TAKEN = 201

    /** Sends [json] to the collection [what]; the server's answer, null without one (no net, no map server). Blocking. */
    fun post(context: Context, what: String, json: String): Int? = ask(context, what, json)?.first

    /** The same with what the server says to it. Blocking. */
    fun ask(context: Context, what: String, json: String): Pair<Int, String>? {
        val base = net.prototux.aare.Settings(context).mapServer.trimEnd('/').ifBlank { return null }
        return runCatching {
            NaviServer.client(context).newCall(Request.Builder().url("$base/sammeln/$what")
                .post(json.toRequestBody("application/json".toMediaType())).build()).execute().use { it.code to it.body.string() }
        }.getOrNull()
    }

    /** Whether it can go later: no answer, the server broken, or the gate does not know the device. Else it is refused for good. */
    fun later(answer: Int?): Boolean = answer == null || answer == 401 || answer >= 500
}
