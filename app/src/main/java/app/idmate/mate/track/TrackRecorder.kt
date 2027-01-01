// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import aap_protobuf.service.sensorsource.message.SensorTypeOuterClass.SensorType
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.SystemClock
import app.idmate.mate.navi.guide.NaviLiveLocation
import app.idmate.mate.navi.vehicle.EnergyModel
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import net.prototux.aare.DiagLog
import net.prototux.aare.Settings
import net.prototux.aare.car.CarData

/**
 * System L-156, Track: records from the press on "start" until the one on "stop" - also while another app is in front -
 * with the car's own speed and position; without a car (the screen on the tablet) the tablet's GPS gives both. Everything
 * runs on one background thread; the screen reads [view]. It ends by itself after [IDLE_MIN] minutes without moving.
 */
@SuppressLint("StaticFieldLeak") // the application's context
internal object TrackRecorder {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val _view = MutableStateFlow(TrackView())
    val view: StateFlow<TrackView> get() = _view

    private var context: Context? = null
    private var store: TrackStore? = null
    private var session: TrackSession? = null
    private var jobs: List<Job> = emptyList()
    @Volatile private var startedNs = 0L
    private val speedRate = Rate(); private val placeRate = Rate()
    private var movedAt = 0.0

    /** Seconds into the recording, as [TrackView.now] counts them. */
    fun now(): Double = (SystemClock.elapsedRealtimeNanos() - startedNs) / 1e9

    /** When the position was taken, not when it got here; null: from before the recording (the last one known). */
    private fun at(l: Location): Double? =
        if (l.elapsedRealtimeNanos == 0L) now() else ((l.elapsedRealtimeNanos - startedNs) / 1e9).takeIf { it >= 0 }?.coerceAtMost(now())

    private val speeds = CarData.Listener { state, changed ->
        if (CarData.Kind.SPEED in changed) state.speed?.value?.metersPerSecond?.let { v ->
            val t = now()
            scope.launch { speedRate.add(t); moving(t, v.toDouble()); session?.speed(t, v.toDouble()); show() }
        }
    }

    /** The best values of earlier days, for the screen before the first recording. */
    fun open(c: Context) {
        val app = c.applicationContext
        scope.launch { if (session == null && _view.value.dragBest.isEmpty()) _view.value = _view.value.copy(dragBest = store(app).drag) }
    }

    fun start(c: Context) {
        val app = c.applicationContext
        scope.launch {
            if (session != null) return@launch
            context = app
            val settings = Settings(app)
            val kept = store(app)
            val mass = EnergyModel.Car(capacityWh = 0, socPercent = 0.0, gtx = settings.evVariant == "gtx").massKg
            startedNs = SystemClock.elapsedRealtimeNanos(); movedAt = 0.0
            speedRate.clear(); placeRate.clear()
            session = TrackSession(kept.tracks, kept.drag) { mass + load(app) }
            CarData.state.value.environment?.value?.temperatureC?.let { session?.airC = it.toDouble() }
            CarData.addListener(speeds)
            // the car's position; the tablet's own while the car sends none
            jobs = listOf(launch {
                NaviLiveLocation(app).locationUpdates(TABLET_EVERY_MS).collect { l ->
                    val t = at(l) ?: return@collect; placeRate.add(t); val v = if (l.hasSpeed()) l.speed.toDouble() else null
                    if (session?.position(t, l.latitude, l.longitude, v, l.altitude.takeIf { l.hasAltitude() }) == true) lapDone()
                    // without a speed of its own the one worked out from the places: driving is not taken for standing
                    moving(t, (session?.view?.speedKmh ?: 0.0) / 3.6)
                    show()
                }
            }, launch { while (true) { delay(60_000); if (now() - movedAt > IDLE_MIN * 60) { end("no movement for $IDLE_MIN minutes"); break } } })
            val s = CarData.state.value
            DiagLog.add("track: started, " + (if (!s.connected) "no car connected - the tablet's GPS" else "the car offers " +
                listOf(SensorType.SENSOR_SPEED to "speed", SensorType.SENSOR_LOCATION to "position", SensorType.SENSOR_ACCELEROMETER_DATA to "accelerometer",
                    SensorType.SENSOR_GYROSCOPE_DATA to "gyroscope").joinToString { (k, n) -> n + if (s.has(k)) " yes" else " no" }) + ", ${mass.toInt() + load(app)} kg", area = "CAR")
            show()
        }
    }

    fun stop() { scope.launch { end("by hand") } }

    /** Forgets the best values and the tracks kept. */
    fun clear(c: Context) {
        val app = c.applicationContext
        scope.launch { store(app).clear(); if (session == null) _view.value = TrackView() }
    }

    private fun end(why: String) {
        val s = session ?: return
        CarData.removeListener(speeds)
        keep()
        session = null
        _view.value = s.view.copy(running = false)
        // how often the car reports decides how exact the times are
        DiagLog.add("track: ended ($why) after ${(now() / 60).toInt()} min: ${s.laps.size} laps" +
            (s.bestLap?.let { String.format(Locale.ROOT, ", best %.2f s over %.0f m", it.seconds, it.metres) } ?: "") +
            "; speed $speedRate, position $placeRate", area = "CAR")
        val done = jobs; jobs = emptyList(); done.forEach { it.cancel() }
    }

    private fun lapDone() {
        val l = session?.laps?.lastOrNull() ?: return
        DiagLog.add(String.format(Locale.ROOT, "track: lap %d in %.2f s, %.0f m, %.0f to %.0f km/h", l.number, l.seconds, l.metres, l.vMin * 3.6, l.vMax * 3.6) +
            "; speed $speedRate, position $placeRate", area = "CAR")
    }

    private fun moving(t: Double, v: Double) { if (v > 1) movedAt = t }

    private fun show() { val s = session ?: return; if (s.changed) keep(); _view.value = s.view }

    private fun keep() {
        val s = session ?: return
        if (!s.changed) return
        s.changed = false
        val kept = context?.let { store(it) } ?: return
        if (s.view.dragBest != kept.drag) kept.keepDrag(s.view.dragBest)
        val gate = s.gate; val best = s.bestLap
        if (gate != null && best != null && best in s.laps) kept.keepTrack(gate, best)
    }

    private fun store(c: Context): TrackStore = store ?: TrackStore(File(c.filesDir, "track.json")).also { store = it }

    // ------------------------------------------------------------ what is on board, beside the car with its driver

    private fun prefs(c: Context) = c.getSharedPreferences("mate_track", Context.MODE_PRIVATE)
    /** Passengers and luggage, kg. */
    fun load(c: Context): Int = prefs(c).getInt("load_kg", 0)
    fun setLoad(c: Context, kg: Int) = prefs(c).edit().putInt("load_kg", kg.coerceIn(0, 600)).apply()

    /** How often something came in, and the longest silence. */
    private class Rate {
        private var first = Double.NaN; private var last = 0.0; private var n = 0; private var gap = 0.0
        fun clear() { first = Double.NaN; n = 0; gap = 0.0 }
        fun add(t: Double) { if (first.isNaN()) first = t else { gap = maxOf(gap, t - last); n++ }; last = t }
        override fun toString() = if (n < 2) "hardly any" else String.format(Locale.ROOT, "%.1f a second (longest silence %.1f s)", n / (last - first), gap)
    }

    private const val TABLET_EVERY_MS = 500L
    private const val IDLE_MIN = 20
}
