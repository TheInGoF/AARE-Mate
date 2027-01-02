// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.idmate.mate.core.CarMotion
import app.idmate.mate.navi.route.Preview
import kotlinx.coroutines.launch
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

/** How often the standing car is looked at without a route (Navi I-126). */
private const val STANDING_LOOK_MS = 200L

/** The car on the map: it glides between positions, the camera follows it and comes back after a touch; the controls shown for a while after a touch (from MateNaviScreen, System E-061). */
@Composable
internal fun NaviScreenState.CameraEffects(here: uniffi.ferrostar.UserLocation?, glide: Glide?, trip: TripState.Navigating?) {
    LaunchedEffect(here, glide) {
        val g = glide ?: return@LaunchedEffect
        here ?: return@LaunchedEffect
        g.next(here.coordinates.lat, here.coordinates.lng, android.os.SystemClock.uptimeMillis())
    }
    // F1: not guiding and not testing - the map shows where the car is and follows it, as Google Maps does before a trip
    // Navi I-126 (02.01.2027: "Der Pfeil springt alle 1–2 s ein Stück vorwärts, statt wie bei laufender Route … flüssig
    // weiterzulaufen"): between two positions the car is carried on, at the map's rate as while guiding
    LaunchedEffect(testDrive, guiding) {
        if (testDrive || guiding) return@LaunchedEffect
        val motion = CarMotion()
        launch {
            live.locationUpdates(1000).collect { l ->
                val p = Position(longitude = l.longitude, latitude = l.latitude)
                carAt = p
                motion.place(p, if (l.hasBearing()) l.bearing.toDouble() else null, android.os.SystemClock.uptimeMillis(),
                    if (l.hasSpeed()) l.speed.toDouble() else null)
            }
        }
        var shown: Position? = null
        var heading: Double? = null
        var turnAt = 0L
        while (true) {
            val now = android.os.SystemClock.uptimeMillis()
            motion.at(now)?.let { (p, h) ->
                // without a route no tiles: the car back in the middle of the width (Navi I-114: the padding of the last trip is not kept)
                val follow = mapFollow.following && panel == NaviStep.None
                val want = camera.position.copy(target = p, bearing = 0.0, tilt = 0.0,
                    padding = PaddingValues(top = minOf(camera.position.padding.calculateTopPadding(), NaviFocus.top(mapSize.height.value).dp)))
                lastPoint = p
                if (follow && want != camera.position) camera.position = want        // its move places the car (the collector below)
                else if (p != shown || arrowAt == null) camera.projection?.screenLocationFromPosition(p)?.let { arrowAt = it }
                shown = p
                // a bend turns the arrow along, not in one step
                if (h != null) heading = heading?.let { CarMotion.turned(it, h, now - turnAt) } ?: h
                turnAt = now
                heading?.let { arrowTurn = (((it - camera.position.bearing + 540) % 360) - 180).toFloat() }
            }
            // standing: looked at a few times a second only, nothing moves
            val step = if (motion.moving(now)) 1000L / mapFps() else STANDING_LOOK_MS
            kotlinx.coroutines.delay(step - (android.os.SystemClock.uptimeMillis() - now).coerceAtMost(step - 1))
        }
    }
    // Catch a gesture onset (including double-tap zoom) at camera speed, once per transition.
    // The map's pointer observer extends the pause while the fingers are moving, even if MapLibre
    // keeps the same movement flag across multiple swipes. Without guidance only the centre key returns.
    LaunchedEffect(camera) {
        androidx.compose.runtime.snapshotFlow { camera.isCameraMoving && camera.moveReason == org.maplibre.compose.camera.CameraMoveReason.GESTURE }
            .collect { if (it && (guiding || !testDrive)) mapFollow.gestureStarted(android.os.SystemClock.uptimeMillis()) }
    }
    // the car placed anew on every move of the camera (a touch, a pinch, the glide back), not only at the loop's rate
    LaunchedEffect(camera) {
        androidx.compose.runtime.snapshotFlow { camera.position }.collect {
            lastPoint?.let { pt -> camera.projection?.screenLocationFromPosition(pt)?.let { at -> arrowAt = at } }
        }
    }
    // a panel that puts its own picture on the map (the preview's routes, the last destinations' pins) holds the camera
    // while the car drives on (16.11.2026: a new preview while guiding stayed at the car); about 1 s after it closes the
    // camera glides back
    val overview by androidx.compose.runtime.rememberUpdatedState(panel is NaviStep.Preview || panel == NaviStep.Recent || panel is NaviStep.Pick)
    // F5: the driving zoom by speed and the next turn (NaviZoom), gliding; the arrow keeps its size at it
    val nextTurnM by androidx.compose.runtime.rememberUpdatedState(trip?.progress?.distanceToNextManeuver)
    LaunchedEffect(glide, guiding) {
        if (!guiding) return@LaunchedEffect
        val g = glide ?: return@LaunchedEffect
        var lastZoomAt = android.os.SystemClock.uptimeMillis()
        // A plain timer at the map's rate (mapFps). Asking Compose for every display frame (withFrameMillis) kept it
        // running 60 times a second for nothing - measured as most of the CPU while driving (O168).
        while (true) {
            val now = android.os.SystemClock.uptimeMillis()
            g.at(now)?.let { p ->
                g.measure(now, p)
                if (overview) mapFollow.pause(now, 1000L)
                if (planLook != null || fasterLook != null) mapFollow.pause(now)
                val kmh = (NaviDebug.speedKmh ?: g.smoothSpeedMs?.let { it / (if (session.simulating) SIM_WARP else 1) })?.let { it * 3.6 }
                g.cameraSpeedMs = kmh?.let { it / 3.6 }
                driveZoom[0] = NaviZoom.glide(driveZoom[0], NaviZoom.target(kmh, nextTurnM), now - lastZoomAt)
                // Navi I-114: the car held clear of the tiles at the bottom left - beside them, or above them in a narrow split
                val want = NaviFocus.pad(mapSize.width.value, mapSize.height.value, tilesReach.width.value, mapSize.height.value - tilesReach.height.value)
                focusPad[0] = NaviFocus.glide(focusPad[0], want.start, now - lastZoomAt).coerceAtMost(NaviFocus.limitStart(mapSize.width.value))
                focusPad[1] = NaviFocus.glide(focusPad[1], want.bottom, now - lastZoomAt).coerceAtMost(NaviFocus.limitBottom(mapSize.height.value))
                lastZoomAt = now
                val follow = CameraPosition(target = p.point, zoom = driveZoom[0], bearing = p.cameraBearing, tilt = DRIVE_TILT,
                    padding = PaddingValues(start = focusPad[0].dp, top = NaviFocus.top(mapSize.height.value).dp, bottom = focusPad[1].dp))
                if (mapFollow.due(now)) {
                    // Glide beside the loop so the car keeps moving. Replacing the route cancels this glide.
                    mapFollow.glide(this, now) { camera.animateTo(follow, kotlin.time.Duration.parse("900ms")) }
                } else if (mapFollow.following) camera.position = follow
                arrowTurn = (((p.heading - camera.position.bearing + 540) % 360) - 180).toFloat()
                beat = now
                lastPoint = p.point
                carAt = p.point
                // the camera follows: its move comes back from MapLibre and places the car (the collector above) - placing
                // it here too made two frames of the screen for every step, ~60 a second at a map of 30 (16.11.2026);
                // a still camera (the driver looks around) does not come back, so the car is placed here then
                if (!mapFollow.following && !mapFollow.returning) arrowAt = camera.projection?.screenLocationFromPosition(p.point)
            }
            val step = 1000L / mapFps()
            kotlinx.coroutines.delay(step - (android.os.SystemClock.uptimeMillis() - now).coerceAtMost(step - 1))
        }
    }
    // Navi L-078: the faster route looked at - the map on the stretch where the two roads differ, north up, clear of the
    // cards; once the card of the two roads is measured, and again when the split changes
    val bottomRoom = net.prototux.aare.host.templates.LocalCarBottomInset.current.value
    val endRoom = if (app.idmate.mate.navi.route.LocalNaviShare.current >= 0.6f) STRIP_ROOM.value else 16f
    LaunchedEffect(fasterLook, fasterCardBottom, mapSize, tilesReach, endRoom, bottomRoom) {
        val d = fasterLook?.diff ?: return@LaunchedEffect
        if (fasterCardBottom <= 0f || mapSize == androidx.compose.ui.unit.DpSize.Zero) return@LaunchedEffect
        val f = NaviFasterLook.frame(mapSize.width.value, mapSize.height.value, 16f + cardWidth(mapSize.width).value, tilesReach.width.value,
            mapSize.height.value - tilesReach.height.value, fasterCardBottom, endRoom, bottomRoom)
        runCatching { camera.animateTo(NaviFasterLook.box(d), 0.0, 0.0, PaddingValues(start = f.start.dp, top = f.top.dp, end = f.end.dp, bottom = f.bottom.dp)) }
    }
    LaunchedEffect(controlsAt) {
        if (controlsAt == 0L) return@LaunchedEffect
        controlsShown = true; kotlinx.coroutines.delay(CONTROLS_MS); controlsShown = false
    }
    LaunchedEffect(guiding) { if (guiding) controlsAt = android.os.SystemClock.uptimeMillis() }
}
