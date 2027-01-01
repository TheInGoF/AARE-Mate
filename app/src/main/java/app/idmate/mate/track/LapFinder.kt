// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import app.idmate.mate.core.GeoMath
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A place on the way: [t] seconds and [d] metres since the recording began, [v] m/s, [heading] the way's direction there. */
internal class TrackPoint(val t: Double, val lat: Double, val lon: Double, val v: Double, val d: Double, val heading: Double)

/** The line a lap begins and ends at: a place and the direction it is driven over in. */
internal class TrackGate(val lat: Double, val lon: Double, val heading: Double)

/** A lap driven, from gate to gate; its speeds in m/s. */
internal class Lap(val number: Int, val start: Double, val end: Double, val metres: Double, val points: List<TrackPoint>) {
    val seconds: Double get() = end - start
    val vMax: Double = points.maxOfOrNull { it.v } ?: 0.0
    val vMin: Double = points.minOfOrNull { it.v } ?: 0.0
    val vMean: Double get() = if (seconds > 0) metres / seconds else 0.0
}

/** A track driven before: its gate, and the best lap to compare with. */
internal class KnownTrack(val gate: TrackGate, val metres: Double, val best: Lap)

/**
 * System L-156 (01.01.2027: "er soll einfach die Strecke selber erkennen je Runde"): finds the laps in the positions, with
 * nothing to set. Coming back in the same direction to a place driven before closes the loop: the gate lies there, the lap
 * just driven is the first one, every later crossing ends the next. A track known from before has its gate at once.
 *
 * Plain numbers, no clock of its own: for the tests. Positions come once a second or oftener - at 180 km/h 50 m apart -
 * so places are compared with the way between two positions, and a crossing's time is worked out between them.
 */
internal class LapFinder(private val known: List<KnownTrack> = emptyList()) {
    private val way = ArrayList<TrackPoint>()
    /** Not yet sure: the way driven before was met at [old] (time there [oldT]), while at [at] now. */
    private class Meeting(val segment: Int, val oldT: Double, val oldD: Double, val gate: TrackGate, val at: TrackPoint)
    private var meeting: Meeting? = null
    private var lapStart = Double.NaN
    private var lapStartD = 0.0

    var gate: TrackGate? = null
        private set
    /** The track from before that is being driven again. */
    var track: KnownTrack? = null
        private set
    val laps = ArrayList<Lap>()

    /** When the lap being driven began; null before the first gate. */
    val lapSince: Double? get() = lapStart.takeUnless { it.isNaN() }
    val last: TrackPoint? get() = way.lastOrNull()
    /** The way of the lap being driven; before the first gate the whole way. */
    fun current(): List<TrackPoint> = if (lapStart.isNaN()) way.toList() else way.subList(firstAfter(lapStart), way.size).toList()

    /** The next position at [t] seconds, [v] m/s. True when a lap was completed or the gate found. */
    fun add(t: Double, lat: Double, lon: Double, v: Double): Boolean {
        val prev = way.lastOrNull()
        if (prev == null) { way += TrackPoint(t, lat, lon, v, 0.0, Double.NaN); return false }
        if (t <= prev.t) return false
        val step = GeoMath.metres(prev.lat, prev.lon, lat, lon)
        // standing: the position only trembles
        if (step < MIN_STEP_M) return false
        // a jump of the position (a tunnel, no reception): nothing to compare across it
        if (step > MAX_STEP_M) { way += TrackPoint(t, lat, lon, v, prev.d + step, Double.NaN); meeting = null; return false }
        val p = TrackPoint(t, lat, lon, v, prev.d + step, GeoMath.bearing(prev.lat, prev.lon, lat, lon))
        way += p
        if (gate == null && meeting == null && way.size > MAX_POINTS) way.subList(0, MAX_POINTS / 4).clear()
        val g = gate
        if (g != null) return crossed(g, prev, p)?.let { (at, d) -> gatePassed(at, d) } ?: false
        // a track from before: its gate counts from the first crossing on
        for (k in known) crossed(k.gate, prev, p)?.let { (at, d) ->
            gate = k.gate; track = k; meeting = null; lapStart = at; lapStartD = d; return true
        }
        return closeLoop(p)
    }

    /** The loop closed: met a place driven before, and the way goes on along the old one for [SURE_M]. */
    private fun closeLoop(p: TrackPoint): Boolean {
        val m = meeting
        if (m == null) { meeting = meet(p); return false }
        val near = nearest(p, m.segment, way.size - 1) { it.d - m.oldD < p.d - m.at.d + LOOK_AHEAD_M }
        if (near == null || near.second > SAME_WAY_M) { meeting = meet(p); return false }
        if (p.d - m.at.d < SURE_M) return false
        gate = m.gate; meeting = null
        lapStart = m.oldT; lapStartD = m.oldD
        return gatePassed(m.at.t, m.at.d)
    }

    private fun meet(p: TrackPoint): Meeting? {
        val (i, off, f) = nearest(p, 1, way.size - 1) { p.d - it.d >= MIN_LAP_M } ?: return null
        if (off > NEAR_M) return null
        val a = way[i - 1]; val b = way[i]
        return Meeting(i, a.t + (b.t - a.t) * timeShare(f, a.v, b.v), a.d + (b.d - a.d) * f,
            TrackGate(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f, b.heading), p)
    }

    /** The piece of the old way closest to [p] and driven in its direction: its end's index, the metres beside it, the share along it. */
    private fun nearest(p: TrackPoint, from: Int, to: Int, take: (TrackPoint) -> Boolean): Triple<Int, Double, Double>? {
        var best: Triple<Int, Double, Double>? = null
        for (i in from until to) {
            val a = way[i - 1]; val b = way[i]
            if (b.heading.isNaN()) continue
            if (!take(b)) break
            // far off (more than half a kilometre north or south): not worth the sums
            if (abs(b.lat - p.lat) > 0.005) continue
            if (turn(b.heading, p.heading) > SAME_HEADING) continue
            val (x, y) = GeoPlane(a).of(p.lat, p.lon)
            val (bx, by) = GeoPlane(a).of(b.lat, b.lon)
            val len2 = bx * bx + by * by
            if (len2 == 0.0) continue
            val f = ((x * bx + y * by) / len2)
            if (f < 0 || f > 1) continue
            val off = sqrt((x - bx * f).let { it * it } + (y - by * f).let { it * it })
            if (best == null || off < best.second) best = Triple(i, off, f)
        }
        return best
    }

    /** When and after how many metres [g] was driven over between two positions; null when it was not. */
    private fun crossed(g: TrackGate, a: TrackPoint, b: TrackPoint): Pair<Double, Double>? {
        if (!lapStart.isNaN() && b.d - lapStartD < MIN_LAP_M) return null
        if (turn(b.heading, g.heading) > SAME_HEADING) return null
        val plane = GeoPlane(g.lat, g.lon)
        val (ax, ay) = plane.of(a.lat, a.lon); val (bx, by) = plane.of(b.lat, b.lon)
        val ux = sin(Math.toRadians(g.heading)); val uy = cos(Math.toRadians(g.heading))
        val sa = ax * ux + ay * uy; val sb = bx * ux + by * uy
        if (sa >= 0 || sb < 0) return null
        val f = -sa / (sb - sa)
        val side = abs((ax + (bx - ax) * f) * uy - (ay + (by - ay) * f) * ux)
        if (side > GATE_HALF_M) return null
        return a.t + (b.t - a.t) * timeShare(f, a.v, b.v) to a.d + (b.d - a.d) * f
    }

    private fun gatePassed(at: Double, d: Double): Boolean {
        val g = gate ?: return false
        val inside = way.filter { it.t > lapStart && it.t < at }
        if (inside.isEmpty()) return false
        // from the gate to the gate: the lap's line is whole
        val points = listOf(TrackPoint(lapStart, g.lat, g.lon, inside.first().v, lapStartD, g.heading)) + inside +
            TrackPoint(at, g.lat, g.lon, inside.last().v, d, g.heading)
        laps += Lap(laps.size + 1, lapStart, at, d - lapStartD, points)
        lapStart = at; lapStartD = d
        // what lies before is kept in the laps
        way.subList(0, (firstAfter(at) - 1).coerceAtLeast(0)).clear()
        return true
    }

    private fun firstAfter(t: Double): Int = way.indexOfFirst { it.t >= t }.let { if (it < 0) way.size else it }

    companion object {
        /** No lap is shorter, and a place counts as driven before only this far back. */
        const val MIN_LAP_M = 300.0
        private const val MIN_STEP_M = 4.0
        private const val MAX_STEP_M = 400.0
        /** Without a lap the way is kept this far back: well over 40 km. */
        private const val MAX_POINTS = 12_000
        private const val NEAR_M = 15.0
        private const val SAME_WAY_M = 20.0
        private const val SURE_M = 80.0
        private const val LOOK_AHEAD_M = 200.0
        private const val GATE_HALF_M = 30.0
        private const val SAME_HEADING = 35.0

        /** The angle between two directions, 0 to 180. */
        fun turn(a: Double, b: Double): Double = abs(((a - b) % 360.0 + 540.0) % 360.0 - 180.0)

        /** The share of the time after the share [f] of the way, the speed going evenly from [v0] to [v1]. */
        fun timeShare(f: Double, v0: Double, v1: Double): Double {
            val mean = (v0 + v1) / 2
            val dv = v1 - v0
            if (mean <= 0.5 || abs(dv) < 0.05 * mean) return f
            // f * mean = v0 * s + dv / 2 * s^2
            val root = sqrt((v0 * v0 + 2 * dv * f * mean).coerceAtLeast(0.0))
            return ((root - v0) / dv).coerceIn(0.0, 1.0)
        }
    }
}

/** Metres east and north of a place. */
internal class GeoPlane(private val lat0: Double, private val lon0: Double) {
    constructor(p: TrackPoint) : this(p.lat, p.lon)
    private val east = GeoMath.M_PER_DEG * cos(Math.toRadians(lat0))
    fun of(lat: Double, lon: Double): Pair<Double, Double> = (lon - lon0) * east to (lat - lat0) * GeoMath.M_PER_DEG
}

/** The way of the best lap, followed as the lap is driven: how many seconds the lap being driven is ahead (-) or behind (+). */
internal class LapCompare(private val best: Lap) {
    private var at = 1

    /** At [p], [since] seconds into the lap; null off the best lap's way. */
    fun delta(p: TrackPoint, since: Double): Double? {
        val w = best.points
        if (w.size < 2) return null
        val from = w[(at - 1).coerceIn(0, w.size - 1)].d
        var hit = -1; var hitOff = OFF_M; var hitF = 0.0
        for (i in at until w.size) {
            val a = w[i - 1]; val b = w[i]
            if (a.d - from > AHEAD_M) break
            val plane = GeoPlane(a)
            val (x, y) = plane.of(p.lat, p.lon); val (bx, by) = plane.of(b.lat, b.lon)
            val len2 = bx * bx + by * by
            if (len2 == 0.0) continue
            val f = ((x * bx + y * by) / len2).coerceIn(0.0, 1.0)
            val off = sqrt((x - bx * f).let { it * it } + (y - by * f).let { it * it })
            if (off < hitOff) { hit = i; hitOff = off; hitF = f }
        }
        if (hit < 0) return null
        at = hit
        val a = w[hit - 1]; val b = w[hit]
        val then = a.t + (b.t - a.t) * LapFinder.timeShare(hitF, a.v, b.v) - best.start
        return since - then
    }

    private companion object { const val OFF_M = 30.0; const val AHEAD_M = 500.0 }
}
