// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import app.idmate.mate.core.GeoMath

/** What Track's screen shows, as it was at [now] seconds into the recording. */
internal data class TrackView(
    val running: Boolean = false,
    val now: Double = 0.0,
    val speedKmh: Double? = null,
    val powerKw: Double? = null,
    val peakKw: Double = 0.0,
    val g: Double? = null,
    /** When the lap being driven began; null while the track is not known yet. */
    val lapSince: Double? = null,
    val laps: List<Lap> = emptyList(),
    val best: Lap? = null,
    /** Seconds behind (+) or ahead of (-) the best lap. */
    val delta: Double? = null,
    /** The track was driven on another day; its best time then. */
    val before: Double? = null,
    /** The line to draw: the best lap, or the way so far. */
    val line: List<TrackPoint> = emptyList(),
    val here: TrackPoint? = null,
    val drag: Map<DragKind, DragResult> = emptyMap(),
    val dragBest: Map<DragKind, DragResult> = emptyMap(),
)

/** One recording of Track, fed with the car's speeds and positions; its own clock in seconds. Plain sums, for the tests. */
internal class TrackSession(known: List<KnownTrack>, best: Map<DragKind, DragResult>, private val massKg: () -> Double) {
    private val finder = LapFinder(known)
    private val meter = DragMeter()
    private val power = RoadPower()
    private var compare: LapCompare? = null
    private val last = HashMap<DragKind, DragResult>()
    private val bests = HashMap(best)
    private var line: List<TrackPoint> = emptyList()
    private var lineAt = Double.NEGATIVE_INFINITY
    private var speedAt = Double.NEGATIVE_INFINITY
    var view = TrackView(running = true, dragBest = best)
        private set
    /** Outside temperature for the air's density. */
    var airC = 15.0
    /** The best values or the best lap changed: to be kept. */
    var changed = false

    val laps: List<Lap> get() = finder.laps
    val gate: TrackGate? get() = finder.gate
    /** The best lap of today and of the days before. */
    val bestLap: Lap? get() = (listOfNotNull(finder.track?.best) + finder.laps).minByOrNull { it.seconds }

    fun speed(t: Double, v: Double) {
        speedAt = t
        val done = meter.add(t, v)
        for (r in done) { last[r.kind] = r; if (r.kind.better(r, bests[r.kind])) { bests[r.kind] = r; changed = true } }
        power.speed(t, v)
        val w = power.watts(massKg(), airC)?.div(1000.0)
        view = view.copy(now = t, speedKmh = v * 3.6, powerKw = w, peakKw = maxOf(view.peakKw, w ?: 0.0), g = power.acceleration?.div(9.81),
            drag = if (done.isEmpty()) view.drag else last.toMap(), dragBest = if (done.isEmpty()) view.dragBest else bests.toMap())
    }

    /** A position; [own] is its speed, null unknown - used for the drag too while the car reports none. True: a lap was completed. */
    fun position(t: Double, lat: Double, lon: Double, own: Double?, height: Double?): Boolean {
        if (own != null && t - speedAt > OWN_SPEED_S) { val car = speedAt; speed(t, own); speedAt = car }
        // no speed at all: from the way between two positions, for the laps alone - too rough for the drag
        val v = own ?: view.speedKmh?.takeIf { t - speedAt <= OWN_SPEED_S }?.div(3.6) ?: between(t, lat, lon)
        if (t - speedAt > OWN_SPEED_S) view = view.copy(speedKmh = v * 3.6)
        val before = finder.laps.size
        val news = finder.add(t, lat, lon, v)
        val here = finder.last
        if (height != null && here != null) power.height(here.d, height)
        val lap = finder.laps.size > before
        if (lap && bestLap === finder.laps.last()) changed = true
        if (news) { compare = bestLap?.let { LapCompare(it) } }
        val best = bestLap
        if (news && best != null) line = best.points
        else if (best == null && t - lineAt > LINE_EVERY_S) { line = thin(finder.current()); lineAt = t }
        val since = finder.lapSince
        view = view.copy(now = t, lapSince = since, laps = if (lap) finder.laps.toList() else view.laps, best = best, before = finder.track?.best?.seconds,
            delta = if (since != null && here != null) compare?.delta(here, here.t - since) else null, line = line, here = here)
        return lap
    }

    private var place: DoubleArray? = null
    private var placeSpeed = 0.0
    private fun between(t: Double, lat: Double, lon: Double): Double {
        val (t0, lat0, lon0) = place ?: doubleArrayOf(t, lat, lon).also { place = it }
        // two positions shortly after one another (handed on late) give any speed: only over half a second and more
        if (t - t0 < 0.5) return placeSpeed
        placeSpeed = if (t - t0 > 5) 0.0 else GeoMath.metres(lat0, lon0, lat, lon) / (t - t0)
        place = doubleArrayOf(t, lat, lon)
        return placeSpeed
    }

    /** As many points as a line on the screen needs. */
    private fun thin(p: List<TrackPoint>): List<TrackPoint> {
        val every = (p.size + LINE_POINTS - 1) / LINE_POINTS
        return if (every <= 1) p else p.filterIndexed { i, _ -> i % every == 0 || i == p.size - 1 }
    }

    private companion object {
        const val LINE_POINTS = 800
        /** So long without a speed from the car: the positions' speed is taken. */
        const val OWN_SPEED_S = 3.0
        const val LINE_EVERY_S = 2.0
    }
}
