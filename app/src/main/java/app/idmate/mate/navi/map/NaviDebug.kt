// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.idmate.mate.theme.Mate
import org.maplibre.spatialk.geojson.Position

// Test hooks of Mate Navi (debug builds) and the test start.

/**
 * The test trip (wish of 16.11.2026: the old one "zu gerade und dauert zu lange"): Potsdamer Platz to the Siegessäule,
 * 2.8 km with the bends of the Tiergartenstraße, turns and the roundabout Großer Stern, simulated [SIM_WARP] times as
 * fast - about two minutes a test.
 */
internal val TEST_FROM = Position(longitude = 13.3762, latitude = 52.5096)
/** The test trip's start: [TEST_FROM], or the place a test set (debug_navi_from, test builds only). */
internal fun testFrom(): Position = NaviDebug.from ?: TEST_FROM
/** Hooks for tests in the desk window (debug builds only, through mate-tool). */
internal object NaviDebug {
    /** Test drives silent (17.11.2026: "die Stimme hat gesprochen, obwohl keine Navigation lief") - only {"voice":true} speaks. */
    @Volatile var quiet = false
    /** Tests: the map server unreachable (every request through Mate's client fails), as without the net. */
    @Volatile var offline = false
    /** Tests: offline from the moment the missed turn's detour is planned (debug_navi_miss_turn {"offline":true}). */
    @Volatile var offlineAfterMiss = false
    @Volatile var missTurn: (() -> Unit)? = null
    /** A test destination straight into the preview (its countdown then starts the guidance). */
    @Volatile var goTo: ((Double, Double) -> Unit)? = null
    @Volatile var openSearch: ((String) -> Unit)? = null
    /** A stop on the way at a place (tests of several stops and their order, O222). */
    @Volatile var addStop: ((Double, Double, String) -> Unit)? = null
    /** A delay in seconds counted as ahead on the guided route (tests of the faster route; null = none). */
    @Volatile var fakeDelayS: Int? = null
    /** The position from the car/phone instead of the simulation (F1 tests; in the desk window the window's test place). */
    @Volatile var live: (() -> Unit)? = null
    /** Tests: the simulated car sets off here instead of the test start (routes far from Berlin, e.g. over a ferry). */
    @Volatile var from: Position? = null
    /** A speed in km/h the screen takes instead of the car's (tests of the limit sign and warning, O194/O195); null = real. */
    var speedKmh by androidx.compose.runtime.mutableStateOf<Double?>(null)
    /** Opens the search with this text, as if typed (F6 tests); taken once by the search panel. */
    var searchQuery by androidx.compose.runtime.mutableStateOf<String?>(null)
}
/** The traffic switch as the map sees it: set when the driver turns it in the route options, else the setting. */
internal object NaviTrafficSwitch { val on = androidx.compose.runtime.mutableStateOf<Boolean?>(null) }
