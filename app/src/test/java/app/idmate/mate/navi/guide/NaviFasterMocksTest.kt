// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import app.idmate.mate.navi.route.NaviRouteDiff
import app.idmate.mate.navi.traffic.NaviFlowTiles
import app.idmate.mate.navi.traffic.NaviJams
import app.idmate.mate.navi.traffic.NaviTraffic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * The comparison of the guided road with another one (Navi L-088), against made-up drives whose truth is known: what
 * the traffic costs on each road is given, what TomTom shows of it is made from that, and the minutes saved must come
 * out as they are. The reports are known for the whole of our road, the flow for its next 30 km.
 */
class NaviFasterMocksTest {
    /** Where a jam stands: on the common road before the fork, on ours, on the other one (km from the car), or so many km after the join. */
    enum class On { BEFORE, OURS, OTHER, AFTER }
    class Jam(val on: On, val km: Double, val min: Double, val len: Double = 2.0, val report: Boolean = true, val flow: Boolean = true)
    class Drive(val name: String, val fork: Double, val join: Double, val otherJoin: Double, val ours: Double, val other: Double, vararg val jams: Jam) {
        /** What the other road really saves, minutes: a jam both roads have saves nothing. */
        val truth get() = ours + jams.filter { it.on == On.OURS }.sumOf { it.min } - other - jams.filter { it.on == On.OTHER }.sumOf { it.min }
    }

    private val driven = 20_000.0
    private val far = NaviKeep.TRAFFIC_AHEAD_M
    private val free = 30.0
    private val p = Position(longitude = 12.0, latitude = 52.0)
    private fun report(from: Double, j: Jam) = NaviTraffic.Ahead(NaviTraffic.Incident(6, p, (j.min * 60).toInt(), "Stau"), from, from + j.len * 1000, along = true)
    private fun slow(from: Double, j: Jam): NaviFlowTiles.Slow {
        val freeS = j.len * 1000 / free
        val level = 1 / (j.min * 60 / freeS + 1 / NaviFlowTiles.EVERYDAY[NaviFlowTiles.FAST])
        return NaviFlowTiles.Slow(from, from + j.len * 1000, 2, level, NaviFlowTiles.FAST)
    }
    private fun diff(d: Drive) = NaviRouteDiff.Diff(d.fork * 1000, d.join * 1000, d.fork * 1000, d.otherJoin * 1000, listOf(p, p), listOf(p, p))

    /** The jams on our road in its own metres (the car at [driven]) and on the other one in metres from the car. */
    private fun onOurs(d: Drive, j: Jam): Double? = when (j.on) { On.OTHER -> null; On.AFTER -> driven + (d.join + j.km) * 1000; else -> driven + j.km * 1000 }
    private fun onOther(d: Drive, j: Jam): Double? = when (j.on) { On.OURS -> null; On.AFTER -> (d.otherJoin + j.km) * 1000; else -> j.km * 1000 }

    /** As it was reckoned until 2.5.81: the other road looked at for its first 50 km, ours counted on all it goes round. */
    private fun before(d: Drive): Pair<Double, Double> {
        val rep = d.jams.filter { it.report }.mapNotNull { j -> onOurs(d, j)?.let { report(it, j) } }
        val flo = d.jams.filter { it.flow }.mapNotNull { j -> onOurs(d, j)?.takeIf { it - driven < 30_000 }?.let { slow(it, j) } }
        val ours = NaviFaster.delayS(rep, NaviJams.jams(rep, flo, driven) { free }, driven, NaviFaster.counted(driven, diff(d), far))
        val oRep = d.jams.filter { it.report }.mapNotNull { j -> onOther(d, j)?.takeIf { it < far }?.let { report(it, j) } }
        val oFlo = d.jams.filter { it.flow }.mapNotNull { j -> onOther(d, j)?.takeIf { it < 30_000 }?.let { slow(it, j) } }
        return ours to NaviFaster.delayS(oRep, NaviJams.jams(oRep, oFlo, 0.0) { free }, 0.0, listOf(0.0..far))
    }

    private val drives = listOf(
        // every day
        Drive("jam ahead, other road free", 10.0, 30.0, 35.0, 60.0, 64.0, Jam(On.OURS, 15.0, 12.0)),
        Drive("no jam at all", 10.0, 30.0, 35.0, 60.0, 64.0),
        Drive("jams on both", 10.0, 30.0, 35.0, 60.0, 64.0, Jam(On.OURS, 15.0, 14.0), Jam(On.OTHER, 20.0, 6.0)),
        Drive("jam before the fork", 10.0, 30.0, 35.0, 60.0, 62.0, Jam(On.BEFORE, 4.0, 9.0)),
        Drive("jam soon after the join", 10.0, 30.0, 35.0, 60.0, 62.0, Jam(On.AFTER, 5.0, 9.0)),
        Drive("jam long after the join", 10.0, 30.0, 35.0, 120.0, 122.0, Jam(On.AFTER, 90.0, 20.0)),
        Drive("several small ones", 5.0, 25.0, 27.0, 40.0, 41.0, Jam(On.OURS, 7.0, 2.0), Jam(On.OURS, 12.0, 3.0), Jam(On.OURS, 19.0, 2.5)),
        Drive("town, short", 1.0, 4.0, 5.0, 15.0, 17.0, Jam(On.OURS, 2.0, 8.0, 1.0)),
        Drive("only the flow knows", 10.0, 24.0, 26.0, 60.0, 61.0, Jam(On.OURS, 15.0, 11.0, report = false)),
        Drive("only a report knows", 10.0, 24.0, 26.0, 60.0, 61.0, Jam(On.OURS, 15.0, 11.0, flow = false)),
        Drive("other road shorter in time", 10.0, 30.0, 28.0, 60.0, 57.0, Jam(On.OURS, 15.0, 6.0)),
        Drive("everything jammed", 10.0, 30.0, 35.0, 60.0, 64.0, Jam(On.BEFORE, 3.0, 5.0), Jam(On.OURS, 15.0, 15.0), Jam(On.OTHER, 20.0, 15.0), Jam(On.AFTER, 3.0, 5.0)),
        // the other road is another motorway, longer than 50 km
        Drive("jam 70 km on, on the other road", 10.0, 90.0, 95.0, 120.0, 124.0, Jam(On.OURS, 40.0, 15.0), Jam(On.OTHER, 70.0, 18.0)),
        Drive("jam 120 km on, on the other road", 10.0, 150.0, 160.0, 180.0, 184.0, Jam(On.OURS, 60.0, 20.0), Jam(On.OTHER, 120.0, 25.0)),
        Drive("jam just past 50 km, on the other road", 10.0, 55.0, 60.0, 90.0, 93.0, Jam(On.OURS, 30.0, 12.0), Jam(On.OTHER, 52.0, 10.0)),
        Drive("five jams past 50 km, on the other road", 20.0, 120.0, 125.0, 150.0, 152.0, Jam(On.OURS, 80.0, 16.0),
            Jam(On.OTHER, 60.0, 4.0), Jam(On.OTHER, 70.0, 4.0), Jam(On.OTHER, 80.0, 4.0), Jam(On.OTHER, 90.0, 4.0), Jam(On.OTHER, 100.0, 4.0)),
        Drive("long other road, free", 10.0, 150.0, 160.0, 180.0, 184.0, Jam(On.OURS, 60.0, 20.0)),
        Drive("long other road, jam in its first km", 10.0, 150.0, 160.0, 180.0, 184.0, Jam(On.OURS, 60.0, 20.0), Jam(On.OTHER, 30.0, 9.0)),
        Drive("300 km apart, jam late on the other road", 10.0, 300.0, 310.0, 240.0, 246.0, Jam(On.OURS, 200.0, 25.0), Jam(On.OTHER, 250.0, 22.0)),
        Drive("300 km apart, jam late on ours", 10.0, 300.0, 310.0, 240.0, 246.0, Jam(On.OURS, 250.0, 25.0)),
        // the fork far ahead
        Drive("fork 60 km on, jam on ours", 60.0, 100.0, 105.0, 120.0, 124.0, Jam(On.OURS, 80.0, 15.0)),
        Drive("fork 60 km on, jam on the other road", 60.0, 100.0, 105.0, 120.0, 121.0, Jam(On.OURS, 80.0, 9.0), Jam(On.OTHER, 80.0, 12.0)),
        Drive("fork 60 km on, jam before it", 60.0, 100.0, 105.0, 120.0, 124.0, Jam(On.BEFORE, 30.0, 10.0), Jam(On.OURS, 80.0, 12.0)),
        Drive("fork 60 km on, jam right before it", 60.0, 100.0, 105.0, 120.0, 124.0, Jam(On.BEFORE, 55.0, 10.0), Jam(On.OURS, 80.0, 12.0)),
        Drive("fork 120 km on, jams on both", 120.0, 160.0, 170.0, 200.0, 204.0, Jam(On.OURS, 140.0, 18.0), Jam(On.OTHER, 150.0, 20.0)),
        Drive("fork 120 km on, only common jams", 120.0, 160.0, 170.0, 200.0, 204.0, Jam(On.BEFORE, 20.0, 8.0), Jam(On.AFTER, 10.0, 8.0)),
        // on the edges
        Drive("fork right ahead", 0.5, 12.0, 14.0, 30.0, 33.0, Jam(On.OURS, 1.0, 10.0)),
        Drive("join at 50 km", 10.0, 45.0, 50.0, 90.0, 93.0, Jam(On.OURS, 30.0, 12.0), Jam(On.OTHER, 47.0, 6.0)),
        Drive("fork at 50 km", 50.0, 70.0, 75.0, 90.0, 92.0, Jam(On.OURS, 60.0, 10.0), Jam(On.OTHER, 65.0, 9.0)),
        Drive("the flow's reach ends on the other road", 5.0, 22.0, 33.0, 60.0, 62.0, Jam(On.AFTER, 3.0, 9.0, report = false)),
        Drive("the flow's reach ends just after the join", 5.0, 25.0, 31.0, 60.0, 62.0, Jam(On.AFTER, 1.0, 9.0, report = false)),
        Drive("a minute's jam", 10.0, 30.0, 35.0, 60.0, 64.0, Jam(On.OURS, 15.0, 1.0)),
        Drive("a long slow stretch", 10.0, 40.0, 42.0, 60.0, 62.0, Jam(On.OURS, 12.0, 18.0, 15.0)),
        Drive("longer than an hour", 10.0, 40.0, 60.0, 60.0, 75.0, Jam(On.OURS, 20.0, 75.0, 10.0), Jam(On.OTHER, 55.0, 30.0)),
        Drive("jams on the other road alone", 10.0, 90.0, 95.0, 120.0, 118.0, Jam(On.OTHER, 75.0, 14.0)),
        // not to be known: no report, and the flow is asked for 30 km only
        Drive("flow alone 45 km on, on the other road", 10.0, 60.0, 62.0, 90.0, 92.0, Jam(On.OURS, 15.0, 9.0), Jam(On.OTHER, 45.0, 6.0, report = false)),
    )

    /** As [NaviKeep.checkFaster] does it: the other road asked for where [NaviFaster.lookedAt] says, compared by [NaviFaster.delays]. */
    private fun after(d: Drive): Pair<Double, Double> {
        val rep = d.jams.filter { it.report }.mapNotNull { j -> onOurs(d, j)?.let { report(it, j) } }
        val flo = d.jams.filter { it.flow }.mapNotNull { j -> onOurs(d, j)?.takeIf { it - driven < NaviKeep.FLOW_AHEAD_M }?.let { slow(it, j) } }
        val df = diff(d); val span = NaviFaster.lookedAt(df)
        val oRep = d.jams.filter { it.report }.mapNotNull { j -> onOther(d, j)?.takeIf { it in span }?.let { report(it, j) } }
        val oFlo = if (df.otherForkM >= NaviKeep.FLOW_AHEAD_M) emptyList() else
            d.jams.filter { it.flow }.mapNotNull { j -> onOther(d, j)?.takeIf { it < NaviKeep.FLOW_AHEAD_M }?.let { slow(it, j) } }
        val ours = NaviFaster.Seen(rep, NaviJams.jams(rep, flo, driven) { free })
        // what is reckoned before the other road is asked for promises never less than what comes out
        val (most, least) = NaviFaster.delays(ours, driven, df, null)
        val out = NaviFaster.delays(ours, driven, df, NaviFaster.Seen(oRep, NaviJams.jams(oRep, oFlo, 0.0) { free }))
        assertTrue(d.name, most - least >= out.first - out.second - 0.01)
        return out
    }

    private fun saved(d: Drive, delays: Pair<Double, Double>) = d.ours + delays.first / 60 - d.other - delays.second / 60
    private fun off(d: Drive, delays: Pair<Double, Double>) = Math.abs(saved(d, delays) - d.truth)
    private fun offered(d: Drive, delays: Pair<Double, Double>) = delays.first >= NaviKeep.MIN_DELAY_S && saved(d, delays) * 60 >= NaviKeep.MIN_SAVING_S

    /** What cannot be known: a jam no report tells of, further on than the flow is asked for. */
    private val unknowable = setOf("flow alone 45 km on, on the other road")

    @Test fun theMinutesSavedAreTheTrueOnes() {
        for (d in drives) println("MOCK | %-48s | %6.1f | %6.1f | %6.1f |".format(java.util.Locale.ROOT, d.name, d.truth, saved(d, before(d)), saved(d, after(d))) +
            (if (off(d, before(d)) > 0.5) " before wrong" else "") + if (off(d, after(d)) > 0.5) " AFTER WRONG" else "")
        fun sum(f: (Drive) -> Pair<Double, Double>) = "wrong %d, largest %.1f min, offered though under 5 min %d, not offered though 5 min or more %d".format(java.util.Locale.ROOT,
            drives.count { off(it, f(it)) > 0.5 }, drives.maxOf { off(it, f(it)) }, drives.count { offered(it, f(it)) && it.truth < 5 }, drives.count { !offered(it, f(it)) && it.truth >= 5 })
        println("MOCK ${drives.size} sets; before: ${sum(::before)}; after: ${sum(::after)}")
        for (d in drives) {
            if (d.name !in unknowable) assertEquals(d.name, d.truth, saved(d, after(d)), 0.5)
            // none that was right before may have become wrong, none that was wrong more so
            assertTrue(d.name, off(d, after(d)) <= off(d, before(d)) + 0.01)
        }
    }

    /** A jam over the fork is on both roads in part; neither way of counting may make more of it than before. */
    @Test fun aJamOverTheForkOrTheJoinIsNoWorseThanBefore() {
        for (fork in listOf(8.0, 25.0, 49.0)) for (len in listOf(2.0, 5.0, 9.0)) {
            val d = Drive("over the fork at $fork, $len km", fork, fork + 30, fork + 34, 90.0, 93.0)
            val rep = listOf(report(driven + (fork - len / 2) * 1000, Jam(On.OURS, 0.0, 12.0, len)))
            val own = listOf(NaviTraffic.Ahead(rep[0].incident, (fork - len / 2) * 1000, fork * 1000, along = true))
            val jams = NaviJams.jams(rep, emptyList(), driven) { free }; val ownJams = NaviJams.jams(own, emptyList(), 0.0) { free }
            val was = NaviFaster.delayS(rep, jams, driven, NaviFaster.counted(driven, diff(d), far)) - NaviFaster.delayS(own, ownJams, 0.0, listOf(0.0..far))
            val now = NaviFaster.delays(NaviFaster.Seen(rep, jams), driven, diff(d), NaviFaster.Seen(own, ownJams)).let { it.first - it.second }
            assertEquals(d.name, was, now, 1.0)
        }
    }

    /** A third road of many kilometres costs calls: what is asked for is the stretch apart and a little before it. */
    @Test fun onlyTheStretchApartIsAskedForFarAhead() {
        assertEquals(0.0, NaviFaster.lookedAt(NaviRouteDiff.Diff(10_000.0, 90_000.0, 10_000.0, 95_000.0, listOf(p, p), listOf(p, p))).start, 0.0)
        val far = NaviFaster.lookedAt(NaviRouteDiff.Diff(300_000.0, 330_000.0, 300_000.0, 340_000.0, listOf(p, p), listOf(p, p)))
        assertEquals(290_000.0, far.start, 0.0); assertEquals(341_000.0, far.endInclusive, 0.0)
    }

    @Test fun aRoadClosedItselfIsNoWayRound() {
        val d = diff(drives[0])
        fun closed(km: Double, closed: Boolean) = NaviTraffic.Ahead(NaviTraffic.Incident(8, p, null, "Gesperrt", road = "A2"), km * 1000, km * 1000 + 2000, along = true, closed = closed)
        assertTrue(NaviFaster.closedItself(listOf(closed(20.0, true)), d))
        assertFalse("works", NaviFaster.closedItself(listOf(closed(20.0, false)), d))
        assertFalse("before the fork: on both", NaviFaster.closedItself(listOf(closed(4.0, true)), d))
        assertFalse("after the join: on both", NaviFaster.closedItself(listOf(closed(36.0, true)), d))
    }
}
