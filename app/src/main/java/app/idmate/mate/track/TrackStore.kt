// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What Track keeps on the tablet, in one small file: the best drag values and, per track, its gate and best lap - so a track
 * driven again is known from its first crossing. Never in the log and never sent anywhere: it holds places.
 */
internal class TrackStore(private val file: File) {
    var tracks: List<KnownTrack> = emptyList()
        private set
    var drag: Map<DragKind, DragResult> = emptyMap()
        private set

    init { runCatching { if (file.isFile) read(JSONObject(file.readText())) } }

    fun keepDrag(best: Map<DragKind, DragResult>) { drag = best; write() }

    /** The best lap of the track with [gate]; it takes the place of what was kept for it. */
    fun keepTrack(gate: TrackGate, best: Lap) {
        val t0 = best.start; val d0 = best.points.first().d
        // some hundred points are plenty to draw and to compare with
        val every = (best.points.size + MAX_POINTS - 1) / MAX_POINTS
        val points = best.points.filterIndexed { i, _ -> i % every == 0 || i == best.points.size - 1 }
            .map { TrackPoint(it.t - t0, it.lat, it.lon, it.v, it.d - d0, it.heading) }
        val kept = KnownTrack(gate, best.metres, Lap(1, 0.0, best.seconds, best.metres, points))
        tracks = (listOf(kept) + tracks.filterNot { it.gate.lat == gate.lat && it.gate.lon == gate.lon }).take(MAX_TRACKS)
        write()
    }

    fun clear() { tracks = emptyList(); drag = emptyMap(); file.delete() }

    private fun write() {
        val o = JSONObject().put("version", 1)
        o.put("drag", JSONObject().also { j -> drag.forEach { (k, r) -> j.put(k.key, JSONArray().put(r.seconds).put(r.metres).put(r.endKmh)) } })
        o.put("tracks", JSONArray().also { a -> tracks.forEach { k ->
            a.put(JSONObject().put("gate", JSONArray().put(k.gate.lat).put(k.gate.lon).put(k.gate.heading)).put("metres", k.metres)
                .put("seconds", k.best.seconds).put("points", JSONArray().also { p -> k.best.points.forEach {
                    p.put(JSONArray().put(it.t).put(it.lat).put(it.lon).put(it.v).put(it.d).put(it.heading)) } }))
        } })
        val temp = File(file.path + ".new")
        runCatching { temp.writeText(o.toString()); if (!temp.renameTo(file)) temp.delete() }
            .onFailure { android.util.Log.w("MateTrack", "not kept: $it") }
    }

    private fun read(o: JSONObject) {
        val d = o.optJSONObject("drag")
        drag = DragKind.entries.mapNotNull { k -> d?.optJSONArray(k.key)?.let { k to DragResult(k, it.getDouble(0), it.getDouble(1), it.getDouble(2)) } }.toMap()
        val a = o.optJSONArray("tracks") ?: return
        tracks = (0 until a.length()).map { i ->
            val t = a.getJSONObject(i); val g = t.getJSONArray("gate"); val p = t.getJSONArray("points")
            val points = (0 until p.length()).map { n -> p.getJSONArray(n).let { TrackPoint(it.getDouble(0), it.getDouble(1), it.getDouble(2), it.getDouble(3), it.getDouble(4), it.getDouble(5)) } }
            KnownTrack(TrackGate(g.getDouble(0), g.getDouble(1), g.getDouble(2)), t.getDouble("metres"),
                Lap(1, 0.0, t.getDouble("seconds"), t.getDouble("metres"), points))
        }
    }

    private companion object { const val MAX_TRACKS = 20; const val MAX_POINTS = 600 }
}
