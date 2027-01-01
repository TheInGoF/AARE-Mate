// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.search.Places
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Navi L-057 (IDMate L-017): the trip sent from IDmate's route tab read as a trip to go on with - destination, stops,
 * speeds per stretch, the line. Made-up places on a line north.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class IdmatePlanTest {
    private val telegram = """{"v":1,"src":"backend","type":"route_plan","data":{"id":42,"sent":"2026-11-29T10:00:00Z",
        "from":{"lat":52.0,"lon":13.0},"to":{"lat":54.0,"lon":13.0,"name":"Ziel"},"kind":"fast","soc":80,
        "stops":[{"name":"IONITY","operator":"IONITY GmbH","network":"ionity","kw":350,"points":6,"lat":52.9,"lon":13.0,
                  "at_m":100000,"arrive_pct":12,"leave_pct":60,"charge_min":18,"leg_kmh":140}],
        "via":[{"lat":53.5,"lon":13.0,"name":"Freunde"}],
        "speed":[140,130],"line":[[52.0,13.0],[53.0,13.0],[54.0,13.0]]}}"""

    @Test fun readAsATripToGoOnWith() {
        val p = IdmatePlan.parse(telegram)!!
        assertEquals(42L, p.id)
        assertEquals("Ziel", p.saved.place.name)
        assertEquals(1, p.saved.stops.size)
        assertEquals(350, p.saved.stops[0].charger.kw)
        assertEquals(60.0, p.saved.stops[0].leavePercent, 1e-9)
        assertEquals(3, p.saved.line.size)
        assertEquals(listOf(140, 130), p.saved.speeds!!.of(p.saved.stops))
        assertEquals("FAST", p.saved.kind)
        assertEquals("the own stop kept as one", "Freunde", p.saved.own.single().second)
    }

    /** Navi L-082: the plan as IDmate sends it from 1.2.389 on. */
    private fun plan(change: (JSONObject) -> Unit = {}): IdmatePlan.Plan = IdmatePlan.parse(JSONObject(telegram).also { t -> change(t.getJSONObject("data")
        .put("kind", "best").put("style", "efficient").put("kmh", 130).put("avoid", JSONArray(listOf("tolls", "ferries")))
        .put("depart", "2026-11-30T06:00:00Z")
        .put("rules", JSONObject("""{"at_charger":12,"at_destination":40,"charge_up_to":85,"min_kw":150,"min_minutes":10,
            "preferred":["ionity","enbw","somebody_new"],"only":true}"""))) }.toString())!!

    /** (a): the road chosen in IDmate, so a new route on the way keeps to what it was chosen for. */
    @Test fun theRoadChosenThere() {
        fun kind(k: String) = plan { it.put("kind", k) }.saved.kind
        assertEquals(listOf("BEST", "SHORT", "ALT", "FAST", "ECO"), listOf("best", "short", "alt", "fast", "eco").map(::kind))
        assertEquals("one Mate does not know yet", "FAST", kind("scenic"))
    }

    /** (b-d): the levels, the networks, what is avoided and how it is driven. */
    @Test fun whatItWasPlannedWith() {
        val p = plan(); val r = p.saved.rules!!
        assertEquals(40.0, p.saved.arriveLeast!!, 0.0)
        assertEquals(listOf(12.0, 40.0, 85.0, 10.0), listOf(r.atCharger, r.atDestination, r.chargeUpTo, r.minMinutes))
        assertEquals(150, r.minKw)
        assertEquals("one Mate does not know left out", setOf("ionity", "enbw"), r.preferred)
        assertTrue(r.only)
        assertEquals(RouteOptions(avoidTolls = true, avoidFerries = true), r.avoid)
        assertEquals(TravelSpeed.Style.EFFICIENT, r.style); assertEquals(130, r.kmh)
        assertTrue(r.isFor(p.saved.place))
        assertFalse(r.isFor(Places.Place("x", "", "Woanders", "", 50.0, 10.0)))
    }

    /** IDmate leaves an empty list out: with the style there, nothing is avoided - not what is set in Mate. */
    @Test fun nothingAvoidedThere() {
        assertEquals(RouteOptions(), plan { it.remove("avoid") }.saved.rules!!.avoid)
        assertEquals("any network", emptySet<String>(), plan { it.getJSONObject("rules").put("preferred", JSONArray()).put("only", false) }.saved.rules!!.preferred)
    }

    /** An IDmate before 1.2.389: what it does not say stays as set in Mate. */
    @Test fun anAnswerWithoutTheNewFields() {
        val bare = IdmatePlan.parse(telegram)!!
        assertNull(bare.saved.rules); assertNull(bare.saved.arriveLeast); assertNull(bare.departMs)
        assertNull(bare.departText(0, Locale.GERMANY))
        val before = IdmatePlan.parse(JSONObject(telegram).also { it.getJSONObject("data").put("rules",
            JSONObject("""{"at_charger":10,"at_destination":15,"charge_up_to":80,"min_kw":100}""")) }.toString())!!.saved.rules!!
        assertEquals(15.0, before.atDestination!!, 0.0)
        assertNull(before.avoid); assertNull(before.preferred); assertNull(before.style); assertNull(before.kmh); assertNull(before.minMinutes)
    }

    @Test fun whatMakesNoSenseIsLeftOut() {
        val r = plan { it.put("kmh", 900).put("style", "sideways").put("depart", "soon")
            .getJSONObject("rules").put("at_destination", 400).put("at_charger", "much") }
        assertNull(r.departMs)
        with(r.saved.rules!!) { assertNull(kmh); assertNull(style); assertNull(atDestination); assertNull(atCharger); assertEquals(85.0, chargeUpTo!!, 0.0) }
    }

    /** (e): the time today, with the day before it on another one, nothing once it is time. */
    @Test fun theDepartureShownUntilThen() {
        val p = plan(); val zone = ZoneId.of("Europe/Berlin")
        val before = Locale.getDefault(); Locale.setDefault(Locale.GERMANY)
        fun at(t: String) = p.departText(Instant.parse(t).toEpochMilli(), Locale.GERMANY, zone)
        assertEquals(Instant.parse("2026-11-30T06:00:00Z").toEpochMilli(), p.departMs)
        try {
            assertEquals("30.11.26, 07:00", at("2026-11-29T20:00:00Z"))
            assertEquals("the same day there", "07:00", at("2026-11-29T23:30:00Z"))
            assertNull(at("2026-11-30T06:00:00Z"))
        } finally { Locale.setDefault(before) }
    }

    @Test fun nothingWaiting() = assertNull(IdmatePlan.parse("""{"v":1,"type":"route_plan","data":{}}"""))
}
