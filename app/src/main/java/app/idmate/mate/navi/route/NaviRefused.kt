// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import org.maplibre.spatialk.geojson.Position

/**
 * The way back the driver did not take (Navi I-098, 04.12.2026, round a closed motorway by another navigation: "Jetzt sagt
 * er, dreh um, fahr wieder zurück auf die Route. Stell dich bitte bei den LKWs hinten an"): the route server knows no
 * traffic, so every new route led back to the road just left. A new route that is left again soon after it came was
 * refused - the next one is asked without the stretch of it the car did not drive, so it goes on the way the car goes.
 * Pure, for the tests.
 */
object NaviRefused {
    /** A new route left again within this time was refused, not missed. */
    const val REFUSE_MS = 5 * 60_000L
    /** The refused stretches stay out of the new routes this long. */
    const val KEEP_MS = 15 * 60_000L
    /** Points on the refused route this far beyond where the car left it. */
    private val AHEAD_M = doubleArrayOf(600.0, 1_500.0, 3_000.0)
    /** At most this many points kept in all (the route server takes 50 with the closures). */
    const val MAX = 12

    /** Points on [route] beyond where the car at [here] left it: the road it did not take. */
    fun points(route: List<Position>, here: Position): List<Position> {
        if (route.size < 2) return emptyList()
        val at = route.indices.minByOrNull { GeoMath.metres(route[it], here) } ?: return emptyList()
        val out = ArrayList<Position>()
        var m = 0.0; var next = 0
        for (i in at + 1 until route.size) {
            m += GeoMath.metres(route[i - 1], route[i])
            while (next < AHEAD_M.size && m >= AHEAD_M[next]) { out += route[i]; next++ }
            if (next == AHEAD_M.size) break
        }
        // only where the car is not on the way to them itself (it drives away from the route)
        return out.distinct().filter { GeoMath.metres(it, here) > 300.0 }
    }
}
