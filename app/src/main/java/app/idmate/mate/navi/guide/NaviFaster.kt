// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import app.idmate.mate.navi.route.NaviRouteDiff
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.traffic.NaviTraffic
import org.maplibre.spatialk.geojson.Position

/**
 * The offer of a faster route while guiding and its rules (F2, O218; Navi L-078, I-115). An offer is another road, not
 * the same one counted another way; it is compared with the jams both roads were looked at for; one the driver left
 * does not come again every few minutes; one whose fork the car has passed is gone.
 */
internal object NaviFaster {
    /**
     * A faster route found while guiding [source], until taken or left. [minutes] it saves.
     * [diff]: where it runs apart from the guided route.
     * [madeAtM] and [forkAtM]: the guided route's metres where the car was when it was found and where the roads part.
     * [delayMin]: what the guided road costs in jams on the stretch in question. [moreM]: how much longer the other road
     * is (negative: shorter).
     */
    class Offer(val source: uniffi.ferrostar.Route, val route: uniffi.ferrostar.Route, val minutes: Int, val diff: NaviRouteDiff.Diff? = null,
                val madeAtM: Double = 0.0, val forkAtM: Double? = null, val delayMin: Int = 0, val moreM: Double = 0.0,
                /** Navi L-088: the way round a closed road far ahead - not faster, [minutes] is 0 then */
                val round: NaviFarClosure.Round? = null)

    /** Both roads with the same town surcharge, neither with the times learned on a road (Navi L-085): the other one may never have been driven. */
    fun savedS(leftS: Double, delayS: Double, other: List<uniffi.ferrostar.RouteStep>, otherDelayS: Double): Double =
        leftS + delayS - (other.sumOf { NaviWayTime.seconds(it, learned = false) } + otherDelayS)

    /**
     * Whether another road is worth offering: [savedS] in all, and on a road the driver chose though it is slower by itself
     * ([chosen]: the best, the shortest, an alternative - Navi L-068, L-081) the jams alone must be worth it ([jamS] ours,
     * [otherJamS] there) - else the minutes he accepted would bring the fastest road back after the first small jam.
     */
    fun worth(savedS: Double, jamS: Double, otherJamS: Double, chosen: Boolean): Boolean =
        savedS >= NaviKeep.MIN_SAVING_S && (!chosen || jamS - otherJamS >= NaviKeep.MIN_SAVING_S)

    /** The clock starts when the comparison is ready, and starts afresh on opening the map. */
    fun deadline(shownAtMs: Long) = shownAtMs + NaviKeep.FASTER_TAKE_MS

    /** A closure has priority even when a time-saving offer is about to be taken. */
    fun closureAhead(reports: List<NaviTraffic.Ahead>, drivenM: Double, through: Boolean) =
        if (through) null else reports.firstOrNull {
            it.closed && it.alongM > drivenM && it.alongM - drivenM < NaviKeep.CLOSURE_AHEAD_M
        }

    /** A traffic refresh recreates the incident objects, even for an unchanged closed stretch. */
    fun sameClosure(before: NaviTraffic.Ahead, now: NaviTraffic.Ahead?): Boolean =
        now != null && now.closed && before.closed && before.incident.start == now.incident.start &&
            kotlin.math.abs(before.alongM - now.alongM) < 1.0 && kotlin.math.abs(before.endM - now.endM) < 1.0

    /** An offer the driver left: the middle of its other road and what it saved then. */
    class Left(val mid: Position, val minutes: Int)

    /**
     * Navi I-115 (14.12.2026: "schlägt er mir … ständig neue Routen vor. Also sagt hier zwölf Minuten schneller, dann hat
     * er gerade neu berechnet, dann sagt er auf einmal sieben Minuten schneller"): the stretches of the guided route, in
     * its own metres, whose jams count against it when it is compared with the other road of [d]. The other road's
     * traffic is looked at for its first [lookedM] only; the guided route's whole rest is known. Counted for ours is what
     * the other road was looked at for as well (the common road before the fork and after the join, as far as that look
     * reached) and all of the stretch the other road goes round. A jam far ahead on the common road counted against
     * ours alone before - every other route, even the same road, came out faster by it.
     */
    fun counted(drivenM: Double, d: NaviRouteDiff.Diff, lookedM: Double): List<ClosedFloatingPointRange<Double>> = listOf(
        drivenM..drivenM + minOf(d.forkM, lookedM),
        drivenM + d.forkM..drivenM + d.joinM,
        drivenM + d.joinM..drivenM + d.joinM + (lookedM - d.otherJoinM).coerceAtLeast(0.0))

    /** What is known of the traffic on a road, in its own metres: TomTom's [reports] and the [jams] of reports and flow. */
    class Seen(val reports: List<NaviTraffic.Ahead>, val jams: List<NaviTraffic.Jam>)

    /** Whether the other road of [d] is asked for from the car on: its fork lies within what it was always looked at for. */
    private fun fromCar(d: NaviRouteDiff.Diff) = d.otherForkM <= NaviKeep.TRAFFIC_AHEAD_M

    /**
     * Navi L-088: the stretch of the other road of [d] whose reports are to be asked for, metres along it - to where the
     * roads meet again, however far that is. Only its first 50 km were looked at before: a jam further on it went
     * unseen while ours counted in full, and it came out as the faster one (up to 30 min wrong in the made-up drives).
     */
    fun lookedAt(d: NaviRouteDiff.Diff): ClosedFloatingPointRange<Double> =
        (if (fromCar(d)) 0.0 else d.otherForkM - FORK_ROOM_M)..d.otherJoinM + JOIN_ROOM_M

    /**
     * What the traffic costs on both roads, seconds: on [ours] (the car [drivenM] along it) and on the [other] one (null:
     * not asked for yet - the least it can cost). The road they have in common counts as [counted] says and for both the
     * same, as it is known for ours: what the flow shows there reaches not equally far along the two.
     */
    fun delays(ours: Seen, drivenM: Double, d: NaviRouteDiff.Diff, other: Seen?): Pair<Double, Double> {
        val (before, between, after) = counted(drivenM, d, NaviKeep.TRAFFIC_AHEAD_M)
        fun here(r: ClosedFloatingPointRange<Double>) = delayS(ours.reports, ours.jams, drivenM, listOf(r))
        // a jam over the fork reaches onto both roads: with the fork near each road is counted from the car on as it was seen
        val common = here(after) + if (fromCar(d)) 0.0 else here(before)
        val own = other?.let { delayS(it.reports, it.jams, 0.0, listOf((if (fromCar(d)) 0.0 else d.otherForkM)..d.otherJoinM)) } ?: 0.0
        return common + here(if (fromCar(d)) before.start..between.endInclusive else between) to common + own
    }

    /** Whether the other road of [d] is itself closed where it runs apart from ours, by its [reports] (told apart from works). */
    fun closedItself(reports: List<NaviTraffic.Ahead>, d: NaviRouteDiff.Diff): Boolean =
        reports.any { it.closed && it.endM > d.otherForkM && it.alongM < d.otherJoinM }

    private const val FORK_ROOM_M = 10_000.0
    private const val JOIN_ROOM_M = 1_000.0

    /**
     * What the guided road costs within [ranges], seconds: the larger of TomTom's own delays for the reports there and
     * the [jams] there (reports and flow, each place once) - as the whole delay is counted. A jam belongs where the
     * middle of its part still ahead lies.
     */
    fun delayS(reports: List<NaviTraffic.Ahead>, jams: List<NaviTraffic.Jam>, drivenM: Double, ranges: List<ClosedFloatingPointRange<Double>>): Double {
        fun within(m: Double) = ranges.any { m in it }
        val reported = reports.filter { it.alongM > drivenM && NaviTraffic.onOurWay(it) && within(it.alongM) }.sumOf { (it.incident.delayS ?: 0).toDouble() }
        val jammed = app.idmate.mate.navi.traffic.NaviJams.delayAheadS(jams.filter { j -> j.toM > drivenM && within((maxOf(j.fromM, drivenM) + j.toM) / 2) }, drivenM)
        return maxOf(reported, jammed)
    }

    /**
     * Whether the other road of [d] was left by the driver before ([left]) and saves no more than then by [MORE_MIN]: it
     * is not offered again ("Verwerfen" means no, not "ask again in five minutes").
     */
    fun leftBefore(left: List<Left>, d: NaviRouteDiff.Diff, minutes: Int): Boolean =
        left.any { NaviRouteDiff.offM(d.otherLine, it.mid) < SAME_M && minutes < it.minutes + MORE_MIN }

    /** Whether [d] is the road offered at [mid] before (the same offer made again, e.g. after a new route). */
    fun sameRoad(d: NaviRouteDiff.Diff, mid: Position): Boolean = NaviRouteDiff.offM(d.otherLine, mid) < SAME_M

    /**
     * Whether the car, [drivenM] along the guided route, has passed where [o]'s road parts from it ([EARLY_M] before it:
     * no time left to take it). Taken then, the route would lead away from where the car is. Keep the offer until the fork, even within [GRACE_M] of
     * where it was found: a fork right ahead in a standing jam is the very offer wanted.
     */
    fun passed(o: Offer, drivenM: Double): Boolean = passed(o.forkAtM, o.madeAtM, drivenM)
    fun passed(forkAtM: Double?, madeAtM: Double, drivenM: Double): Boolean {
        val fork = forkAtM ?: return false
        return drivenM > fork || drivenM > maxOf(fork - EARLY_M, madeAtM + GRACE_M)
    }

    /** How far ahead the car's fork still is, metres; null where unknown or passed. */
    fun forkAheadM(o: Offer, drivenM: Double): Double? = o.forkAtM?.let { it - drivenM }?.takeIf { it > 0 }

    const val SAME_M = 300.0
    const val MORE_MIN = 5
    const val EARLY_M = 100.0
    const val GRACE_M = 50.0
    /** The same road offered again within this is shown without being said again. */
    const val SAID_AGAIN_MS = 600_000L
    /** How many left offers are remembered for the trip. */
    const val LEFT_KEPT = 12
}
