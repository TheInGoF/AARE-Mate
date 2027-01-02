// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import kotlin.math.cos
import kotlin.math.sin
import org.maplibre.spatialk.geojson.Position

/**
 * The car between two places, for the dashboard's map and Mate Navi's without a route (Navi I-126). The dashboard's (System I-150, 27.11.2026: "Es läuft immer nur ein bisschen mit und dann pausiert
 * das wieder … der Mini-Pfeil zeigt die ganze Zeit Richtung Norden"): each new place gives the speed and the direction
 * (from the move since the place before, where the stick sends no heading), and the car is carried on from it at that
 * speed in that direction until the next one - at most [AHEAD_MS], it may have stopped. Where a new place lies off the
 * carried-on one, the difference is taken out over [BLEND_MS], not jumped. A plain clock, no Android: for the tests.
 */
internal class CarMotion {
    private var fix: Position? = null
    private var fixAt = 0L
    private var speedMs = 0.0
    private var bearing: Double? = null
    /** The carried-on place's offset from the new fix at the time it came (degrees of lat/lon), taken out over [BLEND_MS]. */
    private var offLat = 0.0; private var offLon = 0.0
    /** How far ahead the car is carried on: half again the usual time between places (System I-151: the stick's come some
     *  seconds apart - carried on for 6 s only, the car stood, then jumped), between [AHEAD_MS] and [AHEAD_MAX_MS]. */
    private var aheadMs = AHEAD_MS

    /**
     * A new place [p] at [atMs] (uptime); [heading] the source's, null when it sends none; [measured] the speed the source
     * gives in m/s, null when it gives none (then the way between two places tells it). With a measured speed the car that
     * stops also stands on the map, it is not carried on past its place.
     */
    @Synchronized fun place(p: Position, heading: Double?, atMs: Long, measured: Double? = null) {
        val last = fix
        val standing = measured != null && measured <= MOVING_MS
        if (last != null && p.latitude == last.latitude && p.longitude == last.longitude && !(standing && speedMs > 0)) return
        val shownNow = atLocked(atMs)
        if (last != null && atMs > fixAt) {
            val d = GeoMath.metres(last, p)
            val dt = (atMs - fixAt) / 1000.0
            aheadMs = (0.7 * aheadMs + 0.3 * 1.5 * (atMs - fixAt)).toLong().coerceIn(AHEAD_MS, AHEAD_MAX_MS)
            if (d > JUMP_M) { speedMs = 0.0; offLat = 0.0; offLon = 0.0 }
            else {
                speedMs = if (dt > 0) (d / dt).coerceAtMost(MAX_MS) else speedMs
                if (d >= TURN_MIN_M) bearing = GeoMath.bearing(last, p)
                // what was shown against the new place: blended away
                shownNow?.let { (s, _) -> offLat = s.latitude - p.latitude; offLon = s.longitude - p.longitude }
            }
        }
        if (measured != null) speedMs = if (standing) 0.0 else measured.coerceAtMost(MAX_MS)
        if (heading != null && speedMs > MOVING_MS) bearing = heading
        fix = p; fixAt = atMs
    }

    /** Where to draw the car at [nowMs], and its direction; null before the first place. */
    @Synchronized fun at(nowMs: Long): Pair<Position, Double?>? = atLocked(nowMs)

    /** Whether [at] still changes at [nowMs]: false while the car stands - nothing to draw anew then. */
    @Synchronized fun moving(nowMs: Long): Boolean {
        if (fix == null) return false
        val since = nowMs - fixAt
        return since < BLEND_MS || (speedMs > MOVING_MS && bearing != null && since < aheadMs)
    }

    private fun atLocked(nowMs: Long): Pair<Position, Double?>? {
        val p = fix ?: return null
        val t = ((nowMs - fixAt).coerceIn(0, aheadMs)) / 1000.0
        val b = bearing
        var lat = p.latitude; var lon = p.longitude
        if (b != null && speedMs > MOVING_MS) {
            val d = speedMs * t
            lat += d * cos(Math.toRadians(b)) / M_PER_DEG
            lon += d * sin(Math.toRadians(b)) / (M_PER_DEG * cos(Math.toRadians(p.latitude)))
        }
        val keep = (1.0 - (nowMs - fixAt).toDouble() / BLEND_MS).coerceIn(0.0, 1.0)
        return Position(longitude = lon + offLon * keep, latitude = lat + offLat * keep) to b
    }

    companion object {
        /** Carried on no further than this past the last place (the car may have stopped, the stick fallen silent). */
        const val AHEAD_MS = 6_000L
        const val AHEAD_MAX_MS = 20_000L
        const val BLEND_MS = 1_000L
        /** Moves shorter than this give no direction (the place's own noise). */
        const val TURN_MIN_M = 8.0
        /** Further than this from the last place: no carrying on, the car is put there. */
        const val JUMP_M = 1_500.0
        const val MOVING_MS = 1.5
        private const val TURN_MS = 250.0
        private const val MAX_MS = 70.0
        private const val M_PER_DEG = 111_320.0

        /** The direction [from] turned towards [to] the short way round, most of it within [TURN_MS]; [dtMs] since the last step. */
        fun turned(from: Double, to: Double, dtMs: Long): Double {
            val d = (to - from + 540) % 360 - 180
            return (from + d * (1 - kotlin.math.exp(-dtMs / TURN_MS)) + 360) % 360
        }
    }
}
