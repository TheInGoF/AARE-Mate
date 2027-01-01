// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import android.content.Context
import android.location.Location
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.guide.CarFixes
import app.idmate.mate.navi.route.CollectingPoint
import app.idmate.mate.navi.route.NaviServer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import net.prototux.aare.DiagLog
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * How fast one really gets along (Navi L-083, 01.01.2027: "er könnte dort hinterlegen und lernen, wie schnell man auf dem
 * Teilstück wirklich vorwärts kommt"): while the car drives, with a route or without, the car's own GPS is laid on the map
 * every [ASK_M] and the time from junction to junction ([PaceMatch]) goes to the map server's collecting point, which keeps
 * the last drives' times per road; Mate reckons the arrival with them ([app.idmate.mate.navi.route.LearnedTimes]). Only
 * when the driver switched it on (Settings.sharePace). What leaves the tablet: the track to the own map server to be laid
 * on the roads, as for the speed limits, and the roads with their times - no date, no trip,
 * no device, and not the first and last [PaceMatch.QUIET_M]. Nothing is kept on the tablet.
 */
internal object DrivenPace {
    private const val ASK_M = 5_000.0
    /** Positions nearer than this, in metres or seconds, tell nothing new. */
    private const val STEP_M = 12.0
    private const val STEP_S = 0.9
    /** Standing (or without a position) this long ends the drive: parked, charging. */
    private const val PAUSE_S = 300.0
    private const val VAGUE_M = 30f
    /** So much waits at most when the map server cannot be reached: about 100 km, and so many sendings. */
    private const val TRACK_MAX = 4_000
    private const val WAIT_MAX = 40
    private const val AT_ONCE = 50

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> DiagLog.error("driven speed: $e") })
    private var job: Job? = null

    /** The car connected. */
    fun start(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch {
            val run = Run(app)
            // the positions wait in line while the map server is asked - each has its own time
            val fixes = Channel<Location>(Channel.UNLIMITED)
            launch { CarFixes.last.filterNotNull().collect { fixes.trySend(it) } }
            try { for (l in fixes) run.note(l) } finally { run.end() }
        }
    }

    /** The car went away: what is whole still goes. */
    fun stop() { job?.cancel(); job = null }

    /** One connection of the car; all of it on one coroutine. */
    internal class Run(private val app: Context) {
        private val settings = net.prototux.aare.Settings(app)
        private var track = ArrayList<PaceMatch.At>()
        private var began = true
        private var metres = 0.0
        private var askAt = ASK_M
        private val waiting = ArrayDeque<String>()

        fun note(l: Location) {
            if (!settings.sharePace) { if (track.isNotEmpty()) fresh(); waiting.clear(); return }
            if (l.hasAccuracy() && l.accuracy > VAGUE_M) return
            val now = PaceMatch.At(l.elapsedRealtimeNanos / 1e9, l.latitude, l.longitude)
            val last = track.lastOrNull()
            if (last != null) {
                val way = GeoMath.metres(last.lat, last.lon, now.lat, now.lon)
                if (now.t - last.t > PAUSE_S) { end(); track.add(now); return }
                if (way < STEP_M || now.t - last.t < STEP_S) return
                metres += way
            }
            track.add(now)
            if (metres >= askAt) ask()
        }

        fun end() { if (metres > 2 * PaceMatch.QUIET_M) ask(); fresh() }

        private fun fresh() { track = ArrayList(); began = true; metres = 0.0; askAt = ASK_M }

        private fun ask() {
            askAt = metres + ASK_M
            val answer = match(track)
            if (answer != null) {
                val found = PaceMatch.find(track, answer, began)
                if (found.keepFrom > 0) { track = ArrayList(track.subList(found.keepFrom, track.size)); began = false }
                for (part in found.stretches.chunked(AT_ONCE)) waiting.addLast(JSONObject().put("stuecke", JSONArray(part.map { it.json() })).toString())
                val sent = send()
                DiagLog.add("driven speed: %d roads from junction to junction from %.1f km, %d sendings taken, %d waiting".format(java.util.Locale.ROOT, found.stretches.size, metres / 1000, sent, waiting.size), area = "NAVI")
            } else DiagLog.add("driven speed: the map server did not lay the track on the roads, tried again later", area = "NAVI")
            // never without bounds: without the server for long the oldest goes
            if (track.size > TRACK_MAX) { track = ArrayList(track.takeLast(TRACK_MAX / 2)); began = false }
            while (waiting.size > WAIT_MAX) waiting.removeFirst()
        }

        private fun match(track: List<PaceMatch.At>): JSONObject? = runCatching {
            NaviServer.client(app).newCall(Request.Builder().url(NaviServer.valhalla(app) + "/trace_attributes")
                .post(PaceMatch.request(track).toRequestBody("application/json".toMediaType())).build()).execute().use { r ->
                if (r.isSuccessful) JSONObject(r.body.string()) else null }
        }.getOrNull()

        private fun send(): Int {
            var taken = 0
            while (waiting.isNotEmpty()) {
                val answer = CollectingPoint.post(app, CollectingPoint.PACE, waiting.first())
                if (CollectingPoint.later(answer)) break
                waiting.removeFirst()
                if (answer == CollectingPoint.TAKEN) taken++ else DiagLog.add("driven speed: refused by the collecting point (HTTP $answer) - is it up to date?", DiagLog.Level.WARN, "NAVI")
            }
            return taken
        }
    }
}
