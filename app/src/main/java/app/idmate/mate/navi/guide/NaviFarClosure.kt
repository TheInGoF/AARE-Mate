// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.traffic.NaviTraffic
import org.maplibre.spatialk.geojson.Position

/**
 * Navi L-088, I-123 (02.01.2027: "weil daher beruhen dann scheinbar die späten Routenumplanungen wegen irgendwelchen
 * Baustellen, die aber schon seit Stunden feststanden, weil die Strecke einfach mal 3 Stunden gesperrt war"): a road
 * closed further ahead than [NaviKeep.CLOSURE_AHEAD_M]. TomTom told of it long before, a way round was looked for only
 * right before it - often past the last good exit. The rules, pure:
 *
 *  - known, the roads part far ahead: said and shown once, with the way round to take at once - not taken by itself, for
 *    a closure is often over by then ([Stage.TOLD]);
 *  - [ASK_AT_M] before the roads part it is looked at again with the traffic of then, and offered with the timer of a
 *    faster route (L-080: left alone, it is taken);
 *  - put away by the driver: no more of it until the closure is near, then as before;
 *  - over before the car can be there (TomTom's own end): shown, not gone round.
 *
 * Motorway works are no closure here either (Navi E-035, [NaviTraffic.Ahead.closed]).
 */
internal object NaviFarClosure {
    enum class Stage {
        /** no free way round found */
        NO_WAY,
        /** said, to be asked before the roads part */
        TOLD,
        /** offered with the timer */
        OFFERED,
        /** the driver said no */
        PUT_AWAY,
    }

    /** What was done about the closure beginning at [start], when (uptime ms) and how far before it the roads part. */
    class Known(val start: Position, val stage: Stage, val atMs: Long, val forkBeforeM: Double = 0.0)

    /** The way round a closure, for its offer: where it is closed ([alongM] of the guided route), why, and what the way round costs. */
    class Round(val start: Position, val alongM: Double, val road: String, val cause: String, val moreMin: Int,
                /** the points kept from once it is taken, so a new route does not lead back */
                val away: List<Position>,
                /** taken by itself when left alone; else shown only */
                val byItself: Boolean)

    /** Of [known] what is about the closure beginning at [start] (its report moves a little from look to look). */
    fun of(known: List<Known>, start: Position): Known? = known.lastOrNull { GeoMath.metres(it.start, start) < SAME_M }

    /**
     * Whether [c] is a closure far ahead to go round, the car [drivenM] along a route of [lengthM]: reported (the flow's
     * closed roads come and go, they count when near), not at the destination itself, and not over by the time the car
     * is there.
     */
    fun counts(c: NaviTraffic.Ahead, drivenM: Double, lengthM: Double, clockMs: Long): Boolean =
        c.closed && (c.incident.road.isNotEmpty() || c.incident.text.isNotEmpty()) &&
            c.alongM - drivenM >= NaviKeep.CLOSURE_AHEAD_M && lengthM - c.alongM > END_M && !overByThen(c, drivenM, clockMs)

    /**
     * Whether the closure is over, by TomTom's end, [SPARE_MS] before the car can be there at the earliest (130 km/h
     * all the way, no stop). An end that has passed while the closure is still reported says nothing.
     */
    fun overByThen(c: NaviTraffic.Ahead, drivenM: Double, clockMs: Long): Boolean {
        val end = c.incident.endsAtMs ?: return false
        return end > clockMs && end + SPARE_MS <= clockMs + ((c.alongM - drivenM) / FASTEST_MS * 1000).toLong()
    }

    /** The closure to look at now, or null: one not known yet, or one whose next look is due. */
    fun next(reports: List<NaviTraffic.Ahead>, drivenM: Double, lengthM: Double, known: List<Known>, nowMs: Long, clockMs: Long): NaviTraffic.Ahead? =
        reports.firstOrNull { c -> counts(c, drivenM, lengthM, clockMs) && due(c, drivenM, of(known, c.incident.start), nowMs) }

    fun due(c: NaviTraffic.Ahead, drivenM: Double, k: Known?, nowMs: Long): Boolean = when (k?.stage) {
        null -> true
        // no way found, or an offer that came to nothing (its fork passed, a new route in between)
        Stage.NO_WAY, Stage.OFFERED -> nowMs - k.atMs >= RETRY_MS
        Stage.TOLD -> c.alongM - drivenM - k.forkBeforeM <= ASK_AT_M
        Stage.PUT_AWAY -> false
    }

    /** All the closures a way round must be free of: no use going round the first into the next. */
    fun toAvoid(reports: List<NaviTraffic.Ahead>, drivenM: Double, lengthM: Double, known: List<Known>, clockMs: Long): List<NaviTraffic.Ahead> =
        reports.filter { c -> counts(c, drivenM, lengthM, clockMs) && of(known, c.incident.start)?.stage != Stage.PUT_AWAY }

    /** Whether the way round is offered to be taken by itself now, its roads parting [forkM] ahead; else it is only told. */
    fun offerNow(forkM: Double): Boolean = forkM <= TELL_FROM_M

    /** [known] with this stage for the closure at [start] in place of the one before. */
    fun put(known: MutableList<Known>, k: Known) { known.removeAll { GeoMath.metres(it.start, k.start) < SAME_M }; known += k }

    /** The roads part further ahead than this: told only. */
    const val TELL_FROM_M = 30_000.0
    /** A closure told of is asked about this far before the roads part (some 9 min at 130: two looks at the traffic). */
    const val ASK_AT_M = 20_000.0
    /** A route guided for less than this is left alone: the start's own look at the closures may still replace it. */
    const val CALM_MS = 90_000L
    /** A closure only told of is shown this long. */
    const val SHOWN_MS = 60_000L
    const val RETRY_MS = 600_000L
    private const val SAME_M = 1_500.0
    private const val END_M = 1_000.0
    private const val SPARE_MS = 15 * 60_000L
    private const val FASTEST_MS = 36.0
}
