// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import app.idmate.mate.core.GeoMath
import org.maplibre.spatialk.geojson.Position

/**
 * Navi L-077: when the rolling planning asks the driver instead of changing the route by itself (the card of
 * [NaviChargeAsk]), and when a planned charging stop counts as driven past - pure, for the tests.
 */
internal object NaviChargeAskRules {
    /** What a question is about: the next stop or the destination probably not reached, or a better charging stop. */
    enum class Kind { NOT_REACHED, BETTER }

    /** The driver's answer: "Weiter so", "15 Min. Ruhe", "Alternative vorschlagen". */
    enum class Answer { KEEP, QUIET, TAKE }

    /** A problem: its kind and where ([at]: the stop, "" the destination) - another kind or another place is a new one. */
    data class Problem(val kind: Kind, val at: String)

    /** A "Weiter so" holds until the level expected on arrival is this many points lower than when asked. */
    const val WORSE_PERCENT = 3.0
    /** "15 Min. Ruhe": no question and no change of the route for this long. */
    const val QUIET_MS = 15 * 60_000L
    /** A card left without an answer this long on the screen counts as "Weiter so". */
    const val SHOWN_MS = 3 * 60_000L

    /** The question a check's decision asks; null: none (the plan holds). */
    fun kindOf(kind: ChargeRolling.Kind, urgent: Boolean): Kind? = when {
        kind == ChargeRolling.Kind.LOW -> Kind.NOT_REACHED
        kind == ChargeRolling.Kind.MOVE -> if (urgent) Kind.NOT_REACHED else Kind.BETTER
        else -> null
    }

    /** Where a problem is, as a key: the stop's place, "" for the destination. */
    fun placeKey(at: Position?): String = at?.let { "%.5f,%.5f".format(java.util.Locale.ROOT, it.latitude, it.longitude) } ?: ""

    /** The car's use against the model as the card says it: x1.24 is "+24 %". */
    fun usePercent(scale: Double): Int = Math.round((scale - 1) * 100).toInt()

    /** The answers of one trip: when the same problem is asked again, and the quiet time. */
    class Memory {
        private var quietUntil = 0L
        private val kept = HashMap<Problem, Double>()

        /** Until when "15 Min. Ruhe" holds (0: not asked for). */
        val quietUntilMs: Long get() = quietUntil

        fun quiet(nowMs: Long) = nowMs < quietUntil

        /** Whether [p] with [arrivePercent] expected on arrival may be asked at [nowMs]. */
        fun mayAsk(p: Problem, arrivePercent: Double, nowMs: Long): Boolean {
            if (quiet(nowMs)) return false
            val k = kept[p] ?: return true
            return arrivePercent <= k - WORSE_PERCENT
        }

        /** The driver's answer [a] to [p], asked with [arrivePercent] expected on arrival. */
        fun answer(a: Answer, p: Problem, arrivePercent: Double, nowMs: Long) {
            when (a) {
                Answer.KEEP -> kept[p] = arrivePercent
                Answer.QUIET -> quietUntil = nowMs + QUIET_MS
                // a new route over other stops: what was kept belonged to the plan before
                Answer.TAKE -> kept.clear()
            }
        }

        /** A new trip. */
        fun clear() { quietUntil = 0L; kept.clear() }

        /** The answers as they are, kept with the trip over a restart of Mate (NaviResume). */
        fun save() = Saved(quietUntil, HashMap(kept))

        /** The answers kept with the trip going on. */
        fun load(s: Saved) { quietUntil = s.quietUntilMs; kept.clear(); kept.putAll(s.kept) }
    }

    /** The driver's answers of a trip as kept with it: until when "15 Min. Ruhe" holds, each problem kept with its level. */
    class Saved(val quietUntilMs: Long, val kept: Map<Problem, Double>)

    /**
     * How long a question was really on the screen (Navi L-077: no "Weiter so" taken for a card the driver could not see -
     * the navigation behind another area of Mate). [on] and [off] as the card comes and goes; [restart] for a new question.
     */
    class Seen {
        private var total = 0L
        private var from = 0L
        fun on(nowMs: Long) { if (from == 0L) from = nowMs }
        fun off(nowMs: Long) { if (from != 0L) { total += nowMs - from; from = 0L } }
        fun restart(nowMs: Long) { total = 0L; if (from != 0L) from = nowMs }
        fun ms(nowMs: Long) = total + if (from != 0L) nowMs - from else 0L
    }

    /**
     * Navi L-077 (d): a planned charging stop the car drove past on purpose (the car's own range said it reaches further)
     * - no "turn around" back to it. Decided along the way, not by straight lines (a winding road can lead away from a
     * stop still ahead): each stop has a route that goes to it with the car before it ([Way], the guided route as it was
     * then); the stop is behind once the car is back on that route [BEHIND_M] beyond the stop's place on it - the road
     * driven on where the route had turned off to the charger. Sooner, [BACK_BEHIND_M], when the guided route now leads
     * back to the stop through where the car is ([backThrough]). Straight lines only check on top: the car is not at the
     * stop and has got farther from it at [AWAY_LOOKS] looks in a row.
     */
    class PassWatch {
        private class Seen(var last: Double, var away: Int, var way: Way? = null)
        private val seen = HashMap<String, Seen>()

        /**
         * The route [line] guided now (the car [carM] along it, at [car]), for the stop [key] at [stop]: taken as the
         * stop's way when it goes to the stop with the car before it. Not a route turning back to it ([backThrough]); and
         * with a way already, only while the car is on that way before the stop - off it (the route left where it turned
         * off to the charger) or beyond the stop, the way the car drove by stays.
         */
        fun route(key: String, line: List<Position>, carM: Double, car: Position, stop: Position) {
            val s = seen.getOrPut(key) { Seen(GeoMath.metres(car, stop), 0) }
            val old = s.way
            if (old?.line === line) return
            if (old != null) { val at = old.at(car) ?: return; if (at >= old.stopM) return }
            if (backThrough(line, car, stop)) return
            s.way = Way.of(line, stop, carM) ?: return
        }

        /** One look at the stop [key] at [stop] with the car at [car]; [routeBack]: the route guided now leads back through the car. True: driven past. */
        fun look(key: String, car: Position, stop: Position, routeBack: Boolean = false): Boolean {
            val toStop = GeoMath.metres(car, stop)
            val s = seen.getOrPut(key) { Seen(toStop, 0) }
            // a step counts once it is [STEP_M]: a car standing (a red light) neither goes away nor comes nearer
            if (toStop > s.last + STEP_M) { s.away++; s.last = toStop }
            else if (toStop < s.last - STEP_M) { s.away = 0; s.last = toStop }
            val way = s.way ?: return false
            val at = way.at(car) ?: return false
            if (s.away < AWAY_LOOKS || toStop <= NEAR_M) return false
            return at >= way.stopM + BEHIND_M || (routeBack && at >= way.stopM + BACK_BEHIND_M)
        }

        fun clear() = seen.clear()
    }

    /**
     * A route that goes to a stop: its [line], the metres along it ([cum]) and where the stop lies on it ([stopM]); the
     * car's place on it follows the car from look to look ([at]), so that a road the route takes twice is no jump.
     */
    class Way private constructor(val line: List<Position>, private val cum: DoubleArray, val stopM: Double, private var lastM: Double) {
        /** Metres along the line to the car at [p] (the pass of the line nearest the last one); null: the car is not on it. */
        fun at(p: Position): Double? {
            val near = onLine(line, cum, p, ON_WAY_M)
            if (near.isEmpty()) return null
            val m = near.minBy { Math.abs(it - lastM) }
            lastM = m
            return m
        }

        companion object {
            /** The way of [line] to [stop], the car [carM] along it; null: the line does not go to it (none of it within [STOP_ON_LINE_M]). */
            fun of(line: List<Position>, stop: Position, carM: Double): Way? {
                if (line.size < 2) return null
                val cum = DoubleArray(line.size).also { m -> for (i in 1 until line.size) m[i] = m[i - 1] + GeoMath.metres(line[i - 1], line[i]) }
                val k = line.indices.minBy { GeoMath.metres(line[it], stop) }
                if (GeoMath.metres(line[k], stop) > STOP_ON_LINE_M) return null
                return Way(line, cum, cum[k], carM)
            }
        }
    }

    /**
     * The places along [line] ([cum]: metres to each point) within [maxM] of [p], one per pass of the line by it (between
     * its points too, a motorway's points lie far apart).
     */
    fun onLine(line: List<Position>, cum: DoubleArray, p: Position, maxM: Double): List<Double> {
        val kx = 111_320.0 * Math.cos(Math.toRadians(p.latitude)); val ky = 111_320.0
        val out = ArrayList<Double>()
        var bestM = -1.0; var bestD = Double.MAX_VALUE
        for (i in 1 until line.size) {
            val ax = (line[i - 1].longitude - p.longitude) * kx; val ay = (line[i - 1].latitude - p.latitude) * ky
            val bx = (line[i].longitude - p.longitude) * kx; val by = (line[i].latitude - p.latitude) * ky
            val dx = bx - ax; val dy = by - ay
            val len = dx * dx + dy * dy
            val t = if (len <= 0.0) 0.0 else (-(ax * dx + ay * dy) / len).coerceIn(0.0, 1.0)
            val x = ax + t * dx; val y = ay + t * dy
            val d = Math.sqrt(x * x + y * y)
            if (d <= maxM) {
                if (d < bestD) { bestD = d; bestM = cum[i - 1] + t * (cum[i] - cum[i - 1]) }
            } else if (bestM >= 0) { out += bestM; bestM = -1.0; bestD = Double.MAX_VALUE }
        }
        if (bestM >= 0) out += bestM
        return out
    }

    /**
     * Navi L-077 (d): the route [line] reaches [stop] and comes back through [car]'s place after it - the stop lies behind,
     * the route turns round to it (the waypoint the car drove past).
     */
    fun backThrough(line: List<Position>, car: Position, stop: Position, nearM: Double = BACK_NEAR_M): Boolean {
        if (line.size < 2) return false
        var k = 0; var best = Double.MAX_VALUE
        for (i in line.indices) { val d = GeoMath.metres(line[i], stop); if (d < best) { best = d; k = i } }
        if (best > STOP_ON_LINE_M) return false
        for (i in k + 1 until line.size) if (GeoMath.metres(line[i], car) < nearM) return true
        return false
    }

    /** How far beyond the stop's place on its way the car must be. */
    const val BEHIND_M = 1_000.0
    /** The same with the route leading back through the car's place. */
    const val BACK_BEHIND_M = 300.0
    /** Looks in a row the car got farther from the stop. */
    const val AWAY_LOOKS = 2
    /** Less than this between two looks is no movement. */
    const val STEP_M = 50.0
    /** A car this near the stop is at it (the last metres to a charger can lead back along the way in). */
    const val NEAR_M = 400.0
    /** The route passes the car's place this close. */
    const val BACK_NEAR_M = 80.0
    /** The route goes to the stop: one of its points this close to it. */
    const val STOP_ON_LINE_M = 400.0
    /** The car is on a way this close to its line (the position's error, the other carriageway). */
    const val ON_WAY_M = 60.0
}
