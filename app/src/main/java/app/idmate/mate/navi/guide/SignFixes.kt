// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import android.content.Context
import androidx.core.content.edit
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.route.CollectingPoint
import org.json.JSONArray
import org.json.JSONObject

/**
 * A speed limit sign the map has wrong, corrected by the driver (Navi L-027): from this place on along [way] in the
 * direction [bearing] it says [new], the map says [old] (km/h, [NaviLimits.UNLIMITED], [old] 0: unknown to the map).
 */
internal data class SignFix(val id: String, val lat: Double, val lon: Double, val bearing: Int, val way: Long, val old: Int, val new: Int,
                            /** The collecting point has it, or is not to get it. */ val sent: Boolean = false,
                            /** Taken back, the collecting point still to be told. */ val gone: Boolean = false) {
    fun json(): JSONObject = JSONObject().put("lat", lat).put("lon", lon).put("richtung", bearing).put("weg", way)
        .put("alt", old).put("neu", new).put("kennung", id)

    companion object {
        /** Directions closer than this are the same one. */
        const val SAME_WAY_DEG = 60.0
        /** Degrees between two compass directions, 0..180. */
        fun turned(a: Double, b: Int): Double = Math.abs((a - b + 540.0) % 360.0 - 180.0)
    }
}

/**
 * The driver's corrected signs: kept here, so that Mate shows them right from now on, and sent to the map server's
 * collecting point (wish of 01.01.2027: "eine 3. Sammlung, die die Schilder-Korrektur sammeln soll. Falls man das bei OSM
 * mal aktualisieren möchte") - there they are looked through; nothing goes to OpenStreetMap by itself. Anonymous: the
 * sign's place, the way and the two values, no time and nothing of the device.
 */
internal object SignFixes {
    /** A correction this near the place of an earlier one on the same way means the same sign. */
    private const val SAME_SIGN_M = 300.0
    private const val KEEP = 300

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("sign_fixes", Context.MODE_PRIVATE)
    private val sender = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "sign-fixes") }

    private fun read(c: Context): List<SignFix> = runCatching {
        val a = JSONArray(prefs(c).getString("signs", "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o -> SignFix(o.getString("kennung"), o.getDouble("lat"), o.getDouble("lon"), o.getInt("richtung"),
            o.getLong("weg"), o.getInt("alt"), o.getInt("neu"), o.optBoolean("sent"), o.optBoolean("gone")) } }
    }.getOrDefault(emptyList())

    private fun write(c: Context, l: List<SignFix>) = prefs(c).edit {
        putString("signs", JSONArray(l.takeLast(KEEP).map { it.json().put("sent", it.sent).put("gone", it.gone) }).toString())
    }

    /** The corrections that hold. */
    fun list(c: Context): List<SignFix> = synchronized(this) { read(c).filter { !it.gone } }

    /**
     * The driver says the sign at [place] is [kmh]. Near an earlier correction that one is changed, or taken back when the
     * map was right after all; further on the map's own value ends the correction there, which is nothing to report.
     */
    fun choose(c: Context, place: NaviLimits.Place, kmh: Int) {
        synchronized(this) {
            val all = read(c)
            val same = all.firstOrNull { !it.gone && it.way == place.way && it.old == place.onMap && SignFix.turned(place.bearing.toDouble(), it.bearing) <= SignFix.SAME_WAY_DEG &&
                GeoMath.metres(it.lat, it.lon, place.at.latitude, place.at.longitude) <= SAME_SIGN_M }
            if (same?.new == kmh) return
            val mapRight = kmh == place.onMap
            val now = when {
                // never sent: simply gone
                same != null && mapRight && !same.sent -> null
                same != null && mapRight -> same.copy(new = same.old, sent = false, gone = true)
                same != null -> same.copy(new = kmh, sent = false)
                mapRight && all.none { !it.gone && it.way == place.way } -> return
                else -> SignFix(java.util.UUID.randomUUID().toString(), place.at.latitude, place.at.longitude, place.bearing, place.way, place.onMap, kmh, sent = mapRight)
            }
            write(c, all.filter { it !== same } + listOfNotNull(now))
        }
        flush(c)
    }

    /** Sends what waits, in the background; without the net it goes with the next correction or the next route. */
    fun flush(c: Context) {
        val app = c.applicationContext
        if (list(app).all { it.sent } && synchronized(this) { read(app).none { it.gone } }) return
        sender.execute {
            var sent = 0
            for (s in synchronized(this) { read(app) }.filter { !it.sent }) {
                val answer = CollectingPoint.post(app, CollectingPoint.SIGN, s.json().toString())
                if (CollectingPoint.later(answer)) break
                // refused for good counts as sent too, it would be refused again
                synchronized(this) { write(app, read(app).mapNotNull { if (it != s) it else if (it.gone) null else it.copy(sent = true) }) }
                if (answer == CollectingPoint.TAKEN) sent++
            }
            net.prototux.aare.DiagLog.add("corrected signs: $sent to the map server, ${synchronized(this) { read(app) }.count { !it.sent }} still waiting", area = "NAVI")
        }
    }
}
