// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.guide.CarFixes
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.route.NaviRoute
import app.idmate.mate.navi.route.NaviServer
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTrack
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.route.Preview
import app.idmate.mate.navi.traffic.NaviJams
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.theme.Mate
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.rememberCameraState
import org.maplibre.compose.map.MapOptions
import org.maplibre.compose.map.OrnamentOptions
import org.maplibre.compose.map.RenderOptions
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

/**
 * Mate's own navigation (O34, projekt/navi-app_v0.1.md): the map on the whole car screen, drawn by MapLibre from the own
 * vector tiles, and a guided trip by Ferrostar on a route of the own Valhalla. Until the tile server is rebuilt
 * (projekt/kartenserver-zusammenlegen_v0.1.md) tiles and routes come from the build PC through `adb reverse`
 * (8080, 8002); the style is a stand-in in Mate's map colours without lettering (no glyphs on the device yet, D-10).
 * Step 3b: a fixed test trip, driven by a simulated position along the route.
 */
@Composable
internal fun MateNaviScreen(modifier: Modifier, driving: Boolean = false, carName: String = "", driverOnRight: Boolean = false) {
    val context = LocalContext.current
    NaviWayTime.load(context)      // Navi I-091: the town surcharge the drives taught, for every time shown
    // F1: the real position (the car's GPS, else the phone's) - simulated only in the desk window (it must never show
    // where the desk is) and for the test hooks; pictures are only taken of simulated drives (mate-bild.sh)
    val deskWindow = remember(carName) {
        val desktop = carName.contains("desktop head unit", ignoreCase = true)
        // Keep the trip over the screen coming and going, but never carry the simulation to another car.
        if (NaviKeep.testDrive.value == null || NaviKeep.car != carName) {
            NaviKeep.testDrive.value = desktop
            NaviKeep.car = carName
        }
        desktop
    }
    val night = net.prototux.aare.ui.theme.LocalCarNight.current
    // with the net the map server's address, whose tiles come from the packages on the device where they have them
    // (PackFirst, Navi I-120); without it the packages alone
    naviFpsSetting = remember(context) { net.prototux.aare.Settings(context).naviFps }
    val online = rememberOnline(context)
    // the package that covers where the car is (its last fix), the test start only without one
    val offlineMap = remember(online) { if (online) null else (CarFixes.last.value?.let { it.longitude to it.latitude } ?: (testFrom().longitude to testFrom().latitude))
        .let { (lon, lat) -> RegionPacks.mapFor(context, lon, lat) } }
    LaunchedEffect(online, offlineMap) { Log.i(TAG, "map source: " + (offlineMap?.file?.parentFile?.name?.let { "package $it (offline)" } ?: "server, the packages on the device first")) }
    // F2: the traffic layer follows its switch in the route options
    val trafficShown = NaviTrafficSwitch.on.value ?: net.prototux.aare.Settings(context).trafficShown
    val style = remember(night, offlineMap, trafficShown) { BaseStyle.Json(mapStyle(context, night, offlineMap)) }
    // the loaded style's own sources (the guiding veil's among them)
    val styleState = org.maplibre.compose.style.rememberStyleState()
    val camera = rememberCameraState(CameraPosition(target = testFrom(), zoom = START_ZOOM))
    val scope = rememberCoroutineScope()
    val parts = remember { NaviServer.install(context); RouteOptions.of(net.prototux.aare.Settings(context)).let { o -> NaviKeep.parts(context, o) { sc, lv -> NaviSession(sc, NaviServer.valhalla(context), NaviServer.client(context), o, lv) } } }
    val session = parts.first
    // Navi I-088: an own stop at a charger is a charging stop of the plan - for every route asked for
    // System I-180: the list of chargers is read on first use of a route, not on the screen's thread when it opens
    remember(session) { session.ownChargerAt = { p -> !NaviKeep.noChargeAt(p) && ChargerIndex.get(context).near(p, OWN_CHARGER_M, 0).isNotEmpty() }; 0 }
    val live = parts.second
    // left while guiding, the trip goes on (the voice and the car's displays from NaviKeep); otherwise it ends here
    DisposableEffect(session) { onDispose { if (!NaviKeep.guiding.value) session.stop() } }
    val st = remember { NaviScreenState(context, scope, camera, session, live, parts.third, deskWindow) }
    st.trafficShown = trafficShown; st.offlineMap = offlineMap
    with(st) {
        // the guided route (F1: changes after a new route); the warnings along it come from NaviKeep (O193/O194)
        val guided by session.route.collectAsState()
        val previewing = panel is NaviStep.Preview
        val chargeRoute = if (routeJson == null) null else if (guiding && !previewing) guided ?: planned else planned
        val chargeAt = (if (guiding && !previewing) chargeStops else preview?.stops.orEmpty()).map { it.charger.at }
        val planningMap = previewing || panel == NaviStep.Plan
        TripEffects(guided, chargeRoute, chargeAt, planningMap)
        val nav by session.state.collectAsState()
        val carState by net.prototux.aare.car.CarData.state.collectAsState()
        // only while Mate guides: after "Navigation beenden" Ferrostar keeps its last state, the panels must not
        val trip = if (guiding) nav.tripState as? TripState.Navigating else null
        val here = trip?.snappedUserLocation
        // the jams' stretches on the route line (17.11.2026), recomputed for new traffic and every 200 m driven
        val aheadNow = NaviKeep.trafficAhead.value
        val flowNow = NaviKeep.flowAhead.value
        GuideEffects(guided, trip, nav, aheadNow)
        // Smooth motion (UI-05, wishes of 16.11.2026): the positions come once a second; between two of them the car glides
        // along the smoothed line (so it stays on it in curves), its own heading the line's direction 10 m behind to 10 m
        // ahead. The camera follows it and turns calmly towards the way 30 m ahead; the arrow turns by itself against it.
        val track = remember(drawnLine) { if (drawnLine.size >= 2) NaviTrack(drawnLine) else null }
        val glide = remember(track) { track?.let { Glide(it).apply { label = if (testDrive) "simulated" else "live" } } }
        CameraEffects(here, glide, trip)
        // the whole display, like the other navigation apps (the shell lets it under the controls at the bottom left)
        // no scale bar, compass, logo or attribution button of the library: nothing on the map that does not help to drive.
        // Made once: a new object on every position made the map take its options anew each time.
        val options = remember(mapFps()) { MapOptions(renderOptions = RenderOptions(maximumFps = mapFps()), ornamentOptions = OrnamentOptions.AllDisabled) }
        val drivenStep = guided?.let { g -> trip?.let { ((g.distance - it.progress.distanceRemaining) / 200).toInt() } } ?: 0
        val jamJson = remember(guided, aheadNow, flowNow, drivenStep, guiding) {
            val g = guided
            if (!guiding || g == null || (aheadNow.isEmpty() && flowNow.isEmpty())) null
            // cut from the drawn (smoothed) line itself, so the colour covers it exactly ("die Einfärbung ist auf der Linie,
            // nicht die Linie selbst", 17.11.2026)
            else run {
                val raw = g.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
                val drawn = NaviRoute.smooth(raw)
                fun len(l: List<Position>) = (1 until l.size).sumOf { GeoMath.metres(l[it - 1], l[it]) }
                val scale = len(raw).let { r -> if (r > 0) len(drawn) / r else 1.0 }
                NaviJams.stretches(drawn, aheadNow, drivenStep * 200.0, flowNow, scale)
            }.also { (a, b, c) ->
                Log.i(TAG, "route traffic: slow ${a.split("\"Feature\"").size - 1}, jam ${b.split("\"Feature\"").size - 1}, standing ${c.split("\"Feature\"").size - 1} stretches") }
        }
        // Navi I-070: the road works on the route line as their stretch (the long works were not shown once entered)
        val worksLineJson = remember(guided, aheadNow, drivenStep, guiding) {
            val g = guided
            if (!guiding || g == null || aheadNow.none { NaviTraffic.shownKind(it) == 9 }) null else {
                val raw = g.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
                val drawn = NaviRoute.smooth(raw)
                fun len(l: List<Position>) = (1 until l.size).sumOf { GeoMath.metres(l[it - 1], l[it]) }
                val scale = len(raw).let { r -> if (r > 0) len(drawn) / r else 1.0 }
                NaviJams.worksStretches(drawn, aheadNow, drivenStep * 200.0, scale)
            }
        }
        // O237 ("im Stau die Zeit im Stau anzeigen"): what each jam ahead costs ("+4 min" at it, as Google) and, inside one,
        // the time to its end in the trip's tile
        val jams = remember(guided, aheadNow, flowNow, drivenStep, guiding) {
            val g = guided
            if (!guiding || g == null || (aheadNow.isEmpty() && flowNow.isEmpty())) emptyList()
            else NaviJams.jams(aheadNow, flowNow, drivenStep * 200.0) { m -> freeMs(g, m) }
        }
        val jamLabels = remember(jams, guided) {
            val g = guided ?: return@remember emptyList()
            val raw = g.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
            jams.take(JAM_LABELS).map { j -> pointAt(raw, j.midM) to "+" + Math.round(j.delayS / 60.0).coerceAtLeast(1) + " min" }
        }
        // O206: the next stop on the way (a charging stop or the driver's own), placed once per guided route; also the
        // trip plan's stops (O209)
        val stopMarks = remember(guided, app.idmate.mate.navi.route.LearnedTimes.version) {
            guided?.let { r -> NaviStops.marks(raw(r), NaviWayTime.steps(r),
                r.waypoints.drop(1).dropLast(1).map { Position(longitude = it.coordinate.lng, latitude = it.coordinate.lat) }) }.orEmpty()
        }
        // the charging still ahead counts into the arrival, as the preview and Google show it (it said 3 h 28 min where the
        // preview said 3 h 56 min with two stops, 16.11.2026)
        // with the stop the car stands at now (it charges there before going on)
        val chargingAheadS = if (trip == null) 0.0 else chargingAheadOf(trip) +
            // F2: and what the incidents ahead cost (Valhalla's times know no traffic), as Google's arrival does
            (guided?.let { g -> NaviKeep.arrivalDelayS(g, g.distance - trip.progress.distanceRemaining) } ?: 0.0)
        BoxWithConstraints(modifier.background(Mate.mapLand).pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    if (e.changes.any { it.pressed && !it.previousPressed }) controlsAt = android.os.SystemClock.uptimeMillis()
                }
            }
        }) {
            // Navi I-114: the map's size, for where the camera holds the car clear of the tiles
            val size = androidx.compose.ui.unit.DpSize(maxWidth, maxHeight)
            androidx.compose.runtime.SideEffect { if (st.mapSize != size) st.mapSize = size }
            NaviMap(st, style, styleState, options, night, planningMap, trafficShown, jamJson, worksLineJson, jamLabels, aheadNow)
            NaviTurnArea(st, here, trip)
            NaviPanels(st, guided, trip, here, stopMarks, driving, driverOnRight)
            NaviTripTiles(st, guided, trip, glide, carState, stopMarks, jams, chargingAheadS)
            NaviHints(st, guided, trip, stopMarks, jams, chargingAheadS, trafficShown)
        }
    }
}
