// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.idmate.mate.navi.route.NaviTrack
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.spatialk.geojson.Position

// The car gliding along the route between two positions, with the camera following it.

private const val BEARING_DAMPING_MS = 700.0
private const val CAMERA_BEHIND_M = 40.0
/** How old a position is when it reaches the map (the car's GPS and the way to the tablet), seconds. */
private const val FIX_AGE_S = 0.3
/** At most this far ahead of the newest position, metres. */
private const val MAX_LEAD_M = 60.0
/** A car behind its glide by less than this waits for it; more and it goes back. */
private const val BACK_M = 12.0
/** N6: how far ahead the camera looks when the car is too fast for the coming curve (it goes on straight, likely). */
private const val CAMERA_NEAR_M = 30.0
/** The car between two positions: it glides along the [track] from where it is shown to the newest position. */
internal class Glide(private val track: NaviTrack) {
    /** For the log line: "simulated" in a test drive (the picture tool looks for it), else "live". */
    var label = "simulated"
    class Pose(val point: Position, val heading: Double, val cameraBearing: Double)
    private var fromS = -1.0
    private var toS = -1.0
    private var start = 0L
    private var span = 1000L
    private var last = 0L
    private var shownS = -1.0
    private var cam: Double? = null
    private var lastAt = 0L
    var speedMs: Double? = null
        private set
    /** The car's real speed for the camera (N6), set by the screen each frame (the simulation runs faster). */
    var cameraSpeedMs: Double? = null
    private var lastInto: Boolean? = null
    private var intoNow = true
    /** The estimate over several positions (a single one jumps with the simulation's uneven steps). */
    var smoothSpeedMs: Double? = null
        private set
    private var fixes = 0
    private var frames = 0
    private var meters = 0.0
    private var maxStep = 0.0
    private var maxTurn = 0.0
    private var since = 0L
    private var prev: Pose? = null

    /** The newest position as it came, along the track (the speed is measured between these, not between targets). */
    private var rawS = -1.0

    fun next(lat: Double, lon: Double, now: Long) {
        fixes++
        val s = track.project(lat, lon)
        // the speed along the line between two positions, for a position source that does not tell it (the simulation)
        if (last > 0 && rawS >= 0 && now > last) {
            speedMs = ((s - rawS) / ((now - last) / 1000.0)).coerceAtLeast(0.0)
            smoothSpeedMs = smoothSpeedMs?.let { it + (speedMs!! - it) * 0.25 } ?: speedMs
        }
        if (last > 0) span = (now - last).coerceIn(100L, 2000L)
        last = now
        rawS = s
        // 24.11.2026 ("unser Live-Standort hängt halt 20 Meter hinterher auf der Map"): gliding to the newest position over the
        // time until the next one, the car was always one position behind (about a second: 15 m at 50 km/h, 30 m at 100) -
        // and the position itself is a moment old. Now it glides to where the car will be when the next position comes.
        val lead = ((smoothSpeedMs ?: 0.0) * (span / 1000.0 + FIX_AGE_S)).coerceIn(0.0, MAX_LEAD_M)
        val target = minOf(s + lead, track.length)
        fromS = if (shownS >= 0) shownS else s
        // a car slower than foreseen: the car waits on its line instead of running back a few metres (only a clear gap goes back)
        toS = if (target < fromS && fromS - target < BACK_M) fromS else target
        start = now
    }

    fun at(now: Long): Pose? {
        if (toS < 0) return null
        val t = ((now - start).toDouble() / span).coerceIn(0.0, 1.0)
        val s = fromS + (toS - fromS) * t
        shownS = s
        val heading = track.heading(s)
        // the camera turns calmly towards the way ahead (wish "die karte wackelt")
        // the map's direction over a long stretch, 40 m behind to 80 m ahead: a short jog (Verschwenkung) barely turns it;
        // N6: into a coming curve from the next 100 m when the speed fits it, else the road close ahead only
        val curve = ((track.bearing(s + 10.0, s + NaviCamera.AHEAD_M) - heading + 540) % 360) - 180
        val into = NaviCamera.intoCurve(curve, cameraSpeedMs, intoNow)
        intoNow = into
        if (into != lastInto && Math.abs(curve) >= 20) {
            lastInto = into
            android.util.Log.i("MateNavi", "camera: %s, curve %.0f° in 100 m at %.0f km/h".format(if (into) "into the curve" else "close ahead (too fast)",
                curve, (cameraSpeedMs ?: 0.0) * 3.6))
        }
        val target = if (into) track.bearing(s - CAMERA_BEHIND_M, s + NaviCamera.AHEAD_M)
            else track.bearing(s - CAMERA_BEHIND_M, s + CAMERA_NEAR_M)
        val dt = if (lastAt == 0L) 0L else now - lastAt
        lastAt = now
        val c = cam ?: target
        val d = ((target - c + 540) % 360) - 180
        cam = (c + d * (1 - Math.exp(-dt / BEARING_DAMPING_MS)) + 360) % 360
        return Pose(track.at(s), heading, cam!!)
    }

    /** Every 5 s in the log: moves and positions per second, metres per move, largest turn of the map per move. */
    fun measure(now: Long, p: Pose) {
        prev?.let { q ->
            val m = Math.hypot((p.point.latitude - q.point.latitude) * 111_320.0,
                (p.point.longitude - q.point.longitude) * 111_320.0 * Math.cos(Math.toRadians(p.point.latitude)))
            meters += m; if (m > maxStep) maxStep = m
            val turn = Math.abs(((p.cameraBearing - q.cameraBearing + 540) % 360) - 180); if (turn > maxTurn) maxTurn = turn
        }
        prev = p; frames++
        if (since == 0L) since = now
        if (now - since >= 5000) {
            android.util.Log.i("MateNavi", "glide ($label): %.1f moves/s, %.1f positions/s, %.2f m per move, largest %.2f m, largest map turn %.2f°".format(
                frames * 1000.0 / (now - since), fixes * 1000.0 / (now - since), meters / frames, maxStep, maxTurn))
            frames = 0; fixes = 0; meters = 0.0; maxStep = 0.0; maxTurn = 0.0; since = now
        }
    }
}
