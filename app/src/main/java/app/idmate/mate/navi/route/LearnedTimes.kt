// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.traffic.NaviJams
import app.idmate.mate.navi.traffic.NaviTraffic
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.aare.DiagLog
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import java.util.Locale

/**
 * The arrival from the driver's own drives (Navi L-085, 01.01.2027: "berechnen, wenn man öfter die gleiche Strecke gefahren
 * ist ... damit man die Zeit besser einschätzen kann, je Teilabschnitt Straßenzug"): the collecting point gives for each
 * road between two junctions the time learned there (from three drives on, without the fastest and the slowest tenth, one of each at least); on
 * these roads that time takes the place of the route service's, everywhere else nothing changes. Kept per step of a route,
 * so that a new route over the same steps has it at once. Only with Settings.sharePace, the switch that also collects.
 * For the times shown ([NaviWayTime]) alone: roads are still chosen and compared by the route service's times - a road
 * never driven would look faster than the known one with its lights.
 */
internal object LearnedTimes {
    /** A road between two junctions with its learned time. */
    class Known(val way: Long, val from: Position, val to: Position, val seconds: Double)

    /** A step by what stays the same when the guidance hands it on or a new route has it again. */
    private data class Key(val metres: Double, val seconds: Double, val lat: Double, val lon: Double)

    /**
     * One step's time along its [metres], each value summed up from its start: the route service's time on the roads not
     * known ([ownS]), its time on the known ones ([replacedS]) and the learned time there ([learnedS]).
     */
    class Times(private val metres: DoubleArray, private val ownS: DoubleArray, private val replacedS: DoubleArray, private val learnedS: DoubleArray) {
        private fun at(a: DoubleArray, x: Double): Double {
            if (x <= 0) return 0.0
            var i = 1; while (i < metres.lastIndex && metres[i] < x) i++
            val way = metres[i] - metres[i - 1]
            return a[i - 1] + (a[i] - a[i - 1]) * (if (way > 0) ((x - metres[i - 1]) / way).coerceIn(0.0, 1.0) else 1.0)
        }

        /** The time from [x] metres on to the step's end; the service's own time counts times [factor] (the town's surcharge). */
        fun leftS(x: Double, factor: Double) = (ownS.last() - at(ownS, x)) * factor + learnedS.last() - at(learnedS, x)

        /** How much longer the known roads between [a] and [b] take than the service says. */
        fun moreS(a: Double, b: Double, factor: Double) = at(learnedS, b) - at(learnedS, a) - (at(replacedS, b) - at(replacedS, a)) * factor

        /** Where the known roads lie, in metres of the step. */
        val spans get() = (1..metres.lastIndex).filter { learnedS[it] > learnedS[it - 1] }.map { metres[it - 1] to metres[it] }
    }

    private val known = mutableStateOf<Map<Key, Times>>(emptyMap())
    /** Counts up when something new is known: what is worked out once per route is worked out again. */
    var version by mutableIntStateOf(0); private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> DiagLog.error("learned times: $e") })

    private fun key(s: RouteStep) = Key(s.distance, s.duration, s.geometry.firstOrNull()?.lat ?: 0.0, s.geometry.firstOrNull()?.lng ?: 0.0)
    fun of(step: RouteStep): Times? = known.value.let { if (it.isEmpty()) null else it[key(step)] }

    /** Asks for the times on [route], whose line [points] runs over [roads]; does not hold up who asks. */
    fun ask(context: Context, route: Route, points: List<Position>, roads: List<NaviLimits.Road>) {
        val app = context.applicationContext
        if (!net.prototux.aare.Settings(app).sharePace) { if (known.value.isNotEmpty()) clear(); return }
        scope.launch {
            val ways = roads.map { it.way }.filter { it != 0L }.distinct()
            if (ways.isEmpty()) return@launch
            val answer = CollectingPoint.ask(app, CollectingPoint.TIMES, JSONObject().put("wege", JSONArray(ways)).toString())
            if (answer?.first != 200) {
                DiagLog.add("arrival: the collecting point gave no learned times (${answer?.let { "HTTP ${it.first}" } ?: "no answer"})", area = "NAVI"); return@launch
            }
            val learned = read(answer.second)
            val times = times(route, points, roads, learned)
            add(times)
            val km = route.steps.sumOf { s -> times[key(s)]?.spans.orEmpty().sumOf { it.second - it.first } } / 1000
            DiagLog.add("arrival: %.1f of %.1f km known from earlier drives, %+.1f min against the route service's time".format(Locale.ROOT, km, route.distance / 1000,
                (NaviWayTime.wholeS(route) - NaviWayTime.wholeS(route, learned = false)) / 60), area = "NAVI")
        }
    }

    /** Waits until what was asked is in, at most [ms]. */
    suspend fun settled(ms: Long) { withTimeoutOrNull(ms) { scope.coroutineContext.job.children.forEach { it.join() } } }

    @Synchronized private fun add(times: Map<Key, Times>) {
        if (times.isEmpty()) return
        known.value = if (known.value.size > KEEP_STEPS) times else known.value + times
        version++
    }
    @Synchronized internal fun clear() { known.value = emptyMap(); version++ }
    internal fun learn(route: Route, points: List<Position>, roads: List<NaviLimits.Road>, learned: List<Known>) = add(times(route, points, roads, learned))

    internal fun read(answer: String): List<Known> = JSONObject(answer).getJSONArray("abschnitte").let { a ->
        (0 until a.length()).map { i -> a.getJSONArray(i).let { s -> Known(s.getLong(0), Position(longitude = s.getDouble(2), latitude = s.getDouble(1)),
            Position(longitude = s.getDouble(4), latitude = s.getDouble(3)), s.getDouble(5)) } }
    }

    private fun times(route: Route, points: List<Position>, roads: List<NaviLimits.Road>, learned: List<Known>): Map<Key, Times> {
        if (learned.isEmpty() || points.size < 2) return emptyMap()
        val byWay = learned.groupBy { it.way }
        val m = DoubleArray(points.size); for (i in 1 until points.size) m[i] = m[i - 1] + GeoMath.metres(points[i - 1], points[i])
        // the steps count the way a little different from the line's own metres
        val scale = if (m.last() > 0) route.distance / m.last() else return emptyMap()
        val sorted = roads.sortedBy { it.from }
        val out = HashMap<Key, Times>()
        var begin = 0.0; var next = 0
        for (s in route.steps) {
            val end = begin + s.distance
            val at = ArrayList<Double>(); val service = ArrayList<Double>(); val time = ArrayList<Double?>()
            var x = 0.0
            val pace = if (s.duration > 0) s.distance / s.duration else 0.0
            fun piece(to: Double, seconds: Double, known: Double?) { at += to; service += seconds; time += known; x = to }
            // the roads of this step, those the map server did not name at the step's own pace
            while (next < sorted.size && (m[sorted[next].from] + m[sorted[next].to]) / 2 * scale < end) {
                val r = sorted[next++]
                val a = (m[r.from] * scale - begin).coerceIn(x, s.distance); val b = (m[r.to] * scale - begin).coerceIn(a, s.distance)
                if (pace <= 0 || b <= a) continue
                if (a > x) piece(a, (a - x) / pace, null)
                val k = byWay[r.way].orEmpty().map { it to maxOf(GeoMath.metres(it.from, points[r.from]), GeoMath.metres(it.to, points[r.to])) }
                    .filter { it.second <= SAME_M }.minByOrNull { it.second }?.first
                piece(b, (b - a) / (if (r.kmh > 0) r.kmh / 3.6 else pace), k?.seconds)
            }
            begin = end
            if (pace <= 0 || NaviFerries.isFerry(s) || time.all { it == null }) continue
            if (s.distance > x) piece(s.distance, (s.distance - x) / pace, null)
            // the roads' speeds only share the step's time out: with turns and junctions it is the service's
            val share = s.duration / service.sum()
            fun summed(f: (Int) -> Double) = DoubleArray(at.size + 1).also { for (i in at.indices) it[i + 1] = it[i] + f(i) }
            out[key(s)] = Times(doubleArrayOf(0.0) + at, summed { if (time[it] == null) service[it] * share else 0.0 },
                summed { if (time[it] == null) 0.0 else service[it] * share }, summed { time[it] ?: 0.0 })
        }
        return out
    }

    /** [Times.moreS] over a part of [route], in metres from its start. */
    fun moreS(route: Route, fromM: Double, toM: Double, share: Double = NaviWayTime.surcharge): Double {
        var begin = 0.0; var sum = 0.0
        for (s in route.steps) {
            val a = maxOf(fromM - begin, 0.0); val b = minOf(toM - begin, s.distance)
            if (b > a) of(s)?.let { sum += it.moreS(a, b, 1 + share * NaviWayTime.weight(s)) }
            begin += s.distance
        }
        return sum
    }

    /**
     * What of the [jams] from [drivenM] on the learned times on [route] have in them already: a place that is slow every
     * day. Taken off the jams' delay, so that only what goes beyond it comes on top of the arrival.
     */
    fun everyDayS(route: Route, jams: List<NaviTraffic.Jam>, drivenM: Double = 0.0): Double = jams.sumOf { j ->
        minOf(NaviJams.delayAheadS(listOf(j), drivenM), moreS(route, maxOf(j.fromM, drivenM), j.toM).coerceAtLeast(0.0)) }

    /** Where the known roads lie on [route], in metres from its start. */
    fun spans(route: Route): List<Pair<Double, Double>> {
        var begin = 0.0
        return route.steps.flatMap { s -> of(s)?.spans.orEmpty().map { begin + it.first to begin + it.second }.also { begin += s.distance } }
    }

    /** Both ends of a road this near: the same road, and not its other direction. */
    private const val SAME_M = 4.0
    private const val KEEP_STEPS = 3_000
}
