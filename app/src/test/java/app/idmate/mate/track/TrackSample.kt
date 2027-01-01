// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import app.idmate.mate.core.GeoMath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A made-up track, nowhere in particular, for the tests and the preview pictures. */
internal object TrackSample {
    private val shape = (0..720).map { i ->
        val a = 2 * PI * i / 720
        val r = 320 + 90 * sin(2 * a) + 60 * cos(3 * a)
        r * 1.7 * cos(a) to r * sin(a)
    }
    private val at = DoubleArray(shape.size).also { for (i in 1 until it.size) it[i] = it[i - 1] + Math.hypot(shape[i].first - shape[i - 1].first, shape[i].second - shape[i - 1].second) }
    val METRES = at.last()

    fun place(d: Double): Pair<Double, Double> {
        val s = d.mod(METRES); val i = at.indexOfFirst { it >= s }.coerceAtLeast(1)
        val f = (s - at[i - 1]) / (at[i] - at[i - 1])
        val x = shape[i - 1].first + (shape[i].first - shape[i - 1].first) * f; val y = shape[i - 1].second + (shape[i].second - shape[i - 1].second) * f
        return 50.0 + y / GeoMath.M_PER_DEG to 10.0 + x / (GeoMath.M_PER_DEG * cos(Math.toRadians(50.0)))
    }

    /** A recording in its fifth lap, slower in the bends. */
    fun view(): TrackView {
        val s = TrackSession(emptyList(), mapOf(DragKind.TO_100 to DragResult(DragKind.TO_100, 5.41, 78.0, 100.0),
            DragKind.BRAKE to DragResult(DragKind.BRAKE, 2.9, 36.2, 0.0), DragKind.QUARTER to DragResult(DragKind.QUARTER, 13.62, 402.3, 168.0),
            DragKind.TO_TOP to DragResult(DragKind.TO_TOP, 11.8, 420.0, 181.0))) { 2450.0 }
        var d = 0.0; var t = 0.0; var v = 0.0
        while (d < 4.6 * METRES) {
            val lap = (d / METRES).toInt()
            val aim = 33 + 9 * sin(4 * PI * d / METRES) + 1.2 * lap - (if (lap == 3) 2.5 else 0.0)
            v += (aim - v).coerceIn(-1.2, if (v < 20) 0.8 else 0.55)
            val (la, lo) = place(d); s.speed(t, v); s.position(t, la, lo, v, 100.0); d += v * 0.2; t += 0.2
        }
        return s.view
    }
}
