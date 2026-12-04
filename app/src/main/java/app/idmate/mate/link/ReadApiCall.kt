// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link

import android.content.Context
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * One call to IDmate's read API with the vehicle's access ([Link]) for parts of Mate outside this package (Navi L-057:
 * the route sent from IDmate's planner). Blocks - off the main thread. Null without an access, or for a path the server
 * does not know (404, an older IDmate).
 */
object ReadApiCall {
    @Throws(IOException::class)
    fun call(context: Context, path: String, post: String? = null, maxBytes: Int = 512 * 1024,
             /** How long the answer may take to begin (System L-128: the model data is built from a year of trips). */
             readTimeoutMs: Int = 15_000): String? {
        val link = Link.load(context) ?: return null
        val c = URL(link.url + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8_000; c.readTimeout = readTimeoutMs
            c.instanceFollowRedirects = false; c.useCaches = false
            c.setRequestProperty("Authorization", "Bearer " + link.token)
            c.setRequestProperty("Accept", "application/json")
            if (post != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(post.toByteArray(Charsets.UTF_8)) }
            }
            if (c.responseCode == 404) return null
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            // no more than the limit is read (System I-169: the whole answer was loaded before its size was looked at)
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { s ->
                val buf = ByteArray(16 * 1024)
                while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > maxBytes) throw IOException("answer too large") }
            }
            return out.toString(Charsets.UTF_8.name())
        } finally {
            c.disconnect()
        }
    }
}
