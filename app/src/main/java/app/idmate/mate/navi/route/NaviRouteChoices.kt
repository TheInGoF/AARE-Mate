// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.route.NaviSession.Choice
import app.idmate.mate.navi.route.NaviSession.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.Route
import kotlin.math.roundToInt

/**
 * Navi L-081 (26.12.2026: "3 Routenoptionen - optimal, schnellste und kürzeste. Aber nur, wenn die auch voneinander
 * abweichen"): which of the routes the server gave are shown to choose from, and what each of them is called. Before,
 * only the fastest was asked for, with its alternatives - the shortest never. Pure, for the tests.
 */
internal object NaviRouteChoices {
    /** What a kilometre less is worth in minutes for the best route: a way round of 10 km has to save 5 min. */
    const val MIN_PER_KM = 0.5
    /** A route is offered only up to this much slower than the fastest (a share and some minutes). */
    private const val SLOWER = 1.25
    private const val SLOWER_MIN = 5.0
    /** Of routes this close to the shortest (a share and some km) the fastest of them counts as the shortest. */
    private const val NEAR_SHORTEST = 1.01
    private const val NEAR_SHORTEST_KM = 0.3
    /** The shortest is one of its own only when it is this much shorter than the others (a share, at least some km). */
    private const val SHORTER = 0.01
    private const val SHORTER_KM = 0.2
    /** Two routes are the same choice when they run apart on no more than this share of the way, at most [APART_KM]. */
    private const val APART = 0.1
    private const val APART_KM = 15.0
    /** No more cards than this fit beside each other. */
    const val MAX = 3

    class Way(val km: Double, val minutes: Double, val line: List<Position>) {
        /** As the card shows it: two routes with the same minutes on them are as fast as each other, in the choice too. */
        val shown get() = minutes.roundToInt()
    }

    /**
     * The routes to show, the best first: [fast] the server's fastest with its alternatives, [best] and [short] asked for
     * with the distance weighed in. The best is the least of time and distance, whichever request gave it; the fastest and
     * the shortest stand beside it only where they are other roads. Room left goes to an alternative.
     */
    fun pick(fast: List<Way>, best: Way?, short: Way?): List<Pair<Kind, Way>> {
        val all = fast + listOfNotNull(best, short)
        val quick = all.minWithOrNull(compareBy({ it.shown }, { it.km })) ?: return emptyList()
        val fair = all.filter { it.minutes <= quick.minutes * SLOWER + SLOWER_MIN }
        val least = fair.minOf { it.km }
        val shortest = fair.filter { it.km <= least * NEAR_SHORTEST + NEAR_SHORTEST_KM }.minWith(compareBy({ it.shown }, { it.km }))
        // the best is another road than the fastest only when it is clearly shorter
        val top = fair.minBy { score(it.km, it.shown) }.takeIf { shorter(it.km, quick.km) } ?: quick
        val out = ArrayList<Pair<Kind, Way>>()
        fun new(w: Way) = out.none { alike(it.second, w) }
        // one road for both: it keeps the fastest's name inside, as the route shown first on a long trip has it
        if (alike(top, quick)) out += Kind.FAST to top else { out += Kind.BEST to top; out += Kind.FAST to quick }
        if (new(shortest) && shorter(shortest.km, out.minOf { it.second.km })) out += Kind.SHORT to shortest
        if (out.size < MAX) fast.firstOrNull { it in fair && new(it) }?.let { out += Kind.ALT to it }
        return out
    }

    /**
     * Which of the routes stay when some run over a closed road ([free]: this one does not): the free ones, but only when
     * one of them is not much longer (17.11.2026: a 422 km detour was taken for 40 m on a closure at the start of a 300 km
     * trip - a start on a closed stretch cannot be helped). Navi I-064 (24.11.2026, a closed road in town on a 2.6 km
     * trip): 15 % more way is a few hundred metres there - the share or a fixed allowance (5 km, 10 min), whichever is
     * more. Navi L-081: measured against the fastest one's way, not the shortest's, and nothing left out when none is
     * closed - with the shortest among them the motorway was "too long" and fell out of the choice.
     */
    fun roundClosures(ways: List<Way>, free: List<Boolean>): List<Int> {
        val all = ways.indices.toList()
        if (ways.isEmpty() || free.all { it }) return all
        val quick = ways.minBy { it.minutes }
        val fair = all.any { free[it] && ways[it].minutes <= maxOf(quick.minutes * 1.1 + 5, quick.minutes + 10) &&
            ways[it].km <= maxOf(quick.km * 1.15, quick.km + 5) }
        return if (fair) all.filter { free[it] } else all
    }

    private fun score(km: Double, minutes: Int) = minutes + km * MIN_PER_KM
    private fun shorter(km: Double, than: Double) = than - km >= maxOf(SHORTER_KM, than * SHORTER)

    /** Whether [a] and [b] are the same road for the driver: they run apart on a small part of the way only. */
    fun alike(a: Way, b: Way): Boolean {
        if (a === b) return true
        val km = maxOf(a.km, b.km)
        val step = (km * 1000 / 60).coerceIn(50.0, 2_000.0)
        val near = (km * 10).coerceIn(40.0, 400.0)
        val need = 1 - minOf(APART, APART_KM / km)
        return NaviDirection.share(a.line, b.line, step, near) >= need && NaviDirection.share(b.line, a.line, step, near) >= need
    }

    /** What a route is among those shown. */
    enum class Role { BEST, FASTEST, SHORTEST }

    /**
     * What each route shown is, from the figures on its card ([minutes] with the traffic and the charging stops): a card
     * called the fastest is never slower than the one beside it. None: an alternative.
     */
    fun roles(km: List<Double>, minutes: List<Double>): List<Set<Role>> {
        if (km.size < 2 || km.size != minutes.size) return km.map { emptySet() }
        val shown = minutes.map { it.roundToInt() }
        val fastest = km.indices.minWith(compareBy({ shown[it] }, { km[it] }))
        val least = km.min()
        // of those as short as the shortest the quicker one; none is the shortest where all are about the same length
        val shortest = km.indices.filter { km[it] == least }.minBy { shown[it] }
            .takeIf { km.any { shorter(least, it) } }
        val best = if (fastest == shortest) fastest else km.indices.minBy { score(km[it], shown[it]) }
        return km.indices.map { i -> buildSet {
            // the fastest and the shortest at once is the best without saying so
            if (i == best && !(i == fastest && i == shortest)) add(Role.BEST)
            if (i == fastest) add(Role.FASTEST)
            if (i == shortest) add(Role.SHORTEST)
        } }
    }
}

/** The routes to choose from, asked side by side: the fastest with its alternatives, the best and the shortest (L-081). */
internal suspend fun NaviSession.planChoicesOnce(from: Position, to: Position, via: List<Position>, o: RouteOptions): List<Choice> = coroutineScope {
    val here = startAt(from)
    val points = waypointsTo(to, via)
    val t0 = android.os.SystemClock.elapsedRealtime()
    fun since() = android.os.SystemClock.elapsedRealtime() - t0
    var fastMs = 0L; var restMs = 0L
    fun weighed(kind: Kind) = async(Dispatchers.IO) {
        try { planner(options(kind, 0, o)).getRoutes(here, points).firstOrNull() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { android.util.Log.w("MateNavi", "route: ${kind.name} refused: $e"); null }
        finally { restMs = maxOf(restMs, since()) }
    }
    val fast = async(Dispatchers.IO) { planner(options(Kind.FAST, 2, o)).getRoutes(here, points).also { fastMs = since() } }
    val best = weighed(Kind.BEST)
    // far away the shortest runs over country roads for hours and is not offered: not asked for either
    val short = if (GeoMath.metres(from, to) <= SHORT_ASK_M) weighed(Kind.SHORT) else null
    val f = fast.await(); val b = best.await(); val s = short?.await()
    val out = withContext(Dispatchers.Default) {
        val ways = LinkedHashMap<NaviRouteChoices.Way, Route>()
        fun way(r: Route) = NaviRouteChoices.Way(r.distance / 1000, NaviWayTime.wholeS(r, learned = false) / 60, line(r)).also { ways[it] = r }
        NaviRouteChoices.pick(f.map(::way), b?.let(::way), s?.let(::way)).map { (kind, w) -> Choice(kind, ways.getValue(w)) }
    }
    net.prototux.aare.DiagLog.add("route: to choose from - " + out.joinToString { c -> "%s %.1f km %.0f min".format(java.util.Locale.ROOT,
        c.kind.name, c.route.distance / 1000, NaviWayTime.wholeS(c.route, learned = false) / 60) } + " (of ${f.size} fast, " +
        "${if (b == null) "no" else "1"} best, ${if (s == null) "no" else "1"} shortest)", area = "NAVI")
    // I-081: the driver's own stops, none a charger planned
    out.forEach { keepVias(it.route, viasFrom(via, emptyList())) }
    // a slow planning: how long the requests took in all (their "route request" lines tell the server's part)
    if (maxOf(fastMs, restMs) >= NaviRouteTiming.SLOW_MS) net.prototux.aare.DiagLog.add(
        NaviRouteTiming.planned(f.first().distance / 1000, f.size, fastMs, b?.let { it.distance / 1000 }, s?.let { it.distance / 1000 }, restMs), area = "NAVI")
    out
}

/** The shortest route is asked for up to this far (straight from the start to the destination). */
private const val SHORT_ASK_M = 300_000.0
