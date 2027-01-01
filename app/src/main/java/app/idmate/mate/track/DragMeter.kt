// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import kotlin.math.sqrt

/** What is measured: from one speed to another, a distance from a standstill, the way to a standstill. */
internal enum class DragKind(val key: String, val from: Int, val to: Int) {
    TO_50("0-50", 0, 50), TO_100("0-100", 0, 100), FROM_80("80-120", 80, 120), FROM_100("100-200", 100, 200),
    /** From 100 km/h to the speed the car does not go beyond. */
    TO_TOP("100-top", 100, 0),
    EIGHTH("1/8", 0, 0), QUARTER("1/4", 0, 0), BRAKE("100-0", 100, 0);

    /** [a] is the better of two results: the shorter way to stop, the higher top speed, else the shorter time. */
    fun better(a: DragResult, b: DragResult?): Boolean = when {
        b == null -> true
        this == BRAKE -> a.metres < b.metres
        this == TO_TOP && kotlin.math.abs(a.endKmh - b.endKmh) > 2 -> a.endKmh > b.endKmh
        else -> a.seconds < b.seconds
    }
}

/** One measurement: its time, the way driven and the speed at its end. */
internal data class DragResult(val kind: DragKind, val seconds: Double, val metres: Double, val endKmh: Double)

/**
 * System L-156: the drag measurements out of the car's speed alone, started by driving off - nothing to press. Between two
 * reports the speed is taken to change evenly. A run ends when the driver lets off; what it reached until then counts.
 */
internal class DragMeter {
    private var t0 = Double.NaN      // the last report
    private var v0 = 0.0
    private var run: Run? = null
    private var brake: Brake? = null
    /** Driving off: the first report on the move, its way back to the standstill known only with the next. */
    private var launch: Launch? = null

    /** Stood until [t0] (all but: [v0] m/s), on the move at [t1] with [v1] m/s. */
    private class Launch(val t0: Double, val v0: Double, val t1: Double, val v1: Double)

    /** One uninterrupted acceleration; [start]: from a standstill, when. */
    private class Run(val start: Double?) {
        val passed = HashMap<Int, Double>()
        val wayAt = HashMap<Int, Double>()
        var way = 0.0
        var top = 0.0; var topAt = 0.0; var topWay = 0.0
        var speeds = true          // the speed still rises: from-to times count
        var eighth = false; var quarter = false
    }
    private class Brake(val since: Double) { var way = 0.0 }

    fun reset() { t0 = Double.NaN; run = null; brake = null; launch = null }

    /** The speed [v] m/s at [t] seconds: what was completed by it. */
    fun add(t: Double, v: Double): List<DragResult> {
        val out = ArrayList<DragResult>()
        val ta = t0; val va = v0
        if (!ta.isNaN() && t <= ta) return out
        t0 = t; v0 = v
        // no report for a while: nothing known about the time between, unless the speed stayed the same (some send nothing then)
        if (ta.isNaN() || (t - ta > GAP_S && va > STANDING && v > STANDING && kotlin.math.abs(v - va) > SAME)) { run = null; brake = null; launch = null; return out }
        launch?.let { l ->
            launch = null
            val a = (v - l.v1) / (t - l.t1)
            if (a > 0.3) {
                val start = (l.t1 - l.v1 / a).coerceIn(l.t0 - l.v0 / a, l.t1)
                run = Run(start)
                rise(start, 0.0, l.t1, l.v1, out)
            }
        }
        if (va <= STANDING && v > STANDING) { launch = Launch(ta, va, t, v); run = null }
        else if (launch == null && v > STANDING) {
            if (run == null && v > va + 0.1) run = Run(null).also { it.top = va; it.topAt = ta }
            run?.let { if (v < it.top - LET_OFF) run = null else rise(ta, va, t, v, out) }
        } else run = null
        slow(ta, va, t, v, out)
        return out
    }

    private fun rise(ta: Double, va: Double, tb: Double, vb: Double, out: ArrayList<DragResult>) {
        val r = run ?: return
        val dt = tb - ta
        if (dt <= 0) return
        val a = (vb - va) / dt
        fun wayIn(s: Double) = va * s + a * s * s / 2
        for (k in SPEEDS) {
            val x = k / 3.6
            if (va < x && vb >= x) {
                val s = (x - va) / a
                r.passed[k] = ta + s; r.wayAt[k] = r.way + wayIn(s)
                if (!r.speeds) continue
                if (r.start != null && (k == 50 || k == 100)) keep(if (k == 50) DragKind.TO_50 else DragKind.TO_100, r.start, 0.0, r, k, out)
                if (k == 120) r.passed[80]?.let { keep(DragKind.FROM_80, it, r.wayAt.getValue(80), r, k, out) }
                if (k == 200) r.passed[100]?.let { keep(DragKind.FROM_100, it, r.wayAt.getValue(100), r, k, out) }
            }
        }
        val step = wayIn(dt)
        if (r.start != null) for ((kind, m) in DISTANCES) {
            if (r.way < m && r.way + step >= m) {
                // m - way = va * s + a / 2 * s^2
                val left = m - r.way
                val s = if (kotlin.math.abs(a) < 0.01) left / va else (sqrt((va * va + 2 * a * left).coerceAtLeast(0.0)) - va) / a
                out += DragResult(kind, ta + s - r.start, m, (va + a * s) * 3.6)
            }
        }
        r.way += step
        if (vb > r.top + STEADY) { r.top = vb; r.topAt = tb; r.topWay = r.way }
        else if (tb - r.topAt >= TOP_HOLD_S) {
            // no faster for a while: this was the top; from here on only the distances still count
            if (r.speeds && r.top * 3.6 >= TOP_FROM_KMH) r.passed[100]?.takeIf { (r.top - 100 / 3.6) / (r.topAt - it) >= MIN_TOP_PULL }?.let {
                out += DragResult(DragKind.TO_TOP, r.topAt - it, r.topWay - r.wayAt.getValue(100), r.top * 3.6)
            }
            r.speeds = false
            if (r.start == null || r.way > DISTANCES.last().second) run = null
        }
    }

    private fun keep(kind: DragKind, since: Double, wayThen: Double, r: Run, k: Int, out: ArrayList<DragResult>) {
        val s = r.passed.getValue(k) - since
        // rolled up to it in traffic, not accelerated
        if ((kind.to - kind.from) / 3.6 / s < MIN_PULL) return
        out += DragResult(kind, s, r.wayAt.getValue(k) - wayThen, k.toDouble())
    }

    private fun slow(ta: Double, va: Double, tb: Double, vb: Double, out: ArrayList<DragResult>) {
        val x = 100 / 3.6
        val dt = tb - ta
        if (va >= x && vb < x) {
            val s = (va - x) / (va - vb) * dt
            brake = Brake(ta + s).also { it.way = (x + vb) / 2 * (dt - s) }
        } else brake?.let { b ->
            if (vb > va + 0.3) { brake = null; return }
            if (vb > STANDING) { b.way += (va + vb) / 2 * dt; lastSlowing = (va - vb) / dt; return }
            // stood before this report: the last slowing down carried on to the standstill
            val a = lastSlowing.takeIf { it > 1 } ?: (va / dt)
            val s = (va / a).coerceAtMost(dt)
            val whole = ta + s - b.since
            brake = null
            if (x / whole >= MIN_BRAKE) out += DragResult(DragKind.BRAKE, whole, b.way + va * s / 2, 0.0)
        }
        if (brake != null) lastSlowing = (va - vb) / dt
    }
    private var lastSlowing = 0.0

    private companion object {
        const val STANDING = 0.28        // 1 km/h
        const val LET_OFF = 0.8          // 3 km/h below the top: the driver let off
        const val STEADY = 0.28
        const val TOP_HOLD_S = 3.0
        const val TOP_FROM_KMH = 120
        const val GAP_S = 2.5
        const val SAME = 0.5
        const val MIN_PULL = 0.8         // m/s2 on average
        const val MIN_TOP_PULL = 0.5
        const val MIN_BRAKE = 4.0
        val SPEEDS = intArrayOf(50, 80, 100, 120, 200)
        val DISTANCES = listOf(DragKind.EIGHTH to 201.168, DragKind.QUARTER to 402.336)
    }
}
