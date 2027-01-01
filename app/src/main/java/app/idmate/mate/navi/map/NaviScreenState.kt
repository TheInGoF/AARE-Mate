// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Route
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.DpOffset
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeRolling
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.charge.NaviCharge
import app.idmate.mate.navi.charge.NaviChargeWatch
import app.idmate.mate.navi.charge.NaviPace
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.guide.NaviLiveLocation
import app.idmate.mate.navi.guide.NaviSpeaker
import app.idmate.mate.navi.guide.TripDone
import app.idmate.mate.navi.route.IdmatePlan
import app.idmate.mate.navi.route.NaviResume
import app.idmate.mate.navi.route.NaviRoute
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.search.Places
import app.idmate.mate.navi.route.Preview
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.route.TripRules
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.navi.vehicle.CarDataService
import app.idmate.mate.navi.vehicle.ChargeBuffer
import app.idmate.mate.navi.vehicle.EnergyModel
import app.idmate.mate.navi.vehicle.ModelRecords
import app.idmate.mate.navi.vehicle.NaviPreheat
import app.idmate.mate.theme.Mate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.maplibre.compose.camera.CameraState
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

/**
 * Mate Navi's screen state (System E-061): what MateNaviScreen kept as some 80 values in one function - the trip, the
 * preview, the panels, the camera following the car - with the plain steps on it (show, pick, start, end, save). Planning
 * (NaviPlanning) and changes on the way (NaviGuiding) are extension functions; the effects run in NaviTripEffects,
 * NaviGuideEffects and NaviCameraEffects, the screen's parts in NaviMap, NaviTurnArea, NaviPanels, NaviTripTiles and
 * NaviHints. Made once per screen (remember); what Compose must see is snapshot state as before.
 */
internal class NaviScreenState(
    val context: Context,
    val scope: CoroutineScope,
    val camera: CameraState,
    val session: NaviSession,
    val live: NaviLiveLocation,
    // F4: Mate Navi's voice (loud / only warnings / mute, O192)
    val speaker: NaviSpeaker,
    private val deskWindow: Boolean,
) {
    // F1: the real position (the car's GPS, else the phone's) - simulated only in the desk window (it must never show
    // where the desk is) and for the test hooks; pictures are only taken of simulated drives (mate-bild.sh)
    var testDrive: Boolean
        get() = NaviKeep.testDrive.value ?: deskWindow
        set(v) { NaviKeep.testDrive.value = v }
    /** The guided route now (the screen's parts get it as Compose state, these steps read it when they run). */
    val guided: uniffi.ferrostar.Route? get() = session.route.value
    // set by the screen at each composition: the traffic layer's switch and the package of the map without the net
    var trafficShown = false
    var offlineMap: RegionPacks.LocalMap? = null

    // a trip lost with the connection (the car switched off at a charging stop): offered as "Fortsetzen", not in tests
    var resume by mutableStateOf<NaviResume.Saved?>(null)
    /** Navi I-086: the own stop held in the trip plan to put another in its place (its place), till a place is picked */
    var replacingStop by mutableStateOf<Position?>(null)
    // Navi L-057 (IDMate L-017): a trip planned in IDmate's route tab and sent to the car - offered like a trip to go on
    // with, looked for at the start and every minute while nothing is guided
    var fromIdmate by mutableStateOf<IdmatePlan.Plan?>(null)
    var routeJson by NaviKeep.routeJson
    // F5: the routes not chosen in the preview, grey under the chosen one (one feature collection)
    var altJson by mutableStateOf<String?>(null)
    var drawnLine by NaviKeep.drawnLine
    var startedAt by NaviKeep.startedAt
    var plannedKm by NaviKeep.plannedKm
    var done by mutableStateOf<TripDone?>(null)
    // the last destinations, as pins on the map (wish of 16.11.2026)
    var pins by mutableStateOf(NaviPins.load(context))
    var recentPins by mutableStateOf(NaviPins.loadPins(context))
    var planError by mutableStateOf<String?>(null)
    /** Navi L-069: why the route goes another way (a closed road, how much longer) - shown with the routes, said at the start */
    var detourNote by mutableStateOf<String?>(null)
    var detourSay: String? = null
    /** Navi L-069 (b): the driver stays on the closed road's route - the closures are not planned round ([choose]). */
    var throughClosure by mutableStateOf(false)
    /** The closure note of the plan round the closure, kept while the driver's own choice runs through it. */
    var detourKept: String? = null
    /** Navi L-069: the words of the way round, said again after a charging stop while the closure still lies ahead. */
    var detourAgain: String? = null
    var limits by NaviKeep.limits
    var destination by NaviKeep.destination
    // Choosing the destination (O169): no trip starts by itself; "Ziel" opens the lists, a place gives the preview, from
    // which the guidance starts. In a test drive the simulated car sets off at TEST_FROM (or a test's own start), otherwise from where the car is.
    var panel by mutableStateOf<NaviStep>(NaviStep.None)
    var purpose by mutableStateOf(Purpose.NEW)
    var target by NaviKeep.target
    var pending by mutableStateOf<Places.Place?>(null)
    // where the car is now (the glide's point), for planning a change or a stop from here
    var carAt by mutableStateOf<Position?>(null)
    var guiding by NaviKeep.guiding
    var book by mutableStateOf(Places.load(context))
    var planned by mutableStateOf<uniffi.ferrostar.Route?>(null)
    var chargeStops by NaviKeep.chargeStops
    // O209: the driver's own stops of the guided trip with their names, for the trip plan; set when a preview is planned
    var ownStops by NaviKeep.ownStops
    var pendingOwn by mutableStateOf<List<Pair<Position, String>>>(emptyList())
    // the level on arrival as the tile shows it, for the trip plan
    var arrivalNow by mutableStateOf<NaviCharge.Arrival?>(null)
    var preview by mutableStateOf<Preview?>(null)
    // the kind of route the trip was started on, kept for going on after a stop (Navi L-055)
    var tripKind by mutableStateOf<NaviSession.Kind?>(null)
    /**
     * What a trip going on after a stop or a restart of Mate brings along (NaviResume), for its destination [to] only: the
     * speeds per stretch (Navi L-056) and the destination's least level (L-077 c) where it goes on over its stops, what the
     * car took against the model (L-077 e) and the driver's answers to the questions on the way (L-077).
     */
    class Resumed(val to: Places.Place, val speeds: ChargeSpeed.Legs?, val least: Double?, val learned: ChargeRolling.Learned?,
                  val asked: app.idmate.mate.navi.charge.NaviChargeAskRules.Saved?)
    // taken by start() for that destination; gone with a preview dropped, another destination started or the trip ended
    var resumed: Resumed? = null
    /**
     * Navi L-082: what the trip being previewed (or about to go on) was planned with in IDmate; null: as set in Mate. The
     * guided trip's are [NaviKeep.tripRules], [start] hands them over - another destination looked at meanwhile has none.
     */
    var planRules by mutableStateOf<TripRules?>(null)
    /** What [r] brings along, for the trip about to start: all of it going on over its stops ([over]), else (planned anew) what the car took and the answers. */
    fun resumeWith(r: NaviResume.Saved, over: Boolean) {
        resumed = Resumed(r.place, r.speeds.takeIf { over }, r.arriveLeast.takeIf { over }, r.learned, r.asked)
    }
    // Navi L-077 (e): what the car took, held while no plan on the way could be made (no level known yet) - kept with the
    // trip and taken by the next plan
    var learnedHeld: ChargeRolling.Learned? = null
    /** Navi L-077 (d): a stop driven past was dropped by Mate - the next check may ask at once (not "just planned"). */
    var askAfterDrop = false
    var routeOptions by mutableStateOf<List<RouteOption>>(emptyList())
    /** The driver tapped one of the routes: it stays chosen when the list is made anew, else the first (Navi L-081). */
    var roadPicked = false
    /** Navi L-068 (a): the traffic's delay now on each route to choose, in minutes; a route not in it is not looked at yet. */
    val traffic = PreviewTraffic<uniffi.ferrostar.Route>()
    val routeDelays get() = traffic.minutes
    /**
     * Navi I-104 (06.12.2026: "dass er im Hintergrund noch irgendwelche Berechnungen ausführt, die er dann auf einmal
     * aufruft, obwohl ich schon 1000-mal abgebrochen habe"): counts every plan begun and every one dropped (the preview
     * closed, the trip ended). What is still being worked out for an earlier count shows nothing, sets no route and
     * opens nothing - a preview opened again for another place no longer passes for the one it was planned for.
     */
    var planEpoch = 0
    // The roads after checking closures, before inserting any automatic charging stops.
    var previewRoads: List<NaviSession.Choice> = emptyList()
    var previewCharging: kotlinx.coroutines.Job? = null
    fun resetPreviewRoads() {
        previewCharging?.cancel()
        previewCharging = null
        previewRoads = emptyList()
    }
    fun dropPlans() { resetPreviewRoads(); planEpoch++; plans.begin(); traffic.clear() }
    /** Navi L-076, L-079: per route the destination's levels - what the trip counts with, the level asked about, what the driver wants there. */
    val arriveRelax = androidx.compose.runtime.mutableStateMapOf<NaviSession.Kind, app.idmate.mate.navi.charge.ArriveLevels>()
    /** Navi L-076: the driver asked for the full reserve at this destination (a stop is planned for it). */
    var arriveFull = false
    // F5: the fast chargers along the shown route, the planned stops apart (GeoJSON: stops, others)
    var chargerJson by mutableStateOf<Pair<String, String>?>(null)
    // System L-099: the other chargers on the map, each with its network's logo (the shown ones are what a tap picks from)
    var chargerOthers by mutableStateOf<List<Charger>>(emptyList())
    // O220: the closed stretches that touched the planned routes - the only closures drawn
    var closedLines by mutableStateOf(session.closureLines)
    // F5: rest stops along it (GeoJSON: service areas, rest areas)
    var restJson by mutableStateOf<Pair<String, String>?>(null)
    var chosen by mutableIntStateOf(0)
    var countdown by mutableIntStateOf(0)
    // F3: where the preview was planned from and to (for planning a stop over another charger), and whether the driver
    // looks at the stops (the preview then does not start by itself)
    var planFrom by mutableStateOf<Triple<Position, Position, List<Position>>?>(null)
    var holdStart by mutableStateOf(false)
    // the plans in the works belong to the newest preview only; a trip started before its charging plan was done waits for it
    val plans = PreviewPlans()
    var startedPending by mutableStateOf<NaviSession.Kind?>(null)
    // the closures of the routes shown are still being looked at (L-095: shown before); a trip started meanwhile is
    // checked against them once they are known (24.11.2026, fault mark 19:26: led into a road it showed as closed)
    var closuresPending by mutableStateOf(false)
    var startedBeforeClosures by mutableStateOf(false)
    var voiceMode by mutableStateOf(speaker.mode)
    // F3: the charging plan checked against the real level every half minute while guiding (as ABRP); a hint offers to
    // plan again from here - shown once per finding until it changes
    var chargeCheck by mutableStateOf<NaviChargeWatch.Result?>(null)
    /** System L-147 V2: when the route was last planned anew for route options the driver changed ("Route neu berechnet"), 0: not shown. */
    var replannedAt by mutableLongStateOf(0L)
    var chargeCheckLeft by mutableStateOf<NaviChargeWatch.Verdict?>(null)
    // N-019 step 1 (E-029): warm the battery before a fast charger - the battery's readings teach the heating rate, and
    // once the next stop is a fast charger nearer than the warming takes, a hint says to start it now (once per charger)
    var preheat by mutableStateOf<Pair<Charger, NaviPreheat.Advice>?>(null)
    var preheatLeft by mutableStateOf<Charger?>(null)
    // Navi L-053: the heating seen for the next fast charger - "Batterie wird geheizt" with what to expect there
    var preheatHeat by mutableStateOf<Pair<Charger, NaviPreheat.HeatingNow>?>(null)
    // Navi T-073, L-052: the hint (or the heating seen) whose outcome is logged at the charger
    var preheatFor by mutableStateOf<Triple<Charger, NaviPreheat.Advice, Long>?>(null)
    // Navi L-058: the travel speed for today, chosen with a long press on the advice sign (or in the preview)
    var speedChooser by mutableStateOf(false)
    // Navi L-027: the place whose sign the driver corrects, null: no card
    var signPlace by mutableStateOf<app.idmate.mate.navi.guide.NaviLimits.Place?>(null)
    // Navi L-059: the travel style - efficient, optimal, fast - before the start in the preview, or on the way
    var styleNow by mutableStateOf(TravelSpeed.style(context))
    var arrowTurn by mutableStateOf(0f)
    // the glide's time, for what moves in the map's beat (the limit sign's breathing) - no frames of its own
    var beat by mutableLongStateOf(0L)
    // where the car is on the screen: its place on the map through the camera's projection (wish of 16.11.2026: "der
    // pfeil gehört zum standort auf der map nicht zum display view")
    var arrowAt by mutableStateOf<DpOffset?>(null)
    val mapFollow = NaviFollow()
    // where the car is: the simulation's start until a trip runs (the puck shows there while waiting too)
    var lastPoint by mutableStateOf<Position?>(if (testDrive) testFrom() else null)
    // System L-089: a stop of the trip plan shown on the map - the camera stays there while the plan is open
    var planLook by mutableStateOf<Position?>(null)
    // System L-096 (22.11.2026: "wenn man neben den Routenplaner klickt, soll dieser aufbleiben, weil man hat ja auf die
    // Karte geklickt"): a place or charger picked on the map while the trip plan or the preview is open - its card beside
    // them, they stay open
    var sidePick by mutableStateOf<NaviStep.Pick?>(null)
    // System L-092: the stop whose alternatives are on the map, the stations shown, the one tapped
    var altFor by mutableStateOf<Charger?>(null)
    var altMarks by mutableStateOf<List<NaviTripPlan.Option>>(emptyList())
    var altPicked by mutableStateOf<NaviTripPlan.Option?>(null)
    val driveZoom = doubleArrayOf(NaviZoom.NEAR)
    // Navi I-114: the map's size and how far the tiles at the bottom left reach (from the left, and up from the bottom), in
    // dp - the camera holds the car clear of them ([NaviFocus]); the padding in use glides there (start, bottom)
    var mapSize by mutableStateOf(androidx.compose.ui.unit.DpSize.Zero)
    var tilesReach by mutableStateOf(androidx.compose.ui.unit.DpSize.Zero)
    val focusPad = floatArrayOf(0f, 0f)
    // Navi L-078: the faster route the driver looks at beside the guided one (the map on the stretch where they differ),
    // and how far the card of the two roads reaches down from the map's top (dp) - the camera keeps the stretch below it
    var fasterLook by mutableStateOf<app.idmate.mate.navi.guide.NaviFaster.Offer?>(null)
    var fasterCardBottom by mutableStateOf(0f)
    // the controls while guiding only 5 s after the start and after a touch of the screen (O183); a touch is watched
    // without taking it, so the map still moves and pinches
    var controlsAt by mutableLongStateOf(0L)
    var controlsShown by mutableStateOf(false)

    /** The guided [route]'s line on the map (Navi I-083: noted with the route, so a new route is never left undrawn). */
    // Navi I-109 (06.12.2026: "Die Straßenmarkierung ist gerade die Autobahn wieder geradeaus weitergefahren, während die
    // Abbiegehinweise gesagt haben, fahr bitte ab, weil ich hier laden muss"): the line on the map ([routeJson]) is drawn
    // here too, whoever calls - the charging plan done while driving set only the car's track, and the watch for a route
    // not drawn (I-083) took the route for drawn; the map kept the line of the route without the stops
    private var shownFor: uniffi.ferrostar.Route? = null
    fun drawRoute(route: uniffi.ferrostar.Route) {
        // A reroute in the background must not replace the road selected in an open preview.
        if (panel !is NaviStep.Preview && (shownFor !== route || routeJson == null)) show(route)
        drawnLine = NaviRoute.smooth(raw(route)); NaviKeep.drawnFor = route
    }
    fun show(route: uniffi.ferrostar.Route) {
        shownFor = route
        val raw = route.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
        val drawn = NaviRoute.smooth(raw)
        routeJson = NaviRoute(drawn).geoJson()
        destination = raw.lastOrNull()
        plannedKm = route.distance / 1000
        Log.i(TAG, "line smoothed: ${raw.size} -> ${drawn.size} points")
    }
    /** One of the routes chosen in the preview: on the map, its figures in the panel, the countdown afresh. */
    fun pick(i: Int) {
        val o = routeOptions.getOrNull(i) ?: return
        chosen = i; planned = o.route; preview = o.preview; show(o.route)
        // Navi L-076: the least level this route was planned with holds for the whole trip
        if (!guiding) arriveRelax[o.kind]?.let { NaviKeep.arriveLeast = it.least }
        altJson = routeOptions.filterIndexed { k, _ -> k != i }.takeIf { it.isNotEmpty() }?.let { others ->
            org.json.JSONObject().put("type", "FeatureCollection").put("features", org.json.JSONArray(others.map { org.json.JSONObject(NaviRoute(NaviRoute.smooth(raw(it.route))).geoJson()) })).toString()
        }
    }
    /**
     * Navi L-029 step F: the charging plan of [route] kept up to date while driving - its stops (the driver's own at a
     * charger among them, never left out) checked every few km against the real level.
     */
    /**
     * Navi I-071: the speeds the plan on [r] counts with - the map's limits on it (once loaded for this route), the driver's
     * own speed where there is none, 80 through the road works ahead (TomTom, on this route).
     */
    fun paceOf(r: uniffi.ferrostar.Route): (Double, Position, Double) -> Double {
        val lim = NaviKeep.limits.value?.takeIf { it.of(r) }?.walker()
        val works = if (session.route.value === r) NaviKeep.trafficAhead.value.filter { NaviTraffic.onOurWay(it) && NaviTraffic.shownKind(it) == 9 }
            .map { it.alongM to maxOf(it.endM, it.alongM + 100) } else emptyList()
        // Navi L-056: the speeds recommended per stretch, where the trip has them (the driver's own speed otherwise).
        // Navi I-077 (29.11.2026: "laut Auto 260 km Restreichweite und Mate sagt, ich komme in 140 km mit 10 % an … als
        // wenn der Ladestopp zu früh kalkuliert wird"): the way ahead counted at the advice only as far as the driver
        // really drives - no faster than the speed learned on the open motorway (NaviPace); the advice stays the sign
        NaviKeep.speedLegs.value?.let { legs ->
            val stops = chargeStops.sortedBy { it.atM }
            val f = ChargeSpeed.legs(legs.of(stops), stops.map { it.atM } + r.distance, lim ?: { null })
            val cruise = NaviPace.cruise(context)
            return { m, p, base -> f(m, p, base).let { v -> ChargeSpeed.asDriven(v, base, cruise) }
                .let { v -> if (works.any { (a, b) -> m in a..b }) minOf(v, NaviPace.WORKS_KMH) else v } }
        }
        return NaviPace.along(lim, NaviPace.cruise(context), works)
    }
    /**
     * Navi I-084 (29.11.2026: "Er zeigt den aktuellen Akkustand beim Laden hier an, aber nicht am Zwischenziel und
     * Endziel"): the level at each point of the guided route [g] - from the level now along the plan's own model on this
     * route (the rolling check), each charging stop still ahead charging up to its leaving level; standing at a charging
     * stop, it charges up to the charge target first (L-062), else to the plan's level. Null without the model.
     */
    fun levelsNow(t: TripState.Navigating, g: uniffi.ferrostar.Route): ((Double) -> Double)? {
        val roll = NaviKeep.rolling?.takeIf { NaviKeep.rollingRoute === g && !testDrive } ?: return null
        val car = CarDataService.car(context) ?: return null
        val driven = g.distance - t.progress.distanceRemaining
        val soc = car.socPercent
        val here = NaviKeep.stoppedAt.value ?: NaviKeep.atCharger.value
        val chargingTo = here?.let { NaviKeep.chargeTarget.value?.percent ?: it.leavePercent }
        val ahead = NaviKeep.stillToCharge(t).filter { it !== here }.map { roll.alongM(it.charger) to it.leavePercent }
        return NaviTripPlan.levelAlong(soc, driven, { m -> soc - roll.levelAt(driven, soc, m) }, ahead, chargingTo)
    }
    /**
     * Navi I-085 (29.11.2026: "die Zeiten bleiben nicht aktuell. Da steht dauerhaft die Zeit der Berechnung und nicht die
     * Zeit, wenn ich jetzt losfahren würde"): seconds the car still stands at the charging stop it is at - what is left to
     * its charge target (L-062), 0 once reached; the stop's whole planned stay only before a target is worked out.
     */
    fun waitHereS(): Double {
        val here = NaviKeep.stoppedAt.value ?: NaviKeep.atCharger.value ?: return 0.0
        return NaviKeep.chargeTarget.value?.let { if (it.ready) 0.0 else it.minutes * 60 } ?: (here.stayMinutes * 60)
    }
    /** The charging still ahead in seconds: the stops ahead with their stay, the one the car stands at with what is left (I-085). */
    fun chargingAheadOf(t: TripState.Navigating): Double {
        val here = NaviKeep.stoppedAt.value ?: NaviKeep.atCharger.value
        return NaviKeep.stillToCharge(t).filter { it !== here }.sumOf { it.stayMinutes } * 60 + waitHereS()
    }
    fun guidedTrack(r: uniffi.ferrostar.Route, car: EnergyModel.Car) =
        ChargePlanner.track(r, car, heights = NaviKeep.heights, weather = NaviKeep.weather, speed = paceOf(r))
    /**
     * Navi L-077 (c): the least level at the destination where it is not the reserve - a charger there (the least level of
     * a charging stop, L-076), home with a wallbox (the driver's value for home); null: the reserve. Navi L-082: the level
     * a trip from IDmate was planned with goes before all of them.
     */
    fun destinationLeast(dest: Position): Double? {
        NaviKeep.tripRules.value?.atDestination?.let { return it }
        val s = net.prototux.aare.Settings(context)
        if (Places.isHomeWithWallbox(book, dest.latitude, dest.longitude)) return s.chargeMinAtHome.toDouble()
        if (ChargerIndex.get(context).near(dest, OWN_CHARGER_M, 0).isNotEmpty()) return ChargePlanner.Rules.of(s, trip = false).atCharger
        return null
    }
    /**
     * The plan on the way for [route], the car [fromM] along it (a route partly driven already: the plan starts there, not
     * at its start with nothing taken yet). Navi L-077 (e): [earlier] what the car took against the model so far on this
     * trip - from the plan before ([learnedHeld] while there was none); none for a new trip ([start]).
     */
    fun startRolling(route: uniffi.ferrostar.Route, fromM: Double = 0.0, earlier: ChargeRolling.Learned? = NaviKeep.rolling?.learned() ?: learnedHeld) {
        learnedHeld = null
        val car = CarDataService.car(context) ?: run { NaviKeep.rolling = null; learnedHeld = earlier; return }
        val index = ChargerIndex.get(context)
        val own = ownStops.mapNotNull { (p, _) -> index.near(p, OWN_CHARGER_M, 0).minByOrNull { GeoMath.metres(it.at, p) } }
        // Navi L-077 (c) (06.12.2026: the destination was a charger, the plan on the way went over another charger to
        // reach it with the reserve of 30 %): the least level of the destination as the trip was planned (L-076) - worked
        // out from the destination where nothing says it (a trip taken up after a restart of Mate, a plan still pending)
        (target?.let { Position(longitude = it.lon, latitude = it.lat) } ?: destination)?.let { dest ->
            val there = destinationLeast(dest)
            // Navi L-079: what the driver wants at this destination - below it the level on the tile is framed
            NaviKeep.arriveWanted = there
            if (NaviKeep.arriveLeast == null && there != null) { NaviKeep.arriveLeast = there
                chargeLog("charging on the way: at least %.0f %% at the destination (a charger or home there, or as planned in IDmate), not the reserve".format(java.util.Locale.ROOT, there)) }
        }
        // Navi L-077 (e): what the car took against the model so far on this trip goes on with the new plan
        earlier?.let { e -> if (e.km >= 1 && e.modelPercent > 0) chargeLog("charging on the way: the plan goes on with what the car took so far - %.1f %% against the model's %.1f %% over %.0f km (x%.2f)"
            .format(java.util.Locale.ROOT, e.takenPercent, e.modelPercent, e.km, e.takenPercent / e.modelPercent)) }
        NaviKeep.rolling = ChargeRolling(guidedTrack(route, car), car, ChargePlanner.Rules.of(net.prototux.aare.Settings(context)), index::near,
            car.socPercent, chargeStops.map { it.charger }.filter { it !in own }, own, ChargeBuffer.of(context).missPer100, earlier, fromM,
            // System L-128: each stretch with its circumstances into the model data (not from a test drive)
            detail = { s -> if (!testDrive) ModelRecords.stretch(context, s, car) }) { missed, km ->
            // a test drive's level is made up: it taught the hit list all the same (found with System L-128)
            if (testDrive) { chargeLog("charging: stretch of %.0f km of a test drive - not kept in the hit list".format(java.util.Locale.ROOT, km)); return@ChargeRolling }
            ChargeBuffer.note(context, missed, km)
            chargeLog("charging: stretch of %.0f km driven, the car used %+.1f %% more than the model said (hit list)".format(java.util.Locale.ROOT, km, missed))
        }
        NaviKeep.rollingRoute = route; NaviKeep.rollingDriven = fromM
    }
    /** A planned route as an option of the preview: its figures, its charging stops and the route as a list (L-035). */
    fun optionOf(c: NaviSession.Choice, car: EnergyModel.Car?, name: String, own: List<Pair<Position, String>>, destination: String,
                 pendingCharge: Boolean = false): RouteOption {
        val r = c.route
        val wh = c.drive?.wh ?: car?.let { NaviCharge.energyWh(r.steps, null, it) }
        val plan = c.charging
        val pct = plan?.arrivePercent ?: if (car != null && wh != null) car.socPercent - wh / car.capacityWh * 100 else null
        // Navi L-079: a charge is needed below the least level this route was planned with; below what the driver wants
        // at the destination the level is framed only
        val reserve = NaviCharge.reservePercent(context, rulesShown)
        val wanted = arriveRelax[c.kind]?.wanted ?: reserve
        val least = arriveRelax[c.kind]?.let { it.least ?: it.wanted } ?: reserve
        val roadS = NaviWayTime.wholeS(r)
        // Navi L-085: a road with a learned time has the driver's own speed in it already
        val drive = c.drive?.without(app.idmate.mate.navi.route.LearnedTimes.spans(r))
        val minutes = (drive?.seconds(roadS) ?: roadS) / 60.0 + (plan?.stayMinutes ?: 0.0)
        return RouteOption(c.kind, r, Preview(name, r.distance / 1000, minutes,
            wh?.let { it / 1000 }, pct, pct != null && pct < least, plan?.stops.orEmpty(),
            NaviTripPlan.legSpeeds(planRows(r, own, plan?.stops.orEmpty(), destination, pct, session.viasOf(r), car, drive), c.speed?.kmh), pending = pendingCharge, speed = c.speed,
            styles = c.styles, low = pct != null && pct < wanted))
    }
    /**
     * A preview left without starting: while guiding the guided route comes back on the map (16.11.2026: "Abbrechen"
     * of a new preview took the line of the running trip away), otherwise the map is empty again.
     */
    fun dropPreview() {
        dropPlans()
        val g = session.route.value
        preview = null; routeOptions = emptyList(); altJson = null
        resumed = null; planRules = null; styleNow = TravelSpeed.style(context)
        if (guiding && g != null) show(g) else routeJson = null
    }
    fun end() {
        // ended close to the destination: it counts for "Letzte Ziele" (Navi I-001)
        (session.state.value.tripState as? TripState.Navigating)?.let { t ->
            if (guiding && !testDrive) { NaviKeep.notePin(context, t.progress.distanceRemaining < END_NEAR_M); pins = NaviPins.load(context) } }
        startedPending = null
        dropPlans(); NaviKeep.arriveLeast = null; NaviKeep.arriveWanted = null
        app.idmate.mate.navi.charge.NaviChargeAsk.reset(); resumed = null; learnedHeld = null
        NaviKeep.tripRules.value = null; planRules = null
        session.stop(); guiding = false; panel = NaviStep.None; routeJson = null; drawnLine = emptyList(); NaviKeep.drawnFor = null; target = null; limits = null
        NaviKeep.rolling = null
        NaviKeep.speedLegs.value = null; NaviKeep.speedStep.value = null
        NaviResume.clear(context)
        // Navi I-090: the trip kept in memory goes too - else "Fortsetzen" took it up again at once, over its old stops
        resume = null
        NaviKeep.keptTarget.value = null
        NaviKeep.chargeOverrides.value = emptyList(); NaviKeep.noCharge.value = emptyList()
        Log.i(TAG, "guidance ended by the driver")
    }
    /**
     * The trip as it is, kept for going on after a stop or an update of the app (Navi L-055): the destination, the own stops
     * ahead, the route's kind, the charging stops and the guided route's line. A real trip only.
     */
    fun saveTrip() {
        if (testDrive) return
        val p = target ?: pending ?: return
        val g = session.route.value
        runCatching { NaviResume.save(context, p, ownStops, kind = tripKind?.let { session.roadKind.name }, stops = chargeStops, line = g?.let { raw(it) }.orEmpty(),
            speeds = NaviKeep.speedLegs.value, arriveLeast = NaviKeep.arriveLeast, learned = NaviKeep.rolling?.learned() ?: learnedHeld,
            asked = app.idmate.mate.navi.charge.NaviChargeAsk.memory.save(), rules = NaviKeep.tripRules.value) }
    }
    fun start() {
        val route = planned ?: return
        previewRoads = emptyList()
        // what a trip going on brings along - for its own destination only
        val back = resumed?.takeIf { r -> pending?.let { it.lat == r.to.lat && it.lon == r.to.lon } == true }
        resumed = null
        // Navi L-082: what this trip was planned with in IDmate holds from now on, or nothing of the trip before
        NaviKeep.tripRules.value = planRules; planRules = null
        styleNow = TravelSpeed.style(context)
        session.routeOptions = RouteOptions.of(net.prototux.aare.Settings(context))
        // Navi L-077 (e): what the car took against the model goes on with the same trip only - kept with it (going on
        // after a stop or a restart of Mate), or the trip guided now planned again for its destination (stops added or
        // reordered, planned anew on a question); a new destination starts from nothing
        val sameTrip = guiding && target?.let { t -> pending?.let { it.lat == t.lat && it.lon == t.lon } } == true
        val earlier = back?.learned ?: if (sameTrip) NaviKeep.rolling?.learned() ?: learnedHeld else null
        // the charging stops planned for it (O182), so the battery on arrival counts their charge while driving
        chargeStops = preview?.stops.orEmpty()
        // Navi L-056: the speeds recommended per stretch (a trip going on after a stop brings its own)
        NaviKeep.speedLegs.value = back?.speeds ?: preview?.speed?.let { ChargeSpeed.Legs.of(it, chargeStops) }
        NaviKeep.speedStep.value = null
        NaviKeep.speedLegs.value?.let { chargeLog("charging: speeds per stretch ${it.describe()}") }
        // started before the charging plan was done: the trip goes on over its stops once it is (switchToPlan)
        startedPending = if (preview?.pending == true) routeOptions.getOrNull(chosen)?.kind else null
        startedBeforeClosures = closuresPending
        // Navi L-069: said once as the trip starts, so the way round a closed road is no riddle
        detourSay?.let { speaker.warn(it); detourSay = null }
        NaviKeep.throughClosure = throughClosure
        // Navi L-069: jams on the chosen route said at the start too, not only shown ("Hey, fahr mal bitte nicht da lang,
        // weil dort erwartest du einfach mal eine Stunde Stau")
        routeOptions.getOrNull(chosen)?.let { routeDelays[it.kind] }?.takeIf { it >= JAM_SAY_MIN }?.let {
            speaker.warn(context.getString(net.prototux.aare.R.string.mate_navi_route_jam_say, it)) }
        if (closuresPending) net.prototux.aare.DiagLog.add("route: started before the closures were looked at - checked once they are", area = "NAVI")
        if (startedPending != null) chargeLog("charging: started before the charging plan was done - it follows")
        ownStops = pendingOwn
        panel = NaviStep.None
        target = pending
        // Navi L-077 (c): the destination's least level of this very trip - of the route chosen in the preview, or kept
        // with the trip going on (startRolling works it out from the destination where neither says it)
        NaviKeep.arriveLeast = back?.least ?: routeOptions.getOrNull(chosen)?.let { arriveRelax[it.kind] }?.least
        // Navi L-077: a new trip has asked nothing yet; a trip going on keeps the driver's answers (kept with it over a restart)
        val asked = back?.asked
        if (asked != null) app.idmate.mate.navi.charge.NaviChargeAsk.restore(asked)
        else if (!NaviKeep.continuing) app.idmate.mate.navi.charge.NaviChargeAsk.reset()
        // Navi L-068: this is the road the driver chose - every later route of the trip keeps to it
        session.direction = raw(route)
        // kept for "Fortsetzen" over a lost connection - a real trip only; with its charging stops and its line (L-055)
        tripKind = routeOptions.getOrNull(chosen)?.kind ?: tripKind ?: NaviSession.Kind.FAST
        session.roadKind = tripKind ?: NaviSession.Kind.FAST
        session.go(route, simulate = testDrive)
        learnedHeld = null
        startRolling(route, earlier = earlier)
        // Navi I-082: the way on and the charge target kept at a stop belong to the trip that goes on, not to a new one
        if (!NaviKeep.continuing && !testDrive) { runCatching { NaviResume.clearKept(context) }; NaviKeep.keptTarget.value = null }
        saveTrip()
        resume = null
        guiding = true
        // the speed limits along it, asked once from Valhalla (the route itself brings none)
        limits = null
        scope.launch { limits = NaviLimits.load(context, raw(route), route).also { Log.i(TAG, "speed limits: " + (if (it == null) "none" else "loaded")) } }
        drawRoute(route)
        // a new trip plans its stops again (taken out only for the trip it was done on)
        if (!NaviKeep.continuing) NaviKeep.noNewStops = false
        // a trip going on after a stop keeps its way driven, its time and its level at the start
        if (!NaviKeep.continuing || startedAt == 0L) {
            startedAt = android.os.SystemClock.elapsedRealtime()
            NaviKeep.startTrip(CarDataService.car(context)?.socPercent)
        }
        NaviKeep.continuing = false
        // the picture tool takes this line as the source: "simulated" only for a test drive (a live trip said "simulated"
        // at first, 16.11.2026 - pictures of the real position would have been allowed)
        Log.i(TAG, "position source: %s; route %.1f km, %d steps".format(if (testDrive) "simulated" else live.source ?: "live", route.distance / 1000, route.steps.size))
    }
}
