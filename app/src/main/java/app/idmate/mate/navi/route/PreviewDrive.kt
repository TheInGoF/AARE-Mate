// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.navi.charge.ChargePlanner
import org.maplibre.spatialk.geojson.Position

/**
 * Energy and time from the actual plan over the chargers. Only the difference made by the chosen
 * pace is added to NaviWayTime, keeping the learned town delays and original ferry times.
 */
internal class PreviewDrive private constructor(
    val track: ChargePlanner.Track,
    private val metres: DoubleArray,
    private val extraS: DoubleArray,
) {
    val wh get() = track.wh.lastOrNull()
    fun seconds(roadS: Double) = (roadS + extraS.last()).coerceAtLeast(0.0)

    fun secondsAt(m: Double, roadS: Double): Double {
        val i = metres.binarySearch(m)
        val change = when {
            i >= 0 -> extraS[i]
            i == -1 -> 0.0
            -i > metres.size -> extraS.last()
            else -> {
                val end = -i - 1
                val fraction = (m - metres[end - 1]) / (metres[end] - metres[end - 1])
                extraS[end - 1] + fraction * (extraS[end] - extraS[end - 1])
            }
        }
        return (roadS + change).coerceAtLeast(0.0)
    }

    /** The same without any change of the time on [spans] (in metres, in order): there the time is known already. */
    fun without(spans: List<Pair<Double, Double>>): PreviewDrive {
        if (spans.isEmpty()) return this
        val out = DoubleArray(extraS.size)
        var k = 0
        for (i in 1..metres.lastIndex) {
            val a = metres[i - 1]; val b = metres[i]
            while (k < spans.size && spans[k].second <= a) k++
            var inside = 0.0; var j = k
            while (j < spans.size && spans[j].first < b) { inside += minOf(b, spans[j].second) - maxOf(a, spans[j].first); j++ }
            out[i] = out[i - 1] + (extraS[i] - extraS[i - 1]) * (if (b > a) (1 - inside / (b - a)).coerceIn(0.0, 1.0) else 1.0)
        }
        return PreviewDrive(track, metres, out)
    }

    companion object {
        /** ChargePlanner.track calls the speed function once per piece, in order, before sampling. */
        fun measure(points: Int, pace: (Double, Position, Double) -> Double,
                    trackAt: ((Double, Position, Double) -> Double) -> ChargePlanner.Track): PreviewDrive {
            val metres = DoubleArray(points.coerceAtLeast(1))
            val extraS = DoubleArray(metres.size)
            var i = 0
            val track = trackAt { m, p, base ->
                val kmh = pace(m, p, base)
                i++
                metres[i] = m
                extraS[i] = extraS[i - 1] + (m - metres[i - 1]) * 3.6 * (1.0 / kmh - 1.0 / base)
                kmh
            }
            return PreviewDrive(track, metres, extraS)
        }
    }
}
