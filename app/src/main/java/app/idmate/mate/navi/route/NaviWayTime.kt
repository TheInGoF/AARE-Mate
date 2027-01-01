// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import android.content.Context
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.TripState

/**
 * Navi I-091 (02.12.2026: "auf einer 20-Minuten-Route bestimmt 10 Minuten später ... wie Google halt auch, also dass man
 * ungefähr richtig ankommt"; "es ist ja auch nicht jede Ampel rot ... vielleicht jede zweite Ampel"): the route
 * service's time is the road's own time - no red light, no queue - and while driving only the place counted, never the
 * clock: every minute at a light moved the arrival a minute (nine drives through town in the logs: 11 % longer than
 * said, eight of nine late). The time Mate shows is the service's time with what this car's drives showed on top: a
 * share more on the slow roads, where the lights are - the wait at a light as its expected value, not every light red.
 * Learned from each guided drive (clock time against the service's time). One place for every display (tile, trip plan,
 * strip, head-up, preview), so they say the same; the energy plan and the choice between routes keep the service's own
 * times. On roads driven several times the time learned there counts (Navi L-085, [LearnedTimes]); to compare roads with
 * each other it stays out ("learned = false").
 */
object NaviWayTime {
    /** Up to this pace of a step (km/h) the whole surcharge counts: roads in town. */
    const val TOWN_KMH = 50.0
    /** From this pace on none of it: roads without lights. Between the two it falls evenly. */
    const val OPEN_KMH = 90.0
    /** The surcharge before a drive was seen: the nine drives of the logs (22.-27.11.2026). */
    const val START = 0.12
    /** The surcharge stays within these, whatever a drive says. */
    const val LEAST = 0.0
    const val MOST = 0.40
    /** One drive's own figure counts within these (a drive twice as slow as said is a jam, not the town's state). */
    private const val SEEN_LEAST = -0.10
    private const val SEEN_MOST = 0.60
    /** The start value weighs like this many seconds on slow roads; the memory holds about two hours of them. */
    private const val PRIOR_S = 1_800.0
    private const val MEMORY_S = 7_200.0
    /** A drive tells something from this much of the service's time on, and this much of it on slow roads. */
    const val MIN_SERVICE_S = 300.0
    const val MIN_SLOW_S = 180.0

    private const val PREFS = "navi_way_time"

    /** The surcharge in use (a share of the service's time on town roads); [load] reads what the drives taught. */
    @Volatile var surcharge = START
        internal set
    @Volatile private var seenS = PRIOR_S
    @Volatile private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        surcharge = p.getFloat("surcharge", START.toFloat()).toDouble().coerceIn(LEAST, MOST)
        seenS = p.getFloat("seen_s", PRIOR_S.toFloat()).toDouble().coerceIn(0.0, MEMORY_S)
        loaded = true
    }

    /** How much of the surcharge a road of this pace takes: 1 in town, 0 on the open road. */
    fun weight(kmh: Double): Double = when {
        kmh <= TOWN_KMH -> 1.0
        kmh >= OPEN_KMH -> 0.0
        else -> (OPEN_KMH - kmh) / (OPEN_KMH - TOWN_KMH)
    }

    /** The same for a step of [metres] in [seconds] of the service's time; a step without a time (or a ferry) takes none. */
    fun weight(metres: Double, seconds: Double, ferry: Boolean = false): Double =
        if (ferry || seconds <= 0 || metres <= 0) 0.0 else weight(metres / seconds * 3.6)

    fun weight(step: RouteStep): Double = weight(step.distance, step.duration, NaviFerries.isFerry(step))

    /** The time a step takes as Mate says it. */
    fun seconds(step: RouteStep, share: Double = surcharge, learned: Boolean = true): Double = restS(step, 0.0, share, learned)

    /** The same from [x] metres into the step on. */
    private fun restS(step: RouteStep, x: Double, share: Double, learned: Boolean): Double {
        val factor = 1 + share * weight(step)
        return (if (learned) LearnedTimes.of(step) else null)?.leftS(x, factor)
            ?: (step.duration * factor * (if (step.distance > 0) (1 - x / step.distance).coerceIn(0.0, 1.0) else 1.0))
    }

    /** The whole route's time as Mate says it. */
    fun wholeS(route: Route, share: Double = surcharge, learned: Boolean = true): Double = route.steps.sumOf { seconds(it, share, learned) }

    /** The route's steps as length and time, for the stops along it (NaviStops.marks, NaviTripPlan.rows). */
    fun steps(route: Route, share: Double = surcharge): List<Pair<Double, Double>> = route.steps.map { it.distance to seconds(it, share) }

    /**
     * The driving time left as Mate says it: the rest of the step driven now by its length left, and the steps after it
     * (as the guidance reckons its own time left, with the surcharge on each).
     */
    fun leftS(t: TripState.Navigating, share: Double = surcharge, learned: Boolean = true): Double {
        if (t.remainingSteps.isEmpty()) return t.progress.durationRemaining
        return toTurnS(t, share, learned) + t.remainingSteps.drop(1).sumOf { seconds(it, share, learned) }
    }

    /** The time to the next turn at the pace of the step driven now, as Mate says it. */
    fun toTurnS(t: TripState.Navigating, share: Double = surcharge, learned: Boolean = true): Double {
        val now = t.remainingSteps.firstOrNull() ?: return 0.0
        return if (now.distance > 0) restS(now, (now.distance - t.progress.distanceToNextManeuver).coerceIn(0.0, now.distance), share, learned) else 0.0
    }

    /** Standing this long without a metre is a break (a stop at the baker's, a charge), not a traffic light. */
    const val PAUSE_S = 150.0
    /** A step of the guidance longer than this is a gap (the tablet slept): it tells nothing. */
    private const val GAP_S = 30.0

    /**
     * What one guided drive shows of the town's roads, step by step: the clock and the route service's time, each
     * weighed by how much of a town road the step driven is ([weight]). Only the slow roads are set against each other -
     * Navi I-094 (02.12.2026, from the logs' drives: on roads planned faster than 70 km/h the car took 0.90 of the
     * service's time, on those slower 1.11): a drive's whole clock against its whole service time let a motorway
     * driven faster than planned pull the town's surcharge down.
     */
    class Drive {
        /** The clock on slow roads, and the service's time used up on them (both weighed), and that time in all. */
        var slowClockS = 0.0; private set
        var slowServiceS = 0.0; private set
        var serviceS = 0.0; private set
        private var standS = 0.0; private var standCountedS = 0.0      // the stand going on: how long, and what of it counted

        /**
         * A step of the guidance: [dtS] on the clock, the service's time left fell by [fellS] (null on a new route: its
         * time left jumps), on a road of [weight]; [standing]: the car made no way. A stand that reaches [PAUSE_S] is a
         * break - what was counted of it is taken back, and nothing more of it counts.
         */
        fun tick(dtS: Double, fellS: Double?, weight: Double, standing: Boolean) {
            if (dtS <= 0 || dtS >= GAP_S) return
            if (fellS != null && fellS > 0 && fellS < 600) { serviceS += fellS; slowServiceS += fellS * weight }
            if (!standing) { standS = 0.0; standCountedS = 0.0; slowClockS += dtS * weight; return }
            if (standS >= PAUSE_S) return
            standS += dtS
            if (standS >= PAUSE_S) { slowClockS -= standCountedS; standCountedS = 0.0 }
            else { slowClockS += dtS * weight; standCountedS += dtS * weight }
        }

        /** The share more the slow roads took on this drive, null when it was too short to tell. */
        fun seen(): Double? = seen(slowClockS, serviceS, slowServiceS)
    }

    /**
     * What one drive showed: [slowClockS] on the clock on slow roads against [slowS] of the service's time on them
     * (both weighed by [weight]); [serviceS] the service's time used up in all. Null when the drive was too short to tell.
     */
    fun seen(slowClockS: Double, serviceS: Double, slowS: Double): Double? =
        if (serviceS < MIN_SERVICE_S || slowS < MIN_SLOW_S) null else (slowClockS / slowS - 1).coerceIn(SEEN_LEAST, SEEN_MOST)

    /** The surcharge after a drive that showed [seen] over [slowS] seconds, from [before] kept over [keptS]. */
    fun blend(before: Double, keptS: Double, seen: Double, slowS: Double): Double {
        val kept = keptS.coerceIn(0.0, MEMORY_S)
        return ((before * kept + seen * slowS) / (kept + slowS)).coerceIn(LEAST, MOST)
    }

    /** A drive ended: its figures taken into the surcharge and kept. Returns what the drive itself showed, null when too short. */
    @Synchronized
    fun learn(context: Context, slowClockS: Double, serviceS: Double, slowS: Double): Double? {
        load(context)
        val seen = seen(slowClockS, serviceS, slowS) ?: return null
        surcharge = blend(surcharge, seenS, seen, slowS)
        seenS = (seenS + slowS).coerceAtMost(MEMORY_S)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat("surcharge", surcharge.toFloat()).putFloat("seen_s", seenS.toFloat()).apply()
        return seen
    }
}
