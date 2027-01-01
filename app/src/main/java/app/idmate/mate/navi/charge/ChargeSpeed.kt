// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.route.TripRules
import app.idmate.mate.navi.vehicle.EnergyModel
import org.maplibre.spatialk.geojson.Position

/**
 * The speed worth driving, stop to stop (Navi L-056, 27.11.2026: "Das lohnt sich, wenn du mit 120 bis nach Potsdam
 * fährst, dann bist du schneller am Ziel, als wenn du mit 150 bis nach Beelitz fährst … von Stopp zu Stopp … mit
 * Geschwindigkeitsempfehlungen am Verkehrszeichen als freundlicher Hinweis"; "auf der Autobahn nicht unter 120 km/h,
 * nur wenn ich den Ladestopp vielleicht nicht erreiche: dann lieber 110 oder 100, abgestuft, so wie Tesla … nicht immer
 * gleich neu berechnen").
 *
 * The trip is planned once for each of [SPEEDS] on the open stretches (where there is no limit or one above it), each
 * with its own charging stops; the quickest to the destination wins, of nearly equals the slower. Then, the stops kept,
 * each stretch from stop to stop gets its own speed - a short charge after it may call for a slower one before it, a
 * long one or the destination near for a quicker one. Worked out at the start and anew when the car leaves a charging
 * stop; on the way only [stepDown] when the next stop comes into doubt.
 */
internal object ChargeSpeed {
    /** The speeds weighed on open stretches, km/h: never below 120 on the motorway when planning. */
    val SPEEDS = listOf(120, 130, 140, 150, 160)
    /** Down to these, one at a time, only when the next stop is in doubt on the way. */
    val SAFE = listOf(110, 100)
    /** Stretches the route takes at this or more are open ones (motorways, fast roads); slower ones stay as they are. */
    const val OPEN_KMH = 90.0
    /** Of speeds this close in time at the destination, the slower is recommended. */
    const val TIE_MIN = 2.0
    /** On the way, slower than planned only when the next stop's level on arrival falls below this (close to empty). */
    const val STEP_AT_PERCENT = 5.0
    /** …for this long without a break (one look at a level in passing is not enough; Navi I-072), */
    const val STEP_HOLD_MS = 60_000L
    /** …and not before a new route has run this long (its stops and the plan on the way taken over first). */
    const val STEP_SETTLE_MS = 120_000L
    /** A recommendation only where the open stretches a speed changes are this long at least. */
    const val MIN_OPEN_KM = 20.0

    /**
     * Navi I-077: the speed the way ahead is counted with on the way - the advised [v] on the open road, but no faster than
     * the driver's own learned speed there ([cruise], NaviPace; null: not learned yet, the advice as it is).
     */
    fun asDriven(v: Double, base: Double, cruise: Double?): Double =
        if (cruise == null || base < OPEN_KMH || v <= cruise) v else cruise

    /** The speed at a place: [v] on an open stretch where [limit] allows it, else the route's own ([base]). */
    fun speedAt(v: Int, base: Double, limit: Int?): Double = if (base < OPEN_KMH) base else when (limit) {
        NaviLimits.UNLIMITED -> v.toDouble()
        null, 0 -> minOf(v.toDouble(), base)
        else -> minOf(v.toDouble(), limit.toDouble())
    }

    /**
     * The speed function for a track: stretch k (up to [endsM][k] metres along, the last to the end) at [kmh][k], the
     * limits from [limitAt].
     */
    fun legs(kmh: List<Int>, endsM: List<Double>, limitAt: (Position) -> Int?): (Double, Position, Double) -> Double = { m, p, base ->
        val k = endsM.indexOfFirst { m <= it }.let { if (it < 0) kmh.lastIndex else it }.coerceIn(0, kmh.lastIndex)
        if (base < OPEN_KMH) base else speedAt(kmh[k], base, limitAt(p))
    }

    /** What is recommended: a speed per stretch from stop to stop ([kmh], [endsM]), the plan with it, the speeds weighed. */
    class Advice(val kmh: List<Int>, val endsM: List<Double>, val plan: ChargeChain.Result, val uniform: List<Option>,
                 /** Navi L-058: the driver's own travel speed for today, not the quickest */
                 val chosen: Boolean = false) {
        /** The speed of the stretch [m] metres along. */
        fun at(m: Double): Int = kmh[endsM.indexOfFirst { m <= it }.let { if (it < 0) kmh.lastIndex else it }.coerceIn(0, kmh.lastIndex)]
        /** The quickest plan at one speed above the first stretch's, to show what driving faster would bring. */
        val faster: Option? get() = uniform.filter { it.kmh > kmh.first() }.minByOrNull { it.totalMinutes }
        /**
         * The same advice on the route as finally planned: the stretches ending at its stops [stopsM] (metres along) and
         * at [totalM]. The same number of stops: the speeds as they are; else each stretch takes the speed of the one its
         * end fell in before.
         */
        fun along(stopsM: List<Double>, totalM: Double): Advice {
            val ends = stopsM + totalM
            val k = if (ends.size == kmh.size) kmh else ends.map { at(it - 1.0) }
            return Advice(k, ends, plan, uniform, chosen)
        }
        fun describe() = "per stretch " + kmh.joinToString("/") + " km/h, %.0f min with %d stop(s); weighed: ".format(java.util.Locale.ROOT,
            plan.tripMinutes, plan.links.size) + uniform.joinToString { "%d km/h %.0f min (%d stop(s))".format(java.util.Locale.ROOT, it.kmh, it.totalMinutes, it.stops) }
    }

    /**
     * The speeds as kept while driving (and saved for going on after a stop): the stretch ending at each charger, known by
     * its place (the plan on the way may move or drop stops), and the last one to the destination.
     */
    class Legs(val toCharger: List<Pair<Position, Int>>, val toEnd: Int) {
        /** The speed of the stretch ending at [charger] (null: the destination); a charger the plan did not have: the slowest. */
        fun before(charger: Position?): Int = if (charger == null) toEnd
            else toCharger.firstOrNull { GeoMath.metres(it.first, charger) < SAME_M }?.second ?: (toCharger.map { it.second } + toEnd).min()
        /** The speeds of the stretches ending at [stops] (in order) and at the destination. */
        fun of(stops: List<ChargePlanner.Stop>): List<Int> = stops.map { before(it.charger.at) } + toEnd
        fun describe() = (toCharger.map { it.second } + toEnd).joinToString("/") + " km/h"
        companion object {
            fun of(a: Advice, stops: List<ChargePlanner.Stop>): Legs {
                val k = a.along(stops.map { it.atM }, a.endsM.lastOrNull() ?: 0.0).kmh
                return Legs(stops.mapIndexed { i, s -> s.charger.at to k[i] }, k.last())
            }
        }
    }
    private const val SAME_M = 150.0

    /** One speed weighed for the whole trip: the plan with it. */
    class Option(val kmh: Int, val plan: ChargeChain.Result) {
        val totalMinutes get() = plan.tripMinutes
        val stops get() = plan.links.size
    }

    /**
     * The advice for a route: [trackAt] its track with a speed function (null: its own speeds), [plan] the charging plan
     * on a track, [solve] the plan on a track over the given chargers only (the stops kept). Null where it is not worth a
     * word: too little open road, or no plan reaching the destination.
     */
    fun advise(trackAt: (((Double, Position, Double) -> Double)?) -> ChargePlanner.Track, limitFor: () -> ((Position) -> Int?),
               plan: (ChargePlanner.Track) -> ChargeChain.Result,
               solve: (ChargePlanner.Track, List<Charger>) -> ChargeChain.Result,
               /** Navi L-058: the speeds weighed; one only - the driver's own travel speed, planned with as it is */
               speeds: List<Int> = SPEEDS,
               /** Navi L-059: of speeds this close in time at the destination, the slower (the travel style's) */
               tieMin: Double = TIE_MIN): Advice? {
        // a fresh look-up of the limits for each track made (a walker goes along the line once); local, as routes are
        // weighed side by side
        var current: ((Position) -> Int?)? = null
        val limitAt: (Position) -> Int? = { p -> current?.invoke(p) }
        fun fresh() { current = limitFor() }
        val total = trackAt(null).metres.lastOrNull() ?: return null
        // a faster speed counts only where it changes the trip against the slowest (a limit of 120 everywhere: none does)
        fresh()
        val slowest = trackAt(legs(listOf(speeds.first()), listOf(total), limitAt))
        val uniform = speeds.mapNotNull { v ->
            val t = if (v == speeds.first()) slowest else { fresh(); trackAt(legs(listOf(v), listOf(total), limitAt)) }
            if (v != speeds.first() && changedKm(slowest, t) < MIN_OPEN_KM) null
            else plan(t).takeIf { it.shortPercent <= ChargeChain.SHORT_OK }?.let { Option(v, it) }
        }
        if (speeds.size == 1) return uniform.firstOrNull()?.let { o ->
            val ends = o.plan.links.map { it.cand.alongM } + total
            Advice(List(ends.size) { o.kmh }, ends, o.plan, uniform, chosen = true)
        }
        if (uniform.size < 2) return null
        val quickest = uniform.minOf { it.totalMinutes }
        val first = uniform.filter { it.totalMinutes <= quickest + tieMin }.minByOrNull { it.kmh } ?: return null
        // each stretch on its own, the stops kept
        val ends = first.plan.links.map { it.cand.alongM } + total
        val (kmh, best) = perStretch(trackAt, limitFor, { t -> solve(t, first.plan.links.map { it.cand.charger }) }, ends,
            List(ends.size) { first.kmh }, first.plan, speeds = speeds, tieMin = tieMin)
        return Advice(kmh, ends, best, uniform)
    }

    /**
     * Each stretch from stop to stop on its own, the stops kept: one pass over the stretches ending at [endsM] (from
     * [from] on; those before stay), each speed tried with the others held; the quicker by more than the tie, or as quick
     * and slower, kept. [kmh] the speeds to start from, [start] the plan with them (null: worked out here).
     */
    fun perStretch(trackAt: (((Double, Position, Double) -> Double)?) -> ChargePlanner.Track, limitFor: () -> ((Position) -> Int?),
                   solve: (ChargePlanner.Track) -> ChargeChain.Result, endsM: List<Double>, kmh: List<Int>,
                   start: ChargeChain.Result? = null, from: Int = 0, speeds: List<Int> = SPEEDS,
                   tieMin: Double = TIE_MIN): Pair<List<Int>, ChargeChain.Result> {
        var current: ((Position) -> Int?)? = null
        val limitAt: (Position) -> Int? = { p -> current?.invoke(p) }
        fun run(k: List<Int>): ChargeChain.Result { current = limitFor(); return solve(trackAt(legs(k, endsM, limitAt))) }
        val out = kmh.toMutableList()
        var best = start ?: run(out)
        for (k in from until out.size) for (v in speeds) {
            if (v == out[k]) continue
            val trial = out.toMutableList().also { it[k] = v }
            val r = run(trial)
            if (r.shortPercent > ChargeChain.SHORT_OK) continue
            if (r.tripMinutes < best.tripMinutes - tieMin || (r.tripMinutes <= best.tripMinutes + 0.1 && v < out[k])) { out[k] = v; best = r }
        }
        return out to best
    }

    /**
     * On the way, Tesla's way: the next stop's level on arrival at the stretch's speed ([arriveAt] for a speed) below
     * [least] - one step slower, 110 and then 100, as long as that brings it back; null: no need, or none that helps.
     */
    fun stepDown(current: Int, least: Double, arriveAt: (Int) -> Double): Int? {
        if (arriveAt(current) >= least) return null
        for (v in SAFE.filter { it < current }) if (arriveAt(v) >= least) return v
        return SAFE.last().takeIf { it < current }
    }

    /** The share of energy per km at [to] against [from] km/h on the open road, by the car's model. */
    fun energyRatio(from: Int, to: Int, car: EnergyModel.Car): Double =
        (EnergyModel.tripW(to.toDouble(), car) / to) / (EnergyModel.tripW(from.toDouble(), car) / from)

    /** Kilometres where [t]'s speed differs from [own]'s (the open road a speed applies to). */
    private fun changedKm(own: ChargePlanner.Track, t: ChargePlanner.Track): Double {
        if (own.size != t.size || own.size < 2) return 0.0
        var km = 0.0
        for (i in 1 until own.size) {
            val dm = own.metres[i] - own.metres[i - 1]
            val a = own.seconds[i] - own.seconds[i - 1]; val b = t.seconds[i] - t.seconds[i - 1]
            if (dm > 0 && Math.abs(a - b) > 0.02 * a) km += dm / 1000
        }
        return km
    }
}

/**
 * Navi L-058 (29.11.2026: "was ist, wenn ich nicht 150 fahren möchte, sondern nur 130 oder 120? … mit lange auf die
 * Tempoempfehlung drücken seine Reisegeschwindigkeit von Automatik auf ich fahre doch lieber nur 120 heute ändern …
 * 150 ist die effektiv schnellste Empfehlung, aber es geht auch effektiv ökologischer, wenn man langsamer fährt"): the
 * driver's own travel speed on the open road for the journey - the plan, the forecast and the sign go with it;
 * Automatik (null) is the quickest arrival as before. Kept until the car has rested six hours (L-060).
 */
internal object TravelSpeed {
    val CHOICES = listOf(110, 120, 130, 140)

    /**
     * Navi L-059 (29.11.2026: "vor der Routenberechnung sagen, man will die Route effizient gestalten, optimal oder
     * schnell … effizient: 120 maximal … optimal: man hält sich ans Tempolimit, darf aber auch Abschnitte mit 140 fahren
     * … schnell, aber trotzdem pro Streckenabschnitt sagen: hier nicht ganz so schnell, das würde dir auf die Füße
     * fallen"): the travel style - the speeds weighed per stretch and how much quicker a faster one must be.
     */
    enum class Style(val speeds: List<Int>, val tieMin: Double) {
        /** Navi L-061: few, longer stops and a moderate speed where the road allows more - the least energy */
        EFFICIENT(listOf(120), 0.0),
        /** the quickest arrival in all: the speed per stretch weighed (where the road allows), the stops as they come */
        OPTIMAL(ChargeSpeed.SPEEDS, ChargeSpeed.TIE_MIN),
        /** short stops: charged only in the quick part of the curve, rather one stop more */
        FAST(ChargeSpeed.SPEEDS, ChargeSpeed.TIE_MIN);

        /**
         * Navi L-061 (29.11.2026: "bis auf Deutschland gibt es kein anderes Land, wo man schneller als 120, 130 fahren
         * kann. Dieses schnell, effizient und optimal sollte sich auf die Ladepausengestaltung beziehen … optimal: du kommst
         * am schnellsten an, schnell: kürzere Ladestopps, das andere: längere Ladestopps"): the charging rules of the style.
         */
        fun shape(r: ChargePlanner.Rules): ChargePlanner.Rules = when (this) {
            EFFICIENT -> r.copy(stopPenaltyMin = FEWER_STOPS_MIN)
            OPTIMAL -> r
            FAST -> r.copy(chargeUpTo = minOf(r.chargeUpTo, maxOf(SHORT_UP_TO, r.atCharger + 30.0)))
        }
    }
    /** Efficient: each further stop counts this much more than its time (fewer, longer stops). */
    const val FEWER_STOPS_MIN = 15.0
    /** Fast: charged up to this at most (the quick part of the curve). */
    const val SHORT_UP_TO = 65.0

    /** The style the plans go by: the journey's; with one fixed speed chosen, the quickest arrival's rules. */
    fun planStyle(c: android.content.Context, trip: TripRules? = NaviKeep.tripRules.value): Style =
        if (today(c, trip = trip) != null) Style.OPTIMAL else style(c, trip = trip)

    /**
     * Navi L-060 (29.11.2026: "dass er nach Mitternacht auf Automatik zurückspringt … Problem ist, dass ich sehr oft über
     * Mitternacht unterwegs bin … die Unterbrechung der Fahrt sollte 6 Stunden gedauert haben, damit er sagt, für mich
     * ist jetzt ein neuer Tag angegangen"): a choice holds for the journey - until the car has rested [REST_MS] (no
     * guidance for that long, see [touch]); then Schnell again.
     */
    const val REST_MS = 6 * 3600_000L

    private fun prefs(c: android.content.Context) = c.getSharedPreferences("navi_travel_speed", android.content.Context.MODE_PRIVATE)
    private fun alive(c: android.content.Context, nowMs: Long) = prefs(c).getLong("active", 0L).let { it > 0 && nowMs - it <= REST_MS }

    /** The trip goes on (guided, every minute or so): the choice holds on from now. */
    fun touch(c: android.content.Context, nowMs: Long = System.currentTimeMillis()) {
        if (alive(c, nowMs)) prefs(c).edit().putLong("active", nowMs).apply()
    }

    /**
     * The travel style of this journey (OPTIMAL, the quickest arrival, unless another was chosen). Navi L-082: a trip from
     * IDmate brings its own, and its own speed ([trip], the one guided unless given) - the journey's choice stays beside it.
     */
    fun style(c: android.content.Context, nowMs: Long = System.currentTimeMillis(), trip: TripRules? = NaviKeep.tripRules.value): Style =
        trip?.style ?: if (!alive(c, nowMs)) Style.OPTIMAL
        else runCatching { Style.valueOf(prefs(c).getString("style", null) ?: "OPTIMAL") }.getOrDefault(Style.OPTIMAL)

    fun setStyle(c: android.content.Context, s: Style, nowMs: Long = System.currentTimeMillis()) {
        prefs(c).edit().clear().putString("style", s.name).putLong("active", nowMs).apply()
    }

    /** What the plan weighs now: the one speed chosen, else the style's speeds and its tie. */
    fun speeds(c: android.content.Context, trip: TripRules? = NaviKeep.tripRules.value): Pair<List<Int>, Double> =
        today(c, trip = trip)?.let { listOf(it) to 0.0 } ?: style(c, trip = trip).let { it.speeds to it.tieMin }

    /** The travel speed chosen for this journey, null: a style. */
    fun today(c: android.content.Context, nowMs: Long = System.currentTimeMillis(), trip: TripRules? = NaviKeep.tripRules.value): Int? =
        if (trip?.kmh != null || trip?.style != null) trip.kmh else prefs(c).getInt("kmh", 0).takeIf { it > 0 && alive(c, nowMs) }

    fun set(c: android.content.Context, kmh: Int?, nowMs: Long = System.currentTimeMillis()) {
        prefs(c).edit().apply { if (kmh == null) clear() else clear().putInt("kmh", kmh).putLong("active", nowMs) }.apply()
    }

    /** One speed for every stretch of the trip. */
    fun legs(kmh: Int, stops: List<ChargePlanner.Stop>) = ChargeSpeed.Legs(stops.map { it.charger.at to kmh }, kmh)
}
