// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import app.idmate.mate.language.Language
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.NaviLiveLocation
import app.idmate.mate.navi.map.NaviDebug
import app.idmate.mate.navi.traffic.NaviClosures
import app.idmate.mate.navi.traffic.NaviJams
import app.idmate.mate.navi.traffic.NaviTraffic
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.NavigationState
import com.stadiamaps.ferrostar.core.http.OkHttpClientProvider
import com.stadiamaps.ferrostar.core.location.NavigationLocationProvider
import com.stadiamaps.ferrostar.core.location.SimulatedLocationProvider
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.CourseFiltering
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.LocationBias
import uniffi.ferrostar.NavigationControllerConfig
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviationTracking
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointAdvanceMode
import uniffi.ferrostar.WaypointKind
import uniffi.ferrostar.WellKnownRouteProvider
import uniffi.ferrostar.stepAdvanceDistanceEntryAndExit
import uniffi.ferrostar.stepAdvanceDistanceToEndOfStep

/**
 * One guided trip (step 3b of projekt/navi-app_v0.1.md): Ferrostar asks the own Valhalla for the route, follows the
 * position along it, advances the steps and notices a deviation. The position is the real one (F1: the car's GPS,
 * else the phone's - NaviLiveLocation), simulated along the route only for tests (the desk window, the test hooks);
 * pictures are taken of simulated drives only.
 */
internal class NaviSession(parent: CoroutineScope, internal val valhalla: String, internal val http: OkHttpClient = OkHttpClient(),
                           routeOptions: RouteOptions = RouteOptions(), val live: NaviLiveLocation? = null) {
    /**
     * The driver's route settings now. System L-147 V2 / Navi I-111: set anew when the driver changes them (at the car or
     * on the phone) - the guidance's own new routes after leaving the guided one take them ([closuresIn]), no longer those
     * of the session's start.
     */
    @Volatile var routeOptions: RouteOptions = routeOptions
    /** The session's own child of [parent]: ended by [close] when the session is made anew. */
    private val job = SupervisorJob(parent.coroutineContext.job)
    private val scope = CoroutineScope(parent.coroutineContext + job)
    val simulated = SimulatedLocationProvider(scope)
    /**
     * F2 step 3: points on closed roads that the routes keep away from (Valhalla's exclude_locations) - set from TomTom's
     * closures along the planned routes; kept for the charging replans of the same trip.
     * Declared first: the core below is made from options() when the session is (it read null - the crash of 17.11. 05:12).
     */
    @Volatile var closures: List<Position> = emptyList()
    /** Navi L-069: the closed road the planned routes go round and how much longer that takes; null when none. */
    @Volatile var detour: NaviDetour.Found? = null; internal set
    /** The closed stretches the last planning found on its routes (shown on the map, O220) and the areas kept from. */
    var closureLines: List<List<Position>> = emptyList(); internal set
    @Volatile internal var closureAreas: List<List<Position>> = emptyList()


    /** Ferrostar's switch between the real position and the simulation. */
    private val provider = live?.let { NavigationLocationProvider(it, simulated) }
    private val positions get() = provider ?: simulated

    private val config = NavigationControllerConfig(
        WaypointAdvanceMode.WaypointWithinRange(100.0),
        stepAdvanceDistanceEntryAndExit(30u, 5u, 32u),
        // the destination counts as reached 25 m from the route's end (it was 10: "wenn ich wirklich auf 1 Meter genau
        // zum Ziel fahren muss", 18.11.2026); coming to a stop near it ends the trip as well (NaviKeep, arriveNow)
        stepAdvanceDistanceToEndOfStep(25u, 32u),
        // off the route from 30 m on (F1: Google turns to the new route right after the junction; 50 m was a block late)
        RouteDeviationTracking.StaticThreshold(15u, DEVIATION_M),
        CourseFiltering.SNAP_TO_ROUTE,
    )

    /** Valhalla's answers read for the ferries on the way (NaviFerries) before Ferrostar takes them. */
    internal val routeHttp: okhttp3.OkHttpClient = http.newBuilder().addInterceptor(closuresIn).addInterceptor(NaviFerries.interceptor)
        // innermost: the server's time and the download's of each slow route request, for the log
        .addInterceptor(NaviRouteTiming.interceptor).addNetworkInterceptor(NaviRouteTiming.packing).build()

    /**
     * System I-090 (22.11.2026: "die Sperrung wurde angezeigt auf der Karte, aber er hat dadurch navigieren wollen"): the
     * new route after a deviation is asked by Ferrostar with the options the session was made with - without the closures
     * found later, so Valhalla led back into the closed road again and again. Every route request without closures of its
     * own gets the trip's ones now (not those close to the car: a car standing in a closed stretch must get out).
     */
    private val closuresIn: okhttp3.Interceptor get() = okhttp3.Interceptor { chain ->
        val req = chain.request()
        val body = req.body
        // only the guidance's own new route after a deviation: the planning puts its closures in itself (and leaves out
        // those near a charging stop on purpose)
        val deviating = offRoute.value || (core.state.value.tripState as? uniffi.ferrostar.TripState.Navigating)?.deviation is uniffi.ferrostar.RouteDeviation.Deviation
        if (!deviating || !req.url.encodedPath.endsWith("/route") || body == null) return@Interceptor chain.proceed(req)
        val text = runCatching { okio.Buffer().also { body.writeTo(it) }.readUtf8() }.getOrNull() ?: return@Interceptor chain.proceed(req)
        val json = runCatching { org.json.JSONObject(text) }.getOrNull() ?: return@Interceptor chain.proceed(req)
        // System L-147 V2 / Navi I-111: with the route options as the driver set them now - the provider below was made with
        // those of the session's start, and a new route after leaving the guided one went on with them
        val optionsNow = withRouteOptions(json, routeOptions)
        if (optionsNow) android.util.Log.i(TAG, "route request: the route options now put in (avoiding ${routeOptions.describe()})")
        fun asked(j: org.json.JSONObject) = req.newBuilder().method(req.method, j.toString().toRequestBody(body.contentType())).build()
        // the request as it goes without closures (made now, before they are put in)
        val plain = if (optionsNow) asked(json) else req
        if (json.has("exclude_locations") || json.has("exclude_polygons")) return@Interceptor chain.proceed(plain)
        val from = json.optJSONArray("locations")?.optJSONObject(0)?.let { Position(longitude = it.optDouble("lon"), latitude = it.optDouble("lat")) }
        // Navi I-098: the new route before this one was left again soon after it came - the driver goes another way
        // (round a jam the route server does not know); the stretch of it he did not drive stays out for a while
        val now = android.os.SystemClock.elapsedRealtime()
        val left = _route.value
        if (left != null && left !== refusedRoute && from != null) {
            refusedRoute = left
            if (lastRerouteAt > 0 && now - lastRerouteAt < NaviRefused.REFUSE_MS) {
                val fresh = NaviRefused.points(line(left), from)
                refused = (refused.filter { it.second > now } + fresh.map { it to now + NaviRefused.KEEP_MS }).takeLast(NaviRefused.MAX)
                net.prototux.aare.DiagLog.add("reroute: the new route was left again after %d s - the driver goes another way, %d point(s) of the way back kept out for %d min"
                    .format(java.util.Locale.ROOT, (now - lastRerouteAt) / 1000, fresh.size, NaviRefused.KEEP_MS / 60_000), area = "NAVI")
            }
        }
        val away = refused.filter { it.second > now }.map { it.first }
        val points = (away + closures.filter { from == null || GeoMath.metres(it, from) > NEAR_CAR_M }).take(NaviClosures.MAX_POINTS)
        if (points.isNotEmpty()) json.put("exclude_locations", org.json.JSONArray(points.map { org.json.JSONObject().put("lat", it.latitude).put("lon", it.longitude) }))
        val areas = closureAreas.filter { ring -> from == null || ring.none { GeoMath.metres(it, from) < NEAR_CAR_M } }
        if (areas.isNotEmpty()) json.put("exclude_polygons", org.json.JSONArray(areas.map { ring -> org.json.JSONArray(ring.map { org.json.JSONArray().put(it.longitude).put(it.latitude) }) }))
        if (points.isEmpty() && areas.isEmpty()) return@Interceptor chain.proceed(plain)
        android.util.Log.i(TAG, "route request: the trip's ${points.size - away.size} closure point(s), ${away.size} of a way back not taken, ${areas.size} area(s) put in")
        val first = chain.proceed(asked(json))
        // refused with them (a point Valhalla cannot place): once more as it was
        if (first.code == 400) { first.close(); net.prototux.aare.DiagLog.add("reroute: refused with the trip's closures - asked without them"); refused = emptyList(); chain.proceed(plain) } else first
    }

    private val core = FerrostarCore(
        // German instructions (specification F-06); without it Valhalla answers in English
        // with the driver's route settings, so that a new route after leaving it keeps them too (O181) - those of now, put in
        // by closuresIn when they changed since (System L-147 V2)
        // up to three routes on a new route after leaving the guided one: the one with the least known jam is taken (I-080)
        WellKnownRouteProvider.Valhalla("$valhalla/route", "auto", options(false, REROUTE_ALTERNATES, routeOptions)),
        OkHttpClientProvider(routeHttp),
        positions,
        config,
        null,
    )

    val state: StateFlow<NavigationState> get() = core.state

    /** The route being guided; changes when Ferrostar replaces it after a deviation (F1). */
    private val _route = MutableStateFlow<Route?>(null)
    val route: StateFlow<Route?> get() = _route
    /** Recalculations of this trip and the time from noticing the deviation to the new route, for the log and tests. */
    var reroutes = 0; private set
    /** When the last route was set on purpose ([go]: the start, a plan put in, a stop changed, the faster route). */
    @Volatile var goneAt = 0L; private set
    private var offSince = 0L
    /** Whether Mate Navi's position comes from the simulation (tests) rather than the car or the phone. */
    var simulating = live == null; private set
    private var wasOff = false
    /**
     * Navi L-068: the line of the route the driver chose - the road every later route of this trip keeps to ([planOne],
     * [wayOn], a new route after leaving it). Set when the trip starts and when the driver takes another route himself;
     * null: free (no trip, or the car left that road for good).
     */
    @Volatile var direction: List<Position>? = null
    /** Jams met on this trip with their place and direction (NaviKeep), for choosing a new route (I-080). */
    @Volatile var knownJams: List<NaviTraffic.KnownJam> = emptyList()

    // Navi I-098: points of new routes the driver did not follow (with the time they stay out until)
    @Volatile private var refused: List<Pair<Position, Long>> = emptyList()
    @Volatile private var refusedRoute: Route? = null
    @Volatile private var lastRerouteAt = 0L

    /** Off the route and no new one yet (Google's "Route wird neu berechnet"): the hint over the map. */
    val offRoute = kotlinx.coroutines.flow.MutableStateFlow(false)
    private var lastOff = 0L

    init {
        // F1 "Neuberechnung sofort": ask again 2 s after the last new route at the earliest (Ferrostar's default waits
        // longer), and after 20 m of movement - a car that went the wrong way is far enough away by then
        core.minimumTimeBeforeRecalculation = kotlin.time.Duration.parse("2s")
        core.minimumMovementBeforeRecalculation = 20.0
        // the new route goes to the guidance and, in a simulated drive, to the simulated car (it drives the new one on)
        core.alternativeRouteProcessor = com.stadiamaps.ferrostar.core.AlternativeRouteProcessor { c, routes ->
            // the least of time plus the jams known on this trip (Valhalla knows no traffic and led back into the jam the
            // driver had just left, I-080)
            val jams = knownJams.filter { android.os.SystemClock.elapsedRealtime() - it.seenAtMs < JAM_KEEP_MS }
            val pick = NaviJams.pickRoute(routes.map { r -> NaviWayTime.wholeS(r) to r.geometry.map { Position(longitude = it.lng, latitude = it.lat) } }, jams)
            if (routes.size > 1 && jams.isNotEmpty()) {
                val desc = routes.mapIndexed { i, r -> "%.0f min + %d s jam".format(NaviWayTime.wholeS(r) / 60,
                    NaviJams.knownDelayS(r.geometry.map { Position(longitude = it.lng, latitude = it.lat) }, jams)) + if (i == pick) " (taken)" else "" }
                android.util.Log.i(TAG, "reroute: ${routes.size} routes, ${jams.size} known jam(s): ${desc.joinToString("; ")}")
                if (pick != 0) net.prototux.aare.DiagLog.add("reroute: not Valhalla's first route but number ${pick + 1}, round a known jam (${desc.joinToString("; ")})")
            }
            // Navi L-068: of several new routes the one along the road the driver chose, not Valhalla's fastest
            val here = (core.state.value.tripState as? uniffi.ferrostar.TripState.Navigating)?.userLocation?.coordinates?.let { Position(longitude = it.lng, latitude = it.lat) }
            val like = direction?.let { d -> if (here == null) d else NaviDirection.ahead(d, here) }
            if (direction != null && like == null) { direction = null; net.prototux.aare.DiagLog.add("reroute: the car left the chosen road for good - the new route is free to take another", area = "NAVI") }
            val kept = NaviDirection.pick(like, routes.map { r -> r.geometry.map { Position(longitude = it.lng, latitude = it.lat) } }, pick)
            if (kept != pick) net.prototux.aare.DiagLog.add("reroute: not Valhalla's first route but number ${kept + 1} - it stays on the road chosen", area = "NAVI")
            val r = routes.getOrNull(kept) ?: return@AlternativeRouteProcessor
            // Navi I-090: the guidance was stopped while this new route was asked for - it would start it again
            if (_route.value == null) { android.util.Log.i(TAG, "reroute: answered after the stop - dropped"); return@AlternativeRouteProcessor }
            // I-081: the new route's waypoints are those still ahead on the one before - their meaning goes with them
            viasOf(_route.value)?.let { before -> (r.waypoints.size - 2).takeIf { it in 0..before.size }?.let { keepVias(r, before.takeLast(it)) } }
            c.replaceRoute(r, config)
            if (simulating) simulated.setRoute(r, LocationBias.None)
            reroutes++
            lastRerouteAt = android.os.SystemClock.elapsedRealtime()
            pace()
            val ms = if (offSince > 0) android.os.SystemClock.elapsedRealtime() - offSince else -1
            offSince = 0
            offRoute.value = false
            android.util.Log.i(TAG, "reroute %d: new route %.1f km after %d ms off the route".format(reroutes, r.distance / 1000, ms))
            _route.value = r
        }
        scope.launch {
            core.state.collect { s ->
                val off = (s.tripState as? uniffi.ferrostar.TripState.Navigating)?.deviation is uniffi.ferrostar.RouteDeviation.Deviation
                // the moment it first left the route; kept until the new route is there (Ferrostar's states between
                // may already read "no deviation" while the new route is asked for)
                if (off && !wasOff && offSince == 0L) { offSince = android.os.SystemClock.elapsedRealtime(); android.util.Log.i(TAG, "off the route") }
                wasOff = off
                val now = android.os.SystemClock.elapsedRealtime()
                if (off) lastOff = now
                offRoute.value = offSince > 0 && now - lastOff < 5_000
                calm()
            }
        }
    }

    /** When the last new routes came (elapsedRealtime), to slow them down when they come in a row. */
    private val recentReroutes = ArrayDeque<Long>()

    /**
     * New routes in a row slow down (19.11.2026: "dass ich mich in der gesperrten Straße scheinbar wiederfinde von der
     * Autobahnbaustelle und er im Sekundentakt versucht, eine neue Route zu planen, was wahrscheinlich zum Dauerspam auf
     * meinen Server folgt"): in road works the traffic runs where the map has no road (switched over to the other
     * carriageway) - every new route is left at once again. More than [BURST] in a minute: the next one not before 30 s,
     * more than [BURST_HARD]: not before 60 s; after two minutes without one, at once again (2 s).
     */
    private fun pace() {
        val now = android.os.SystemClock.elapsedRealtime()
        recentReroutes.addLast(now)
        while (recentReroutes.isNotEmpty() && now - recentReroutes.first() > 60_000) recentReroutes.removeFirst()
        val wait = when {
            recentReroutes.size > BURST_HARD -> 60
            recentReroutes.size > BURST -> 30
            else -> 2
        }
        val was = core.minimumTimeBeforeRecalculation.inWholeSeconds.toInt()
        if (wait != was) {
            core.minimumTimeBeforeRecalculation = kotlin.time.Duration.parse("${wait}s")
            if (wait > 2) net.prototux.aare.DiagLog.warn("route: ${recentReroutes.size} new routes in a minute (left again at once - road works where the map has no road?): the next not before $wait s", "NAVI")
        }
    }

    /** Back to new routes at once after a calm while (called with every position). */
    private fun calm() {
        val last = recentReroutes.lastOrNull() ?: return
        if (android.os.SystemClock.elapsedRealtime() - last > 120_000 && core.minimumTimeBeforeRecalculation.inWholeSeconds > 2) {
            core.minimumTimeBeforeRecalculation = kotlin.time.Duration.parse("2s")
            recentReroutes.clear()
            net.prototux.aare.DiagLog.add("route: calm again - new routes at once again", area = "NAVI")
        }
    }

    /**
     * Test of F1 in a simulated drive: the car keeps straight on at the next manoeuvre instead of turning - it is sent
     * on a route of its own to a point 400 m beyond the junction in the direction it comes from. Returns what it did.
     */
    suspend fun missTurn(): String {
        val trip = core.state.value.tripState as? uniffi.ferrostar.TripState.Navigating ?: return "no trip"
        val step = trip.remainingSteps.firstOrNull() ?: return "no step"
        val g = step.geometry
        if (g.size < 2) return "step without line"
        val a = g[g.size - 2]; val b = g.last()
        val bearing = Math.atan2(b.lng - a.lng, (b.lat - a.lat) / Math.cos(Math.toRadians(b.lat)))
        val dLat = 400.0 / 111_320 * Math.cos(bearing)
        val dLng = 400.0 / (111_320 * Math.cos(Math.toRadians(b.lat))) * Math.sin(bearing)
        val past = GeographicCoordinate(b.lat + dLat, b.lng + dLng)
        val here = trip.userLocation
        val detour = withContext(Dispatchers.IO) {
            planner(options(false, 0, routeOptions)).getRoutes(here, listOf(Waypoint(past, WaypointKind.BREAK, null))).first()
        }
        simulated.setRoute(detour, LocationBias.None)
        if (NaviDebug.offlineAfterMiss) { NaviDebug.offlineAfterMiss = false; NaviDebug.offline = true; android.util.Log.i(TAG, "test: offline now") }
        android.util.Log.i(TAG, "test: straight on past \"${step.instruction}\", detour %.2f km".format(detour.distance / 1000))
        return "straight on past: ${step.instruction}"
    }

    /** What the driver chooses between (O180): the fastest, an economical one (fast too), an alternative. */
    enum class Kind { FAST, ECO, ALT }
    class Choice(val kind: Kind, val route: Route, val charging: ChargePlanner.Plan? = null,
                 /** Navi L-056: the speed recommended per stretch from stop to stop, the plan made with it */
                 val speed: ChargeSpeed.Advice? = null,
                 /** Navi L-061: each travel style's trip on this route - minutes in all and charging stops - for the choice */
                 val styles: Map<TravelSpeed.Style, Pair<Double, Int>> = emptyMap(),
                 val drive: PreviewDrive? = null)

    /**
     * Valhalla's options for the driver's route settings (O181: ferries, motorways, borders, tolls) and, for the
     * economical route, a top speed of 120: the time is reckoned with it, so the economical route stays on the
     * motorway instead of crawling over country roads (O180 "sparsam soll nicht bewirken dass er über land kriechen will").
     */
    internal fun options(eco: Boolean, alternates: Int, o: RouteOptions,
                         points: List<Position> = closures, areas: List<List<Position>> = closureAreas): String {
        val auto = org.json.JSONObject()
        putRouteOptions(auto, o)
        if (eco) auto.put("top_speed", 120)
        // no date_time: with it Valhalla gives no alternative routes (17.11.2026, the preview had only one) - the live
        // speeds of O218 are for the map server to bring in without it (handover)
        return org.json.JSONObject().put("language", Language.tag()).apply {
            if (alternates > 0) put("alternates", alternates)
            if (points.isNotEmpty()) put("exclude_locations", org.json.JSONArray(points.map { org.json.JSONObject().put("lat", it.latitude).put("lon", it.longitude) }))
            if (areas.isNotEmpty()) put("exclude_polygons", org.json.JSONArray(areas.map { ring -> org.json.JSONArray(ring.map { org.json.JSONArray().put(it.longitude).put(it.latitude) }) }))
            if (auto.length() > 0) put("costing_options", org.json.JSONObject().put("auto", auto))
        }.toString()
    }

    /** One core per set of options (Ferrostar takes them when it is made); the guidance stays on [core]. */
    private val planners = HashMap<String, FerrostarCore>()
    internal fun planner(json: String) = synchronized(planners) {
        planners.also { if (it.size > 12 && json !in it) it.clear() }.getOrPut(json) {
            FerrostarCore(WellKnownRouteProvider.Valhalla("$valhalla/route", "auto", json), OkHttpClientProvider(routeHttp), positions, config, null)
        }
    }

    internal fun line(r: Route) = r.geometry.map { Position(longitude = it.lng, latitude = it.lat) }

    private fun startAt(from: Position) = UserLocation(GeographicCoordinate(from.latitude, from.longitude), 5.0, null, Instant.now(), null)
    /** The own stops [via] and the destination [to] as Ferrostar's waypoints. */
    private fun waypointsTo(to: Position, via: List<Position>) =
        via.map { p -> GeographicCoordinate(p.latitude, p.longitude).let { if (ownChargerAt(p)) chargerWaypoint(it) else Waypoint(it, WaypointKind.BREAK, null) } } +
            Waypoint(GeographicCoordinate(to.latitude, to.longitude), WaypointKind.BREAK, null)

    internal suspend fun planChoicesOnce(from: Position, to: Position, via: List<Position>, o: RouteOptions): List<Choice> = coroutineScope {
        val here = startAt(from)
        val points = waypointsTo(to, via)
        val t0 = android.os.SystemClock.elapsedRealtime()
        var fastMs = 0L; var ecoMs = 0L
        val fast = async(Dispatchers.IO) { planner(options(false, 2, o)).getRoutes(here, points).also { fastMs = android.os.SystemClock.elapsedRealtime() - t0 } }
        val eco = async(Dispatchers.IO) { runCatching { planner(options(true, 0, o)).getRoutes(here, points).firstOrNull() }.getOrNull()
            .also { ecoMs = android.os.SystemClock.elapsedRealtime() - t0 } }
        val f = fast.await()
        val out = mutableListOf(Choice(Kind.FAST, f.first()))
        val e = eco.await()
        e?.let { if (!same(it, f.first())) out += Choice(Kind.ECO, it) }
        f.drop(1).firstOrNull { a -> out.none { same(it.route, a) } }?.let { out += Choice(Kind.ALT, it) }
        // I-081: the driver's own stops, none a charger planned
        out.forEach { keepVias(it.route, viasFrom(via, emptyList())) }
        // a slow planning: how long each of the two requests took in all (its "route request" lines tell the server's part)
        if (maxOf(fastMs, ecoMs) >= NaviRouteTiming.SLOW_MS) net.prototux.aare.DiagLog.add(
            NaviRouteTiming.planned(f.first().distance / 1000, f.size, fastMs, e?.let { it.distance / 1000 }, ecoMs), area = "NAVI")
        out
    }

    /**
     * The fastest route alone, without alternatives and without the economical one: the route server's quickest answer,
     * shown first on a long trip while the routes to choose from are still planned ([planChoices], Navi I-107).
     */
    internal suspend fun planFastest(from: Position, to: Position, via: List<Position>, o: RouteOptions): Route = withContext(Dispatchers.IO) {
        planner(options(false, 0, o)).getRoutes(startAt(from), waypointsTo(to, via)).first().also { keepVias(it, viasFrom(via, emptyList())) }
    }

    /**
     * F2: the routes from where the car is to the same waypoints (stops and destination), Valhalla's alternatives with
     * them, kept off the trip's closures - for the faster route while guiding.
     */
    suspend fun routesFrom(from: Position, waypoints: List<Position>, chargers: List<Position> = emptyList()): List<Route> = withContext(Dispatchers.IO) {
        val here = UserLocation(GeographicCoordinate(from.latitude, from.longitude), 5.0, null, Instant.now(), null)
        // Navi I-075: a planned charger among them as one (not taken to the motorway beside it)
        val points = waypoints.map { w -> GeographicCoordinate(w.latitude, w.longitude).let { at ->
            if (chargers.any { GeoMath.metres(it, w) < CHARGER_SAME_M } || ownChargerAt(w)) chargerWaypoint(at) else Waypoint(at, WaypointKind.BREAK, null) } }
        // no exclusions right at the car: Valhalla finds no start on an excluded road and answers 400 (17.11.2026); the
        // points only, the areas are for the planning - given to this request, the trip's own closures stay as they are
        val json = options(false, 2, routeOptions, closures.filter { GeoMath.metres(it, from) > NEAR_CAR_M }, emptyList())
        // the waypoints here are where Valhalla put them on the road: a planned charger within its distance (Navi I-088)
        runCatching { planner(json).getRoutes(here, points).also { rs -> rs.forEach { keepVias(it, viasFrom(waypoints.dropLast(1), chargers, CHARGER_SAME_M)) } } }.getOrElse { e ->
            // Valhalla's own words for the log (Ferrostar keeps only the status)
            runCatching {
                val q = org.json.JSONObject(json).put("costing", "auto").put("locations", org.json.JSONArray(
                    (listOf(from) + waypoints).map { org.json.JSONObject().put("lat", it.latitude).put("lon", it.longitude) }))
                http.newCall(okhttp3.Request.Builder().url("$valhalla/route?json=" + java.net.URLEncoder.encode(q.toString(), "UTF-8")).build())
                    .execute().use { android.util.Log.w("MateNavi", "routes from here: ${it.code} ${it.body.string().take(300)}") }
            }
            throw e
        }
    }
    private val NEAR_CAR_M = 200.0
    private val BURST = 3
    private val BURST_HARD = 5

    /** A charger's stop is put on a road no further off than this (Valhalla's search_cutoff, metres). */
    private val CHARGER_CUTOFF_M = 300u

    /**
     * Navi I-081 (29.11.2026: "Warum speichern wir nicht die Zwischenziele vernünftig ein bei der Route? … nicht nur die Orte
     * und Namen, sondern den Sinn des Zwischenziels … fest eingespeichert, statt so windig wiederhergestellt"): what each
     * waypoint of a route is - the place Mate asked with, and whether it was a planned charger - in the route's order,
     * without the start and the destination. Kept with the route when it is asked for (Mate knows then what each one is),
     * handed on to Ferrostar's new routes (the waypoints still ahead); no guessing by distance afterwards.
     */
    class Via(val at: Position, val charger: Boolean)
    private val vias = ArrayDeque<Pair<Route, List<Via>>>()
    internal fun keepVias(r: Route, v: List<Via>) = synchronized(vias) {
        vias.removeAll { it.first === r }; vias.addLast(r to v); while (vias.size > VIAS_KEPT) vias.removeFirst()
    }
    /** The waypoints of [r] as Mate asked for them (in order, start and destination left out); null for a route it did not ask for. */
    fun viasOf(r: Route?): List<Via>? = r?.let { synchronized(vias) { vias.lastOrNull { it.first === r }?.second } }
        ?.takeIf { it.size == r.waypoints.size - 2 }
    /**
     * What each of [points] is: a planned charger of [chargers] - the place asked for ([tolM]: within this of it, for
     * waypoints Valhalla put on the road) - or one of the driver's own stops at a charger ([ownChargerAt], Navi I-088), else
     * the driver's own stop.
     */
    internal fun viasFrom(points: List<Position>, chargers: List<Position>, tolM: Double = 1.0) =
        points.map { p -> Via(p, chargers.any { GeoMath.metres(it, p) < tolM } || ownChargerAt(p)) }

    /**
     * Navi I-088 (29.11.2026: "bei eigenen Ladestopps, die ich als Zwischenziel hinzugefügt habe … erkennt er es nicht als
     * Lader … und er sagt nicht, wie viel Prozent ich dort lade"): whether a stop of the driver's own lies at a charger -
     * then it is a charging stop of the plan (it was planned so, O225), shown and counted as one. Set by the screen.
     */
    @Volatile var ownChargerAt: (Position) -> Boolean = { false }
    private val VIAS_KEPT = 24
    /** A waypoint this close to a planned charger is that charger (the route's waypoints are put on the road by Valhalla). */
    private val CHARGER_SAME_M = 350.0

    /**
     * A planned charger as a waypoint: only a road right by it ([CHARGER_CUTOFF_M], Navi I-066), and never the motorway or
     * a fast road beside it (Navi I-075, 27.11.2026: "Ich wurde an der Ladestation vorbei navigiert … Er hat sie auch dort
     * angezeigt und die war auch eingeplant, aber die Route ging einfach die Autobahn weiter geradeaus") - put on the
     * carriageway, the stop is a point the route drives by at full speed, and the waypoint counts as reached in passing.
     */
    internal fun chargerWaypoint(at: GeographicCoordinate) = uniffi.ferrostar.createWaypointWithValhallaProperties(at, WaypointKind.BREAK,
        uniffi.ferrostar.ValhallaWaypointProperties(searchCutoff = CHARGER_CUTOFF_M,
            searchFilter = uniffi.ferrostar.ValhallaLocationSearchFilter(maxRoadClass = uniffi.ferrostar.ValhallaRoadClass.PRIMARY)))

    private fun same(a: Route, b: Route) = Math.abs(a.distance - b.distance) < 50 && Math.abs(a.geometry.size - b.geometry.size) < 5

    /** Starts the guidance on a planned [route]: [simulate] - the simulated car sets off at its start, else the real one. */
    fun go(route: Route, simulate: Boolean = true) {
        simulating = simulate || provider == null
        if (simulating) { provider?.enableSimulationOn(route, LocationBias.None) ?: simulated.setRoute(route, LocationBias.None) }
        else provider?.disableSimulation()
        core.startNavigation(route, config)
        reroutes = 0; offSince = 0; lastRerouteAt = 0L; refusedRoute = null
        goneAt = android.os.SystemClock.elapsedRealtime()
        // Navi L-068: a trip without a road chosen yet (going on after a restart) keeps to the one it goes on with
        if (direction == null) direction = line(route)
        _route.value = route
    }

    fun stop() { core.stopNavigation(); _route.value = null; direction = null; refused = emptyList(); refusedRoute = null; lastRerouteAt = 0L }

    /** The session is done with (made anew): the guidance stopped, its collectors ended, the planning cores let go. */
    fun close() {
        stop()
        job.cancel()
        synchronized(planners) { planners.clear() }
    }

    /**
     * The trip ends as arrived, here and now (18.11.2026: the car has come to a stop near the destination): the steps
     * left are closed one by one until the trip is complete - the same end as driving onto the route's last metres.
     */
    fun arriveNow() {
        var left = (core.state.value.tripState as? uniffi.ferrostar.TripState.Navigating)?.remainingSteps?.size ?: return
        while (left-- >= 0 && core.state.value.tripState is uniffi.ferrostar.TripState.Navigating) core.advanceToNextStep()
    }

    companion object {
        private const val TAG = "MateNavi"
        const val DEVIATION_M = 30.0
        /** Alternatives asked with a new route after leaving the guided one (I-080). */
        private const val REROUTE_ALTERNATES = 2
        /** How long a jam once seen counts when choosing a new route. */
        private const val JAM_KEEP_MS = 30 * 60_000L
    }
}

/**
 * The closure points and areas ([points], [areas]) that lie farther than [metres] from all of [places] (start, stops,
 * destination of a route over stops): Valhalla finds no road for a place on an excluded one and refuses the route (I-035).
 */
internal fun awayFrom(places: List<Position>, points: List<Position>, areas: List<List<Position>>, metres: Double): Pair<List<Position>, List<List<Position>>> {
    fun near(p: Position) = places.any { GeoMath.metres(it, p) < metres }
    return points.filterNot(::near) to areas.filterNot { ring -> ring.any(::near) }
}
