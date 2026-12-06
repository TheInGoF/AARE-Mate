// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.concurrent.CopyOnWriteArrayList

/**
 * System L-147 V4: the releases as the tests have them - a fixed answer for the newest version ([version], or [code] when
 * that is no success) and a few bytes for its APK, never a request into the network. [asked]: every address asked for.
 */
internal class FakeReleases(val version: String = "99.0.0", private val code: Int = 200) {
    val asked = CopyOnWriteArrayList<String>()
    val apkUrl = "https://releases.test/mate-$version.apk"

    private val latest = """{"tag_name": "v$version", "assets": [{"name": "mate-$version.apk", "size": 12, "browser_download_url": "$apkUrl"}]}"""

    val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        asked += url
        val apk = url == apkUrl
        val body = if (apk) "not an apk".toResponseBody("application/octet-stream".toMediaType())
            else latest.toResponseBody("application/json".toMediaType())
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (apk) 200 else code)
            .message(if (apk || code == 200) "OK" else "Error").body(body).build()
    }.build()

    /** Whether the APK was asked for: the download started. */
    val downloaded: Boolean get() = asked.contains(apkUrl)
}
