// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * System L-147 V2 / Navi I-111: the route options as they are now in every route request - also the guidance's own new
 * route after leaving the guided one (its provider was made with the options of the start) - and a new plan only when
 * one of them really changed while guiding.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RouteOptionsTest {
    private fun request(costing: String? = null) = JSONObject("""{"locations":[{"lat":50.7,"lon":12.5},{"lat":52.3,"lon":12.5}],"costing":"auto"""" +
        (costing?.let { ""","costing_options":{"auto":$it}""" } ?: "") + "}")

    @Test fun replanOnlyWhileGuidingAndOnlyForAChange() {
        val none = RouteOptions(); val motorways = RouteOptions(avoidMotorways = true)
        assertTrue(optionsReplanNeeded(none, motorways, guiding = true))
        assertFalse("nothing changed", optionsReplanNeeded(motorways, motorways.copy(), guiding = true))
        assertFalse("before the start the next plan takes them", optionsReplanNeeded(none, motorways, guiding = false))
    }

    @Test fun motorwaysAvoidedSinceTheStartGoIntoTheReroute() {
        val json = request()
        assertTrue(withRouteOptions(json, RouteOptions(avoidMotorways = true)))
        assertEquals(0.0, json.getJSONObject("costing_options").getJSONObject("auto").getDouble("use_highways"), 0.0)
    }

    @Test fun anOptionTakenBackLeavesTheRequestAndKeepsTheRest() {
        // started avoiding tolls, with the economical route's top speed; tolls allowed again since
        val json = request("""{"use_tolls":0.0,"top_speed":120}""")
        assertTrue(withRouteOptions(json, RouteOptions()))
        val auto = json.getJSONObject("costing_options").getJSONObject("auto")
        assertFalse(auto.has("use_tolls"))
        assertEquals(120, auto.getInt("top_speed"))
    }

    @Test fun nothingLeftNoCostingOptions() {
        val json = request("""{"country_crossing_penalty":3600}""")
        assertTrue(withRouteOptions(json, RouteOptions()))
        assertFalse(json.has("costing_options"))
    }

    @Test fun theSameOptionsLeaveTheRequestAsItWas() {
        val json = request("""{"use_ferry":0,"country_crossing_penalty":3600}""")
        val before = json.toString()
        assertFalse(withRouteOptions(json, RouteOptions(avoidFerries = true, avoidBorders = true)))
        assertEquals(before, json.toString())
    }

    /** Navi L-081: off the shortest route the new one is asked for as the shortest too, off the fastest without a weight. */
    @Test fun theDistanceWeighsOnTheRoadChosen() {
        val json = request()
        assertTrue(withRouteOptions(json, RouteOptions(avoidTolls = true), NaviSession.Kind.SHORT.byDistance))
        val auto = json.getJSONObject("costing_options").getJSONObject("auto")
        assertEquals(0.9, auto.getDouble("use_distance"), 0.0); assertEquals(0.0, auto.getDouble("use_tolls"), 0.0)
        assertFalse("already in", withRouteOptions(json, RouteOptions(avoidTolls = true), NaviSession.Kind.SHORT.byDistance))
        assertTrue(withRouteOptions(json, RouteOptions(), NaviSession.Kind.FAST.byDistance))
        assertFalse(json.has("costing_options"))
    }

    @Test fun describedForTheLog() {
        assertEquals("nothing", RouteOptions().describe())
        assertEquals("motorways, tolls", RouteOptions(avoidMotorways = true, avoidTolls = true).describe())
    }
}
