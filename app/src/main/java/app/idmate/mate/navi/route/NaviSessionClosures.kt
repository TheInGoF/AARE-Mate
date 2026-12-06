// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.route.NaviSession.Choice
import app.idmate.mate.navi.traffic.NaviClosures
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import org.maplibre.spatialk.geojson.Position

// The routes to choose from planned round the closed roads on them (from NaviSession): the closure rounds.

/**
 * The routes to choose from, planned around the closed roads on them: [closuresAlong] gives the points on closed
 * roads a line runs over (TomTom through the gate); found any, the choices are planned again without them.
 *
 * Navi I-107 (06.12.2026: the preview of a 550 km trip came after 16 to 58 s): what [onFirst] shows does not wait for
 * all of it. On a long trip ([quickFirst]) the fastest route is asked alone beside the routes to choose from and shown
 * as soon as it is there; and the routes round closures at the start are waited for [START_ROUND_MS] at most.
 */
internal suspend fun NaviSession.planChoices(from: Position, to: Position, via: List<Position>, o: RouteOptions,
                                             closuresAlong: (suspend (List<Position>) -> List<List<Position>>)? = null,
                                             /** Valhalla's routes before the closures are looked for (Navi I-107): to be shown at once */
                                             onFirst: (suspend (List<Choice>) -> Unit)? = null): List<Choice> = coroutineScope {
    closures = emptyList(); closureAreas = emptyList(); closureLines = emptyList(); detour = null
    fun key(l: List<Position>) = l.first().let { p -> "%.5f,%.5f".format(java.util.Locale.ROOT, p.latitude, p.longitude) }
    val lines = LinkedHashMap<String, List<Position>>()
    val began = android.os.SystemClock.elapsedRealtime()
    fun startLog(n: Int, t0: Long) = net.prototux.aare.DiagLog.add("closures at the start: %d on the first %.0f km, looked at in %.1f s".format(java.util.Locale.ROOT,
        n, START_CHECK_M / 1000, (android.os.SystemClock.elapsedRealtime() - t0) / 1000.0), area = "NAVI")
    fun refused(e: Throwable) = net.prototux.aare.DiagLog.add("closures at the start: the routes round them refused (${e.message ?: e}) - the routes before kept")
    // Navi I-068 (27.11.2026: "Zwei Straßen weiter, wo ich losfahre, ist die Hauptstraße gesperrt. Er lädt die Sperrung erst
    // später rein. Dadurch ist er fünfmal hin und her gesprungen"): the closures of the first few km are looked at before
    // the routes are shown, briefly - the car is there at once; a new way off the route goes round them too.
    // Found any, they are kept out of the routes asked from now on; returns how many.
    suspend fun startClosures(first: List<Choice>, along: suspend (List<Position>) -> List<List<Position>>): Int {
        val heads = first.map { head(line(it.route), START_CHECK_M) }
        val found = kotlinx.coroutines.withTimeoutOrNull(START_CHECK_MS) {
            runCatching { coroutineScope { heads.map { h -> async { along(h) } }.flatMap { it.await() } } }.getOrNull() }.orEmpty()
        val onHead = found.filter { l -> heads.any { NaviClosures.onClosures(it, listOf(l)) > 0 } }
        onHead.forEach { lines.putIfAbsent(key(it), it) }
        if (onHead.isNotEmpty()) closures = NaviClosures.excludePoints(lines.values.toList())
        return onHead.size
    }
    var full = async { runCatching { planChoicesOnce(from, to, via, o) } }
    // what onFirst was given, once it was
    var shown: List<Choice>? = null
    // the fastest route as it was before a closure at the start, when the routes to choose from were asked anew for it
    var before: List<Choice>? = null
    if (onFirst != null && quickFirst(GeoMath.metres(from, to))) {
        val alone = async { runCatching { Choice(NaviSession.Kind.FAST, planFastest(from, to, via, o)) }.getOrNull() }
        // whichever is there first: the fastest alone, or all of them (then it is not needed)
        val quick = select<Choice?> { full.onAwait { null }; alone.onAwait { it } }
        if (quick == null) alone.cancel() else {
            net.prototux.aare.DiagLog.add("route: the fastest alone there after %.1f s (%.0f km) - shown first, the routes to choose from follow".format(java.util.Locale.ROOT,
                (android.os.SystemClock.elapsedRealtime() - began) / 1000.0, quick.route.distance / 1000), area = "NAVI")
            var first = listOf(quick)
            if (closuresAlong != null) {
                val t0 = android.os.SystemClock.elapsedRealtime()
                val n = startClosures(first, closuresAlong)
                if (n > 0) {
                    // the routes in the works know nothing of these closures: asked anew, the fastest alone for the first look
                    before = first
                    full.cancel()
                    full = async { runCatching { planChoicesOnce(from, to, via, o) } }
                    val round = async { runCatching { listOf(Choice(NaviSession.Kind.FAST, planFastest(from, to, via, o))) } }
                    val r = kotlinx.coroutines.withTimeoutOrNull(START_ROUND_MS) { round.await() }
                    if (r == null) { round.cancel(); startLate() } else first = r.onFailure { refused(it) }.getOrNull() ?: first
                }
                startLog(n, t0)
            }
            onFirst(first); shown = first
        }
    }
    var choices = full.await().getOrElse { e ->
        // the fastest route is on the screen already: it stays, as the only one
        val kept = shown ?: throw e
        net.prototux.aare.DiagLog.add("route: the routes to choose from failed (${e.message ?: e}) - the fastest one shown stays")
        kept
    }
    if (closuresAlong == null) return@coroutineScope choices
    // Navi L-069: the routes as they were before any closure was looked at - what the way round is measured against
    val firstLines = (before ?: choices).map { line(it.route) }
    val firstS = (before ?: choices).minOf { it.route.steps.sumOf { s -> s.duration } }
    if (onFirst != null && shown == null) {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val n = startClosures(choices, closuresAlong)
        if (n > 0) {
            val was = choices
            val round = async { runCatching { planChoicesOnce(from, to, via, o) } }
            // not there in time (a long trip): the routes before are shown, the ones round the closures replace them
            val r = kotlinx.coroutines.withTimeoutOrNull(START_ROUND_MS) { round.await() } ?: run {
                startLate(); onFirst(was); shown = was
                round.await()
            }
            choices = r.onFailure { refused(it) }.getOrNull() ?: was
        }
        startLog(n, t0)
        if (shown == null) { onFirst(choices); shown = choices }
    }
    // O216/O219: never through a closure. A route planned round one closure may run into another (17.11.: round the
    // Behrenstraße into the closed Tunnel Tiergarten) - so the closures are asked again along the new routes, until
    // no new one turns up; points on the closed stretches first, narrow areas along the whole roads if still needed
    var lastStill = -1.0
    for (round in 1..MAX_ROUNDS) {
        // the routes asked side by side
        val found = runCatching { coroutineScope { choices.map { c -> async { closuresAlong(line(c.route)) } }.flatMap { it.await() } } }
            .onFailure { android.util.Log.w("MateNavi", "closures: $it") }.getOrNull().orEmpty()
        val fresh = found.filter { lines.putIfAbsent(key(it), it) == null }
        val still = choices.maxOf { NaviClosures.onClosures(line(it.route), lines.values.toList()) }
        android.util.Log.i("MateNavi", "closures round $round: ${fresh.size} new, ${lines.size} in all; still on them: %.0f m".format(still))
        // done when free, or when a round brings nothing new and no better (a start or end in a closed block)
        if (fresh.isEmpty() && (still == 0.0 || still >= lastStill && lastStill >= 0)) break
        lastStill = still
        closures = NaviClosures.excludePoints(lines.values.toList())
        // the areas only for the stretches a route still runs on (Valhalla's 100 corners)
        if (fresh.isEmpty() || round >= 2) closureAreas = NaviClosures.excludeAreas(lines.values.filter { l ->
            choices.any { NaviClosures.onClosures(line(it.route), listOf(l)) > 0 } })
        choices = runCatching { planChoicesOnce(from, to, via, o) }.onFailure {
            android.util.Log.w("MateNavi", "around closures: $it")
            net.prototux.aare.DiagLog.add("closures round $round: the routes round ${closures.size} point(s) and ${closureAreas.size} area(s) refused (${it.message ?: it}) - the routes before kept")
        }.getOrNull() ?: choices
    }
    closureLines = lines.values.toList()
    val all = closureLines
    val free = choices.filter { NaviClosures.onClosures(line(it.route), all) == 0.0 }
    android.util.Log.i("MateNavi", "closures: ${all.size} stretches; routes free of them: ${free.size} of ${choices.size}")
    if (all.isNotEmpty()) net.prototux.aare.DiagLog.add("closures: ${all.size} stretch(es) along the routes, ${closures.size} point(s), ${closureAreas.size} area(s) kept out; routes free of them: ${free.size} of ${choices.size}")
    choices.firstOrNull()?.route?.steps?.take(5)?.let { st -> android.util.Log.i("MateNavi", "first steps: " + st.joinToString { "%s %.0f m".format(it.roadName ?: "-", it.distance) }) }
    // a free one instead only when it is not much longer (17.11.2026: a 422 km detour was taken for 40 m on a closure
    // at the start of a 300 km trip - a start on a closed stretch cannot be helped)
    val fastest = choices.minOf { it.route.steps.sumOf { s -> s.duration } }
    val shortest = choices.minOf { it.route.distance }
    // Navi I-064 (24.11.2026, a closed road in town on a 2.6 km trip): 15 % more way is a few hundred metres there - a way
    // round a closed street was thrown away; now the share or a fixed allowance (5 km, 10 min), whichever is more
    val fair = free.filter { it.route.steps.sumOf { s -> s.duration } <= maxOf(fastest * 1.1 + 300, fastest + 600) &&
        it.route.distance <= maxOf(shortest * 1.15, shortest + 5_000) }
    val out = if (fair.isNotEmpty() && fair.size < choices.size) fair else choices
    // Navi L-069: the first routes ran over a closed road and the route now goes round it - said to the driver
    val hit = all.filter { l -> firstLines.any { NaviClosures.onClosures(it, listOf(l)) > 0 } }
    if (hit.isNotEmpty() && NaviClosures.onClosures(line(out.first().route), all) == 0.0) {
        detour = NaviDetour.of(hit.mapNotNull { NaviClosures.closedWords[NaviClosures.closedKey(it)] }, firstS,
            out.minOf { it.route.steps.sumOf { s -> s.duration } })
        net.prototux.aare.DiagLog.add("closures: the route goes round ${hit.size} closed stretch(es) - road '${detour?.road}', cause '${detour?.cause}', ${detour?.moreMin} min longer")
    }
    out
}

/** The first [m] metres of [l]. */
private fun head(l: List<Position>, m: Double): List<Position> {
    var d = 0.0
    for (i in 1 until l.size) { d += GeoMath.metres(l[i - 1], l[i]); if (d >= m) return l.subList(0, i + 1) }
    return l
}
private val MAX_ROUNDS = 4
/** The closures of this much of each route are looked at before it is shown (Navi I-068), for at most [START_CHECK_MS]. */
private val START_CHECK_M = 5_000.0
private val START_CHECK_MS = 3_000L
/**
 * The routes round closures at the start are waited for this long before the routes are shown (Navi I-107: on a 550 km
 * trip planning them again took 28 and 77 s); later ones replace the routes shown.
 */
private val START_ROUND_MS = 4_000L
private fun startLate() = net.prototux.aare.DiagLog.add("closures at the start: the routes round them not there after %.0f s - the routes before shown, they follow"
    .format(java.util.Locale.ROOT, START_ROUND_MS / 1000.0), area = "NAVI")

/** From this far (straight from the start to the destination) the fastest route is asked alone as well and shown first. */
private const val QUICK_FIRST_M = 100_000.0
/**
 * Whether a trip of [crowM] metres in a straight line gets its fastest route asked alone beside the routes to choose
 * from: Valhalla answers that one soonest, and the alternatives of a long trip take it tens of seconds (Navi I-107).
 */
internal fun quickFirst(crowM: Double) = crowM >= QUICK_FIRST_M
