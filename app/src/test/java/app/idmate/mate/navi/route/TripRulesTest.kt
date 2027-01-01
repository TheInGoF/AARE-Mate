// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import android.content.Context
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.NaviCharge
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.search.Places
import net.prototux.aare.Settings
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.spatialk.geojson.Position
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Navi L-082 (01.01.2027: what a route from IDmate was planned with holds for that trip only, Mate's settings stay; a
 * field that is missing means "as set"): in place of the settings while that trip is guided, kept with it, gone after it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TripRulesTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val s = Settings(ctx)
    private val place = Places.Place("x", "", "Ziel", "", 54.0, 13.0)
    private val full = TripRules(place, atCharger = 12.0, atDestination = 40.0, chargeUpTo = 85.0, minKw = 150, minMinutes = 10.0,
        preferred = setOf("ionity"), only = true, avoid = RouteOptions(avoidTolls = true), style = TravelSpeed.Style.OPTIMAL)

    @Before fun set() {
        s.chargeMinAtCharger = 20; s.chargeMinAtDestination = 30; s.chargeMaxLevel = 90
        s.chargeNetworks = setOf("enbw"); s.chargeNetworksOnly = false
        RouteOptions(avoidMotorways = true).keep(s)
        TravelSpeed.set(ctx, null); NaviKeep.arriveLeast = null
    }
    @After fun clean() { NaviKeep.tripRules.value = null; NaviKeep.arriveLeast = null; NaviResume.clear(ctx); TravelSpeed.set(ctx, null) }

    private fun rules() = ChargePlanner.Rules.of(s).let { listOf(it.atCharger, it.atDestination, it.chargeUpTo, it.preferred, it.only) }
    private val asSet = listOf(20.0, 30.0, 90.0, setOf("enbw"), false)

    @Test fun inPlaceOfTheSettingsForThisTripOnly() {
        assertEquals(asSet, rules())
        NaviKeep.tripRules.value = full
        assertEquals(listOf(12.0, 40.0, 85.0, setOf("ionity"), true), rules())
        assertEquals(150, ChargePlanner.Rules.of(s).minKw)
        assertEquals(RouteOptions(avoidTolls = true), RouteOptions.of(s))
        assertEquals(40.0, NaviCharge.reservePercent(ctx), 0.0); assertEquals(12.0, NaviCharge.chargerWarnPercent(ctx), 0.0)
        // another destination looked at meanwhile
        assertEquals(RouteOptions(avoidMotorways = true), RouteOptions.of(s, null))
        assertEquals(30.0, ChargePlanner.Rules.of(s, trip = false, own = null).atDestination, 0.0)
        NaviKeep.tripRules.value = null
        assertEquals("the settings as they were", asSet, rules())
        assertEquals(RouteOptions(avoidMotorways = true), RouteOptions.of(s))
    }

    @Test fun whatIsMissingStaysAsSet() {
        NaviKeep.tripRules.value = TripRules(place, atDestination = 15.0)
        assertEquals(listOf(20.0, 15.0, 90.0, setOf("enbw"), false), rules())
        assertEquals(RouteOptions(avoidMotorways = true), RouteOptions.of(s))
        TravelSpeed.set(ctx, 120)
        assertEquals("the speed for this journey", 120, TravelSpeed.today(ctx))
    }

    /** No favourites in IDmate: none for this trip either, and "only these" has nothing to hold for. */
    @Test fun anyNetwork() {
        s.chargeNetworksOnly = true
        NaviKeep.tripRules.value = TripRules(place, preferred = emptySet())
        assertEquals(listOf(20.0, 30.0, 90.0, emptySet<String>(), false), rules())
    }

    @Test fun theSpeedAndStyleOfTheTripBesideTheJourneysOwn() {
        TravelSpeed.set(ctx, 120)
        NaviKeep.tripRules.value = full.copy(style = TravelSpeed.Style.FAST)
        assertNull("a style, no speed of its own", TravelSpeed.today(ctx)); assertEquals(TravelSpeed.Style.FAST, TravelSpeed.style(ctx))
        NaviKeep.tripRules.value = full.copy(style = TravelSpeed.Style.EFFICIENT, kmh = 140)
        assertEquals(listOf(140) to 0.0, TravelSpeed.speeds(ctx))
        assertEquals("one speed chosen: the quickest arrival at it", TravelSpeed.Style.OPTIMAL, TravelSpeed.planStyle(ctx))
        // the driver chooses on the way
        NaviKeep.tripRules.value = full.withoutPace()
        assertEquals(120, TravelSpeed.today(ctx))
    }

    @Test fun keptWithTheTripOverARestart() {
        NaviResume.save(ctx, place, emptyList(), rules = full.copy(kmh = 130))
        assertEquals(full.copy(kmh = 130), NaviResume.load(ctx)!!.rules)
        // nothing avoided is said, not left open; what is open stays open
        NaviResume.save(ctx, place, emptyList(), rules = TripRules(place, avoid = RouteOptions(), preferred = emptySet()))
        assertEquals(TripRules(place, avoid = RouteOptions(), preferred = emptySet()), NaviResume.load(ctx)!!.rules)
        NaviResume.save(ctx, place, emptyList(), rules = TripRules(place, chargeUpTo = 80.0))
        assertNull(NaviResume.load(ctx)!!.rules!!.avoid)
        NaviResume.save(ctx, place, emptyList())
        assertNull("a trip of Mate's own", NaviResume.load(ctx)!!.rules)
    }

    /** The driver changes the style on the way where nothing was said about what to avoid: that must not read as "nothing". */
    @Test fun aStyleKeptDoesNotSayWhatIsAvoided() {
        val r = TripRules(place, style = TravelSpeed.Style.FAST)
        assertEquals(r, TripRules.read(JSONObject(r.toJson().toString()), place))
    }

    @Test fun forTheLogWithoutPlaces() {
        val t = full.copy(kmh = 130).describe()
        assertTrue(t, "40 % at the destination" in t && "ionity only" in t && "avoiding tolls" in t && "130 km/h" in t && "Ziel" !in t)
    }

    @Test fun anotherDestinationHasNone() {
        assertTrue(full.isFor(place.copy(name = "anders genannt")) && full.isFor(Position(longitude = 13.0, latitude = 54.0)))
        assertTrue(!full.isFor(Position(longitude = 13.0, latitude = 54.1)))
    }
}
