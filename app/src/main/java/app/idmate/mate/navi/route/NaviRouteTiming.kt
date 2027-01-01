// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import java.util.Locale
import okhttp3.Interceptor
import org.json.JSONObject

/**
 * Where the time of a slow route request goes (Navi I-107, 06.12.2026: the preview of a 550 km trip came after 16 to
 * 58 s, short trips after 2 to 5 s): each request to Valhalla's /route that takes [SLOW_MS] or more is logged with what
 * was asked, the wait for the server's answer and the time its download took. The rest of a planning's time - reading
 * the answer on the device - shows against the line of [planned].
 */
internal object NaviRouteTiming {
    /** From this long on a route request and a planning are logged. */
    const val SLOW_MS = 3_000L
    private const val MAX_BODY = 16L * 1024 * 1024
    private const val PACKED = "X-Mate-Packed"

    /** What a request to /route asks for, from its body: the kind, the points and how far apart, the closures kept out. */
    fun what(body: String?): String {
        val json = body?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return "unread"
        val alternates = json.optInt("alternates", 0)
        val auto = json.optJSONObject("costing_options")?.optJSONObject("auto")
        val eco = auto?.has("top_speed") == true
        val byDistance = auto?.optDouble(USE_DISTANCE, 0.0) ?: 0.0
        val at = json.optJSONArray("locations")
        val n = at?.length() ?: 0
        val km = if (at == null || n < 2) 0.0 else {
            val a = at.optJSONObject(0); val b = at.optJSONObject(n - 1)
            if (a == null || b == null) 0.0 else GeoMath.metres(a.optDouble("lat"), a.optDouble("lon"), b.optDouble("lat"), b.optDouble("lon")) / 1000
        }
        val points = json.optJSONArray("exclude_locations")?.length() ?: 0
        val areas = json.optJSONArray("exclude_polygons")?.length() ?: 0
        return listOfNotNull(
            if (eco) "economical" else if (byDistance > 0) "distance weighed %.2f".format(Locale.ROOT, byDistance) else if (alternates > 0) "fastest with $alternates alternative(s)" else "fastest alone",
            "%d points, %.0f km straight".format(Locale.ROOT, n, km),
            if (points > 0 || areas > 0) "$points closure point(s) and $areas area(s) kept out" else null).joinToString(", ")
    }

    /** The log line of one request: [waitMs] until the server answered, [loadMs] for the download of [bytes] (unpacked). */
    fun asked(what: String, status: Int, waitMs: Long, loadMs: Long, bytes: Long, packed: String?): String =
        "route request (%s): %.1f s - the server's answer after %.1f s, its download %.1f s (%.1f MB unpacked, sent %s), status %d".format(Locale.ROOT,
            what, (waitMs + loadMs) / 1000.0, waitMs / 1000.0, loadMs / 1000.0, bytes / 1_048_576.0, packed ?: "plain", status)

    /**
     * The log line of one planning of the routes to choose from: the fastest with its alternatives ([routes] in all) and
     * the best and the shortest ([restMs]: the later of the two), asked side by side - read on the device by then.
     */
    fun planned(fastKm: Double, routes: Int, fastMs: Long, bestKm: Double?, shortKm: Double?, restMs: Long): String {
        fun km(v: Double?) = v?.let { "%.0f km".format(Locale.ROOT, it) } ?: "none"
        return "route: planned - fastest %.0f km (%d route(s)) there after %.1f s, best %s and shortest %s after %.1f s (the requests' own lines tell the server's part)"
            .format(Locale.ROOT, fastKm, routes, fastMs / 1000.0, km(bestKm), km(shortKm), restMs / 1000.0)
    }

    /** Times Valhalla's route requests; put last, so that the wait ends with the server's answer and not with a reader of it. */
    val interceptor = Interceptor { chain ->
        val req = chain.request()
        if (!req.url.encodedPath.endsWith("/route")) return@Interceptor chain.proceed(req)
        val t0 = android.os.SystemClock.elapsedRealtime()
        fun asking() = what(req.body?.let { b -> runCatching { okio.Buffer().also { b.writeTo(it) }.readUtf8() }.getOrNull() })
        val response = try { chain.proceed(req) } catch (e: java.io.IOException) {
            val ms = android.os.SystemClock.elapsedRealtime() - t0
            if (ms >= SLOW_MS) net.prototux.aare.DiagLog.add("route request (%s): no answer after %.1f s (%s)".format(Locale.ROOT, asking(), ms / 1000.0, e.javaClass.simpleName), area = "NAVI")
            throw e
        }
        val t1 = android.os.SystemClock.elapsedRealtime()
        // the whole answer fetched here (it stays for the readers after this one): the download told from the server's time
        val bytes = runCatching { response.peekBody(MAX_BODY).contentLength() }.getOrDefault(-1L)
        val t2 = android.os.SystemClock.elapsedRealtime()
        if (t2 - t0 >= SLOW_MS) net.prototux.aare.DiagLog.add(asked(asking(), response.code, t1 - t0, t2 - t1, bytes, response.header(PACKED)), area = "NAVI")
        response
    }

    /** On the network side: whether the answer came packed (gzip) - OkHttp unpacks it and drops the header that says so. */
    val packing = Interceptor { chain ->
        val response = chain.proceed(chain.request())
        if (!chain.request().url.encodedPath.endsWith("/route")) response
        else {
            val how = response.header("Content-Encoding") ?: "plain"
            // once a start and when it changes: a quick request leaves no line of its own (Navi I-119)
            if (response.isSuccessful && how != saidPacked) { saidPacked = how; net.prototux.aare.DiagLog.add("route requests: the map server sends its answers $how", area = "NAVI") }
            response.newBuilder().header(PACKED, how).build()
        }
    }
    @Volatile private var saidPacked: String? = null
}
