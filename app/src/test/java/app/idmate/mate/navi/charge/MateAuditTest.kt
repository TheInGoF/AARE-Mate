// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import app.idmate.mate.navi.guide.NaviFaster
import app.idmate.mate.navi.route.NaviRouteDiff
import app.idmate.mate.navi.vehicle.EnergyModel
import org.junit.Assert.*
import org.junit.Test

/** Ergänzung zu ChargeChainTest. Alle Strecken und Ladestationen sind synthetisch. */
class MateAuditTest {
    private val w = ChargeTestWorld
    private fun car(start: Double) = EnergyModel.Car(capacityWh = 50_000, socPercent = start)
    private val rules = ChargePlanner.Rules(atCharger = 10.0, atDestination = 10.0, chargeUpTo = 80.0)

    @Test fun noStationAndNegativeArrivalMustWarn() {
        val planner = ChargeRolling(w.track(50, 200.0), car(15.0), rules, w.near(emptyList()), 15.0, emptyList())
        val d = planner.check(0.0, 15.0, force = true)!!
        val result = d.asIs!!
        assertEquals(-5.0, result.arrivePercent, 0.01)
        assertEquals("Ziel ${result.arrivePercent} %, Fehlbetrag ${result.shortPercent}, Entscheidung ${d.kind}",
            NaviChargeAskRules.Kind.NOT_REACHED, NaviChargeAskRules.kindOf(d.kind, d.urgent))
    }

    @Test fun unchangedStationBelowMinimumMustWarn() {
        val stations = listOf(w.charger(30.0))
        val planner = ChargeRolling(w.track(100, 200.0), car(15.0), rules, w.near(stations), 15.0, stations)
        val d = planner.check(0.0, 15.0, force = true)!!
        val first = d.asIs!!.links.first().arrive
        assertEquals(3.0, first, 0.1)
        assertEquals("Ankunft an Säule $first %, Minimum 10 %, Entscheidung ${d.kind}",
            NaviChargeAskRules.Kind.NOT_REACHED, NaviChargeAskRules.kindOf(d.kind, d.urgent))
    }

    @Test fun chargeLimitCannotRemoveEnergy() {
        val p = ChargePlanner.replay(w.track(20, 200.0), car(95.0), 95.0, listOf(w.charger(5.0)), rules)
        val stop = p.stops.single()
        assertEquals(93.0, stop.arrivePercent, 0.01)
        assertEquals(0.0, stop.chargeMinutes, 0.01)
        assertEquals("Ankunft ${stop.arrivePercent} %, Abfahrt ${stop.leavePercent} %, Ladezeit ${stop.chargeMinutes} min",
            87.0, p.arrivePercent, 0.01)
    }

    @Test fun closeForkExpiresAfterPassing() {
        val start = w.pos(0.0)
        val end = w.pos(-2.0)
        val d = NaviRouteDiff.of(listOf(start, end), listOf(start, w.pos(0.0, 500.0), w.pos(-2.0, 500.0), end))!!
        assertTrue("Abzweig bei ${d.forkM} m, Wagen bei 49 m", d.forkM < 49.0)
        assertTrue("Vorschlag nach Abzweig bei ${d.forkM} m noch aktiv, Wagen bei 49 m",
            NaviFaster.passed(d.forkM, 0.0, 49.0))
    }

    @Test fun sufficientBatteryBelowPreferredReserveNeedsNoStop() {
        val min = arriveLeast(24.0, 10.0, 30.0, ownStops = false, wantsFull = false)
        assertEquals(10.0, min, 0.01)
        val r = rules.copy(atDestination = min)
        val d = ChargeRolling(w.track(50, 200.0), car(44.0), r, w.near(listOf(w.charger(20.0))), 44.0, emptyList())
            .check(0.0, 44.0, force = true)!!
        assertEquals(24.0, d.asIs!!.arrivePercent, 0.01)
        assertEquals(ChargeRolling.Kind.KEEP, d.kind)
        assertNull(NaviChargeAskRules.kindOf(d.kind, d.urgent))
    }

    @Test fun ownStopBelowMinimumWithEarlierAlternativeMustWarn() {
        val own = w.charger(30.0)
        val earlier = w.charger(10.0)
        val planner = ChargeRolling(w.track(80, 200.0), car(15.0), rules, w.near(listOf(earlier, own)),
            15.0, emptyList(), own = listOf(own))
        val d = planner.check(0.0, 15.0, force = true)!!
        val first = d.asIs!!.links.first()
        assertTrue(first.cand.mandatory)
        assertEquals(3.0, first.arrive, 0.1)
        assertEquals("Eigener Stopp ${first.arrive} %, andere Säule bei km 10, Entscheidung ${d.kind}",
            NaviChargeAskRules.Kind.NOT_REACHED, NaviChargeAskRules.kindOf(d.kind, d.urgent))
        assertEquals(earlier, d.chain.first())
    }

    @Test fun automaticStopBeyondRangeWithEarlierAlternativeMustWarn() {
        val later = w.charger(50.0)
        val earlier = w.charger(10.0)
        val planner = ChargeRolling(w.track(80, 200.0), car(15.0), rules, w.near(listOf(earlier, later)),
            15.0, listOf(later))
        val d = planner.check(0.0, 15.0, force = true)!!
        assertEquals(NaviChargeAskRules.Kind.NOT_REACHED, NaviChargeAskRules.kindOf(d.kind, d.urgent))
        assertEquals(earlier, d.chain.first())
    }

    @Test fun aChargerBetweenSparsePointsUsesTheEnergyToThatSpot() {
        val road = sparseRoad()
        val stop = ChargePlanner.replay(road, car(60.0), 60.0, listOf(w.charger(4.0)), rules).stops.single()
        assertEquals(4000.0, stop.atM, 1.0)
        assertEquals(58.4, stop.arrivePercent, 0.01)
    }

    @Test fun rollingPlanPlacesAChargerWithinAStraight() {
        val road = sparseRoad()
        val station = w.charger(4.0)
        val planner = ChargeRolling(road, car(60.0), rules, w.near(listOf(station)), 60.0, listOf(station))
        assertEquals(4000.0, planner.alongM(station), 1.0)
    }

    @Test fun longStraightsDoNotHideAStationFromTheSearch() {
        val road = sparseRoad().sampled()
        val station = w.charger(4.0)
        val found = ChargeCorridor.candidates(road, w.near(listOf(station)), rules)
        assertEquals(1, found.size)
        assertEquals(4000.0, found.single().alongM, 1.0)
        assertEquals(10_000.0, road.metres.last(), 0.0)
        assertEquals(900.0, road.seconds.last(), 0.0)
        assertEquals(2000.0, road.wh.last(), 0.0)
    }

    private fun sparseRoad() = ChargePlanner.Track(listOf(w.pos(0.0), w.pos(10.0)), doubleArrayOf(0.0, 10_000.0),
        doubleArrayOf(0.0, 900.0), doubleArrayOf(0.0, 2_000.0))

    @Test fun samplingPreservesEveryOriginalPointAndTheEnergyBalance() {
        val random = kotlin.random.Random(42)
        repeat(100) {
            val m = DoubleArray(31)
            val s = DoubleArray(31)
            val wh = DoubleArray(31)
            for (i in 1 until m.size) {
                m[i] = m[i - 1] + random.nextInt(0, 3001)
                s[i] = s[i - 1] + random.nextDouble() * 200
                wh[i] = wh[i - 1] + random.nextInt(-50, 501)
            }
            val raw = ChargePlanner.Track(m.map { w.pos(it / 1000) }, m, s, wh)
            val road = raw.sampled()
            var j = 0
            for (i in m.indices) {
                while (road.metres[j] < m[i]) j++
                assertEquals(raw.points[i], road.points[j])
                assertEquals(s[i], road.seconds[j], 0.0)
                assertEquals(wh[i], road.wh[j], 0.0)
                j++
            }
            assertEquals(road.size, j)
            for (i in 1 until road.size) assertTrue(road.metres[i] - road.metres[i - 1] in 0.0..100.000001)
        }
    }
}
