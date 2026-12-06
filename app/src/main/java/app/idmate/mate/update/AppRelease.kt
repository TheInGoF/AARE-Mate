// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.update

import org.json.JSONObject

/** A published version of Mate: its number without the "v", where its APK lies and how large that is (bytes, 0 = not told). */
data class AppRelease(val version: String, val apkUrl: String, val size: Long)

/** What a release says and how two version numbers compare (System L-144); nothing here touches the device. */
object AppReleases {
    /** Where the newest release is told: public, read without any key. */
    const val LATEST = "https://api.github.com/repos/TheInGoF/AARE-Mate/releases/latest"

    /**
     * The release in GitHub's answer ("tag_name": "v2.5.59", "assets": [{"name": "mate-2.5.59.apk", "size": …,
     * "browser_download_url": …}]); null when the answer has no version or no APK.
     */
    fun parse(json: String): AppRelease? = runCatching {
        val o = JSONObject(json)
        val version = o.optString("tag_name").trim().removePrefix("v")
        if (numbers(version).isEmpty()) return null
        val assets = o.optJSONArray("assets") ?: return null
        val apks = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
            .filter { it.optString("name").endsWith(".apk", ignoreCase = true) && it.optString("browser_download_url").startsWith("https://") }
        // Mate's own APK first, should a release ever carry more than one
        val apk = apks.firstOrNull { it.optString("name").startsWith("mate-") } ?: apks.firstOrNull() ?: return null
        AppRelease(version, apk.optString("browser_download_url"), apk.optLong("size", 0L).coerceAtLeast(0L))
    }.getOrNull()

    /**
     * The numbers of a version: "v2.5.59" and "2.5.59-3-gabc123-dev" (a build at the desk) are both 2, 5, 59; a name
     * without numbers in front gives none.
     */
    fun numbers(version: String): List<Int> {
        val lead = Regex("""^\d+(\.\d+)*""").find(version.trim().removePrefix("v"))?.value ?: return emptyList()
        return lead.split('.').map { it.toIntOrNull() ?: Int.MAX_VALUE }
    }

    /** Below 0 when [a] is the older one, 0 when both are the same, above 0 when [a] is newer: by numbers, 2.5.60 > 2.5.9. */
    fun compare(a: String, b: String): Int {
        val x = numbers(a); val y = numbers(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    /** Whether [candidate] is a newer version than the [installed] one. */
    fun isNewer(candidate: String, installed: String): Boolean = compare(candidate, installed) > 0

    /** The part of a download that is done, in percent (0 when the size is not known). */
    fun percent(done: Long, total: Long): Int = if (total <= 0L) 0 else (done * 100 / total).toInt().coerceIn(0, 100)
}
