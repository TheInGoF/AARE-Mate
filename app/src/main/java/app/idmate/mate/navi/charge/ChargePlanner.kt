// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.route.NaviFerries
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.TripRules
import app.idmate.mate.navi.vehicle.ChargeEnergy
import app.idmate.mate.navi.vehicle.EnergyModel
import app.idmate.mate.navi.vehicle.NaviRain
import org.maplibre.spatialk.geojson.Position

/**
 * Charging stops for a route (O182, O187: "laderouten planung … von google abgucken, aber clean code"). The rules are
 * what Google Maps visibly does, our own code:
 *  - the battery is followed along the route with the car's energy model; below [Rules.atDestination] on arrival the
 *    route needs stops;
 *  - a stop is a fast charger close to the route, reached with at least [Rules.atCharger]; the chain of stops is the one
 *    of least time from driving, the way to the chargers, stopping and charging ([ChargeChain], Navi L-029);
 *  - it charges only what is needed for the rest of the way (plus the reserve and buffer), at most [Rules.chargeUpTo] -
 *    above it the car charges slowly and the next stop is quicker;
 *  - charging time from the car's charging curve, limited by the charger.
 * Pure arithmetic: the route comes in as a [Track], the chargers from a lookup; replanning the route over the stops is
 * the caller's (Valhalla), which then asks [replay] for the times on the new route.
 */
internal object ChargePlanner {
    data class Rules(val atCharger: Double = 10.0, val atDestination: Double = 10.0, val chargeUpTo: Double = 80.0,
                     val minKw: Int = 100, val searchM: Double = 2_000.0, val preferred: Set<String> = emptySet(),
                     val only: Boolean = false,
                     /** O226: the driver's rating of a charger (0 none, 1-5), for choosing among those allowed. */
                     val rating: (Charger) -> Int = { 0 },
                     /** Navi L-029 step D: percent on top of the least levels for a stop this many km ahead. */
                     val buffer: (Double) -> Double = { 0.0 },
                     /** Navi O-015, Q-050: a stop that charges charges at least this long (0: as short as it needs). */
                     val minMinutes: Double = 0.0,
                     /** Navi L-061: what each further stop costs the plan besides its time (fewer, longer stops) */
                     val stopPenaltyMin: Double = 0.0,
                     /**
                      * Navi L-064 (29.11.2026: "hier würde ich gerne bis 80 % laden oder weiter – sein vorgeschlagenes
                      * Ladeziel überschreiben … oder für meine Montagewoche vorratsladen"): the level the driver wants to
                      * leave a charger with, set once for this trip; null as planned. Above the highest level allowed.
                      */
                     val targetAt: (Charger) -> Double? = { null }) {
        /** Strictly the chosen networks (O213). */
        val strict get() = only && preferred.isNotEmpty()
        /** A charger outside the chosen networks, when there are some. */
        fun outside(c: Charger) = preferred.isNotEmpty() && (c.network == null || c.network !in preferred)
        companion object {
            /**
             * The driver's own values from the phone app (O205), shaped by the journey's travel style (Navi L-061:
             * short stops, or few long ones) - every plan of the trip, before it and on the way, goes by the same.
             * Navi L-082: [own] what a trip from IDmate was planned with, in place of the settings (the one guided unless given).
             */
            fun of(s: net.prototux.aare.Settings, style: TravelSpeed.Style? = null,
                   /** Navi L-076: for the trip chosen - with the destination's least level as that trip was planned ([NaviKeep.arriveLeast]) */
                   trip: Boolean = true, own: TripRules? = NaviKeep.tripRules.value) = (style ?: TravelSpeed.planStyle(s.appContext, own)).shape(
                Rules(s.chargeMinAtCharger.toDouble(), s.chargeMinAtDestination.toDouble(),
                s.chargeMaxLevel.toDouble(), preferred = s.chargeNetworks, only = s.chargeNetworksOnly,
                rating = { ch -> ChargerVisits.rating(s.appContext, ch) }, minMinutes = s.chargeMinMinutes.toDouble(),
                targetAt = { ch -> NaviKeep.chargeTargetFor(ch) }).let { own?.over(it) ?: it })
                .let { r -> NaviKeep.arriveLeast?.takeIf { trip }?.let { r.copy(atDestination = it) } ?: r }
                .also { stopExtraMinutes = s.chargeStopExtraMin.toDouble() }
        }
    }

    /** The route as the planner sees it: points with distance (m), time (s) and energy (Wh) from the start. */
    class Track(val points: List<Position>, val metres: DoubleArray, val seconds: DoubleArray, val wh: DoubleArray,
                /** What the energy was made of (climb, wind, temperature, rain), for the log. */
                val parts: ChargeEnergy.Parts? = null) {
        val size get() = points.size

        /** The station lookup and the solver visit track points. Fill long gaps without changing the model totals. */
        fun sampled(): Track {
            fun pieces(i: Int) = kotlin.math.ceil((metres[i] - metres[i - 1]) / TRACK_STEP_M).toInt().coerceIn(1, 4096)
            val count = 1 + (1 until size).sumOf { pieces(it) }
            if (size < 2 || count == size) return this
            val pts = ArrayList<Position>(count)
            val m = DoubleArray(count)
            val s = DoubleArray(count)
            val e = DoubleArray(count)
            for (i in points.indices) {
                if (i > 0) {
                    val n = pieces(i)
                    val a = points[i - 1]
                    val b = points[i]
                    for (j in 1 until n) {
                        val t = j.toDouble() / n
                        val at = NaviStops.Along(i, t)
                        m[pts.size] = at.sample(metres)
                        s[pts.size] = at.sample(seconds)
                        e[pts.size] = at.sample(wh)
                        pts += Position(longitude = a.longitude + t * (b.longitude - a.longitude),
                            latitude = a.latitude + t * (b.latitude - a.latitude))
                    }
                }
                m[pts.size] = metres[i]
                s[pts.size] = seconds[i]
                e[pts.size] = wh[i]
                pts += points[i]
            }
            return Track(pts, m, s, e, parts)
        }
    }

    /** [overLimit]: charged above the driver's highest level, because nothing else reaches on from there (O205). */
    class Stop(val charger: Charger, val atM: Double, val arrivePercent: Double, val leavePercent: Double, val chargeMinutes: Double,
               val overLimit: Boolean = false) {
        /** The time the stop takes: the charging and what goes with it ([stopExtraMinutes]), for arrival times. */
        val stayMinutes get() = chargeMinutes + stopExtraMinutes
    }
    class Plan(val stops: List<Stop>, val arrivePercent: Double) {
        val chargeMinutes get() = stops.sumOf { it.chargeMinutes }
        /** The time all stops take, for the arrival time. */
        val stayMinutes get() = stops.sumOf { it.stayMinutes }
    }

    /**
     * Minutes a charging stop takes beyond the charging itself (Ingo, 22.11.2026: "Bis sich die Ladung aufgebaut hat,
     * dauert es meistens schon eine Minute … Das Einparken, Anhalten, Anstecken kann man wahrscheinlich auch nochmal 2
     * Minuten draufrechnen … Eventuell einstellbar in den Ladeeinstellungen"): parking, plugging in, the power coming up.
     * The driver's value (Settings.chargeStopExtraMin), set whenever the rules are read.
     */
    @Volatile var stopExtraMinutes = 3.0

    /**
     * The times at [stops] once the route goes over them (Valhalla replanned it): each charger at its nearest point of
     * the new track, charged to what the rest needs as in [ChargeChain.plan].
     */
    fun replay(track: Track, car: EnergyModel.Car, startPercent: Double, stops: List<Charger>, rules: Rules = Rules(),
               above: Set<Charger> = emptySet()): Plan {
        val pct = { wh: Double -> wh / car.capacityWh * 100.0 }
        // each stop's place on the new track, in order
        val at = NaviStops.positions(track.points, stops.map { it.at })
        var level = startPercent
        var fromWh = track.wh.first()
        val out = stops.mapIndexed { k, c ->
            val wh = at[k].sample(track.wh)
            val arrive = level - pct(wh - fromWh)
            // a stop the plan had to charge above the highest level (O205) may do so on the new route too
            // Navi L-064: the level the driver set for this charger - at least that, beyond the highest level too
            val wanted = rules.targetAt(c)?.coerceIn(0.0, FULL)
            val cap = if (c in above || wanted != null) FULL else rules.chargeUpTo
            var leave = maxOf(arrive, minOf(cap, pct(track.wh.last() - wh) + rules.atDestination + MARGIN))
            if (wanted != null) leave = maxOf(leave, minOf(wanted, FULL))
            // enough at least for the next stop with its reserve - a stop moved earlier (F3, another charger chosen)
            // left the next one at 8 % (16.11.2026); more than the highest level only then, marked as over it
            at.getOrNull(k + 1)?.let { j ->
                val needNext = pct(j.sample(track.wh) - wh) + rules.atCharger + MARGIN
                if (leave < needNext) leave = minOf(FULL, needNext)
            }
            leave = longEnough(leave, rules) { chargeMinutes(arrive, it, c.kw, car) }
            Stop(c, at[k].sample(track.metres), arrive, leave, chargeMinutes(arrive, leave, c.kw, car), leave > arrive && leave > rules.chargeUpTo + 0.5 && wanted == null)
                .also { level = leave; fromWh = wh }
        }
        return Plan(out, level - pct(track.wh.last() - fromWh))
    }

    /** Another charger for a stop: which, and how far before (negative) or after it lies along the route. */
    class Alternative(val charger: Charger, val shiftM: Double)

    /**
     * Other chargers for [stop] on [track] (F3, as ABRP offers them): strong ones near the route from [BEFORE_M] before to
     * [AFTER_M] after it, not the stop itself nor another planned one; preferred networks first, then the strongest,
     * then the nearest to the stop; at most [max].
     */
    fun alternatives(track: Track, stop: Stop, planned: List<Charger>, chargers: (Position, Double, Int) -> List<Charger>,
                     rules: Rules = Rules(), max: Int = 3): List<Alternative> {
        val found = LinkedHashMap<Charger, Double>()
        var lastM = -1e9
        for (i in 0 until track.size) {
            val m = track.metres[i]
            if (m < stop.atM - BEFORE_M || m > stop.atM + AFTER_M || m - lastM < SAMPLE_M) continue
            lastM = m
            for (c in chargers(track.points[i], rules.searchM, rules.minKw)) {
                if (planned.any { GeoMath.metres(it.at, c.at) < 150 } || c in found) continue
                found[c] = m - stop.atM
            }
        }
        // only the chosen networks offered (O213) - none of them near: no other (16.11.2026: Shell and Pfalzwerke were
        // offered with only Tesla and IONITY chosen)
        return (if (rules.strict) found.entries.filter { !rules.outside(it.key) } else found.entries).sortedWith(compareByDescending<Map.Entry<Charger, Double>> { it.key.network != null && it.key.network in rules.preferred }
            .thenByDescending { it.key.kw }.thenBy { Math.abs(it.value) })
            .distinctBy { "%.3f,%.3f".format(java.util.Locale.ROOT, it.key.at.latitude, it.key.at.longitude) }
            .take(max).map { Alternative(it.key, it.value) }
    }

    private const val BEFORE_M = 25_000.0
    private const val AFTER_M = 10_000.0

    /**
     * The level to leave with so that the stop charges at least [Rules.minMinutes] (Navi O-015, Q-050; Ingo, 22.11.2026:
     * "Q50 ja, Option in den Einstellungen"): a stop of 1 min (22 -> 24 %) costs the way there and plugging in all the same,
     * so it charges on, in 1 % steps, up to the highest level - never above it for this, and never less than [leave].
     * [minutes] gives the charging time up to a level.
     */
    fun longEnough(leave: Double, rules: Rules, minutes: (Double) -> Double): Double {
        if (rules.minMinutes <= 0.0 || leave >= rules.chargeUpTo || minutes(leave) >= rules.minMinutes) return leave
        var l = leave
        while (l < rules.chargeUpTo && minutes(l) < rules.minMinutes) l = minOf(rules.chargeUpTo, l + 1.0)
        return l
    }

    /** Minutes from [fromPercent] to [toPercent] in 1 % steps at the lower of the charger and the car's curve. */
    fun chargeMinutes(fromPercent: Double, toPercent: Double, chargerKw: Int, car: EnergyModel.Car): Double {
        var p = fromPercent.coerceIn(0.0, FULL)
        val end = toPercent.coerceIn(0.0, FULL)
        var minutes = 0.0
        while (p < end) {
            minutes += EnergyModel.dcMinutes(car, chargerKw, p, minOf(1.0, end - p))
            p += 1.0
        }
        return minutes
    }

    /**
     * The track of a Ferrostar route: each piece at the speed of the step it belongs to, its energy from [ChargeEnergy]
     * (Navi L-029: climb from [heights], temperature, wind and rain from [weather] where and when the car gets there).
     * [rainKwh100]: IDmate's learned extra for rain at a place reached so many seconds from now ([NaviRain]); while IDmate
     * has learned none, the forecast's rain counts instead.
     */
    fun track(route: uniffi.ferrostar.Route, car: EnergyModel.Car,
              rainKwh100: ((Position, Double) -> Double?)? = if (NaviRain.active) NaviRain::kwh100At else null,
              heights: ChargeEnergy.Heights? = null, weather: ChargeEnergy.Weather? = null,
              /** Navi L-056: the speed driven at a point instead of the route's (metres along, its place, the route's speed there). */
              speed: ((Double, Position, Double) -> Double)? = null): Track {
        val pts = route.geometry.map { Position(longitude = it.lng, latitude = it.lat) }
        val kmh = DoubleArray(pts.size)
        // the steps' ends along the route, for each piece's speed
        val stepEnd = route.steps.runningFold(0.0) { a, st -> a + st.distance }.drop(1)
        // the steps on a ferry (Valhalla's answer, NaviFerries): the car rides along, no energy
        val ferrySteps = NaviFerries.steps(route)
        val ferry = ferrySteps?.let { BooleanArray(pts.size) }
        var k = 0; var m = 0.0
        for (i in 1 until pts.size) {
            m += GeoMath.metres(pts[i - 1], pts[i])
            while (k < route.steps.lastIndex && m > stepEnd[k]) k++
            val st = route.steps[k]
            kmh[i] = if (st.duration > 0) (st.distance / st.duration * 3.6).coerceIn(5.0, 200.0) else 50.0
            if (speed != null) kmh[i] = speed(m, pts[i], kmh[i])
            if (ferry != null) ferry[i] = ferrySteps[k]
        }
        return ChargeEnergy.track(pts, kmh, car, heights, weather, rainKwh100, ferry = ferry).sampled()
    }

    private const val FULL = 100.0
    private const val MARGIN = 3.0          // % on top of the destination's reserve: the model is an estimate
    private const val SAMPLE_M = 1_000.0
    private const val TRACK_STEP_M = 100.0
}

/**
 * Navi L-076: the battery reaches the destination without a stop of the plan's ([bare] %, at least what a charging stop
 * needs) but below the driver's reserve there - then no stop is planned for the reserve alone, the driver is asked.
 */
internal fun reachesBelowReserve(bare: Double?, atCharger: Double, atDestination: Double) =
    bare != null && bare >= atCharger && bare < atDestination - 0.5

/**
 * Navi L-079 (14.12.2026: "Bei Kurzstrecken, wo ich keine Ladung plane ... wenn er von sich aus auch nicht direkt 'ne
 * Ladestation raussucht. Sondern nur den Hinweis, dass ... der Ladestand unter 30 am Ziel ist"): the least level at
 * the destination a trip is planned and driven with. [wanted] is what the driver wants there (the reserve, at home his
 * value for home), [bare] what the battery arrives with without a stop of the plan's. Where the battery reaches with
 * what a charging stop needs ([atCharger]), no stop is looked for by itself - not before the trip (L-076, now at home
 * too) and not on the way when the forecast falls below the wanted level: the level on the tile gets its orange frame
 * instead. The wanted level holds where the driver asked for it ([wantsFull]), where a stop is needed anyway, and on a
 * trip with a charging stop of the driver's own ([ownStops]) that arrives with it.
 */
internal fun arriveLeast(bare: Double?, atCharger: Double, wanted: Double, ownStops: Boolean, wantsFull: Boolean): Double = when {
    wantsFull || bare == null || bare < atCharger -> wanted
    reachesBelowReserve(bare, atCharger, wanted) || !ownStops -> minOf(atCharger, wanted)
    else -> wanted
}

/**
 * The destination's levels of one planned route: [least] what the trip counts with where it is not the reserve (null:
 * the reserve), [asked] the level the battery arrives with where no stop was planned for the wanted level alone (the
 * preview offers that stop; null: nothing to offer), [wanted] what the driver wants there.
 */
internal class ArriveLevels(val least: Double?, val asked: Double?, val wanted: Double)
