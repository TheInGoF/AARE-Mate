// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.util.Log
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import org.maplibre.compose.expressions.dsl.const

// The values of Mate Navi's screen, for its files (from MateNaviScreen, System E-061).

internal const val TAG = "MateNavi"

internal const val SIM_WARP = 3
/** No better stop asked about this long after a route set on purpose (System I-094; Navi L-077: asked, not moved - one out of reach is asked at once). */
internal const val ROLL_CALM_MS = 120_000L
/** Navi I-075: a planned charger farther than this from the guided route is not on it (a charger as a waypoint is put on a road within 300 m). */
internal const val STOP_OFF_ROUTE_M = 330.0
internal const val STOP_GUARD_MS = 30_000L
internal const val STOP_GUARD_AGAIN_MS = 120_000L
/** How close the map comes to a stop picked in the trip plan (System L-089). */
internal const val PLAN_LOOK_ZOOM = 17.0
/** After the driver moved or zoomed the map, how long until it follows the car again (wish: "nach 5-10s zum auto zurück"). */
internal const val RESUME_FOLLOW_MS = 6000L

/** How long the charging plan waits for the map server's heights, the weather and IDmate's rain (then without them). */
internal const val HEIGHTS_WAIT_MS = 12_000L
/** What the slim route strip at the right edge takes, the hint cards keep clear of it. */
internal val STRIP_ROOM = 64.dp
/** The level must have fallen by this much for the trip's energy to be taken from it (1 % is some 0.8 kWh). */
internal const val MEASURED_MIN_PERCENT = 3.0
internal const val WEATHER_WAIT_MS = 8_000L
internal const val RAIN_WAIT_MS = 5_000L

/**
 * The charging plan's lines for the diagnosis log too (17.11.2026: Hamburg from 99 % - beyond the range - planned no
 * stop; the exported log must say why, logcat is not at hand in the car).
 */
internal fun chargeLog(msg: String, level: net.prototux.aare.DiagLog.Level? = null) { Log.i("MateNavi", msg); net.prototux.aare.DiagLog.add(msg, level) }
/** A glide back to the car that has not finished by then counts as done. */
internal const val RETURN_MAX_MS = 3000L
/** Navi I-001: the guidance ended this close to the destination counts as arrived for "Letzte Ziele". */
internal const val END_NEAR_M = 1_000.0
internal const val START_ZOOM = 15.0
internal const val CONTROLS_MS = 5_000L
internal const val DRIVE_TILT = 45.0
/** Where the car sits: the camera's focus moved down, the way ahead in view. */
internal val FOCUS_TOP = 360.dp
internal val ARROW = 84.dp
internal const val PIN_PX = 110
/** O237: at most this many jams ahead get their "+N min" sign. */
internal const val JAM_LABELS = 3
internal const val EMPTY_FC = "{\"type\":\"FeatureCollection\",\"features\":[]}"

internal const val CHARGER_PX = 40
internal const val CLOSED_PX = 30
internal const val WORKS_PX = 40
/** How far Valhalla may put an own stop off its chosen place onto the road (O222). */
internal const val OWN_SNAP_M = 1_000.0
/** A stop of the driver's this close to a charger is at it (O225). */
internal const val OWN_CHARGER_M = 120.0

/** Navi L-064: a charger with a level set stays in the plan while it lies this close to the route. */
internal const val TARGETED_OFF_M = 1_000.0
/** How often the charging plan is checked against the battery while guiding (F3). */
internal const val CHARGE_CHECK_MS = 30_000L
/** A trip lost with the connection this recently goes on by itself (a charging stop, a break). */
internal const val AUTO_RESUME_MS = 3 * 60 * 60_000L
/** Navi I-082: the trip kept this often while guided; the kept charge target looked at this often before it is. */
internal const val BACKUP_MS = 2 * 60_000L
internal const val KEPT_TARGET_MS = 20_000L
/** Navi I-085: the trip plan's times worked out anew this often, also standing. */
internal const val TIMES_MS = 30_000L
/** Navi I-071: how long a charging plan waits for the route's speed limits (asked beside the heights). */
internal const val LIMITS_WAIT_MS = 6_000L
/** Navi L-085: how long a finished plan waits for the times learned on its roads (asked right after the limits). */
internal const val LEARNED_WAIT_MS = 1_500L
internal const val STOP_PX = 64
internal const val ARRIVAL_DELAY_MS = 3000L
/**
 * An even 30 frames a second, whatever the car's video runs at (decision of 16.11.2026, O168: "Gleichmäßig 30"): with a
 * 60 frames video the tablet managed only 45-52, unevenly (22-40 ms), at about a full core.
 */
internal fun mapFps() = if (naviFpsSetting == "video") net.prototux.aare.car.projectionFps.coerceIn(30, 60) else 30
/** Read when Mate Navi opens (O174: settable for tests, Tablet-App → Navi). */
internal var naviFpsSetting = "30"

/** The width of the template turn card (host/templates/MapUi.kt panelWidth). */
internal fun cardWidth(max: androidx.compose.ui.unit.Dp) = (max * 0.42f).coerceIn(320.dp, 480.dp).coerceAtMost(max)
