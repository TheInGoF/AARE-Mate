// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.vehicle

import android.content.Context
import app.idmate.mate.navi.charge.Charger

/**
 * When to warm the battery up before a fast charger (Navi N-019 step 1, E-029; Ingo, 21.11.2026: "Er kennt ja die
 * Batterie Temperatur. Und ich denke vw will am liebsten immer die 25° wobei weniger wahrscheinlich reichen. Wie schnell
 * er heizt bei welchen Wetter muss er auch lernen. Und ja das muss man leider dann selber starten."). The car warms its
 * battery only when its own navigation guides it, so Mate says when to start it by hand: the battery's temperature from
 * IDmate, [TARGET_C] at the charger, the heating rate learned per outside temperature ([Rates]), the start at the arrival
 * minus the time it takes. The driver starts it; Mate only says when and what it costs.
 */
internal object NaviPreheat {
    /** What VW aims at for fast charging. Whether less is enough is to be learned from the charging power later. */
    const val TARGET_C = 25.0
    /** Within this much of the target there is nothing worth warming. */
    const val CLOSE_C = 3.0
    /** Chargers from this power on are fast ones, worth a warm battery. */
    const val FAST_KW = 100
    /**
     * Before anything is learned: degrees per minute, and the heater's power. 0.25 K/min, not 0.8 (22.11.2026: the hint
     * came 6-7 min before the charger - "was bei dem VW leider wahrscheinlich nicht ausreichen wird. Die Temperatur der
     * Batterie hat sich noch nicht um 1 Grad weiter erhöht"): the MEB's heater takes about half an hour for 10 K.
     */
    const val START_RATE_K_MIN = 0.25
    const val HEATER_KW = 5.0
    /** A little more than the warming takes, so the battery is warm on arrival and not only then. */
    const val MARGIN_MIN = 8.0
    /**
     * Rates outside this are no warming by the heater (a reading jumped, the car stood in the sun, it charged). Navi I-065
     * (26.11.2026: "die Zeiten … sehr spät oder fast zu spät"): 3 K/min let one jump of 1.45 K/min through, and with it every
     * hint thought 25 K took 17 min; the MEB's heater does some 0.25-0.5 K/min.
     */
    const val MIN_RATE = 0.08
    const val MAX_RATE = 0.8
    /** Until a band has [TRUST_N] warmings, its rate counts at most this fast: rather a hint too early than too late. */
    const val CAUTIOUS_RATE = 0.5
    const val TRUST_N = 3

    /**
     * The hint: start now, it takes [minutes] and about [kwh] (from [fromC] to [targetC]); [why] the weighing of the targets
     * for the log (Navi L-052), empty without a planned stop to weigh it by.
     */
    class Advice(val minutes: Double, val kwh: Double, val fromC: Double, val targetC: Double = TARGET_C, val why: String = "",
                 /** Navi L-067: the minutes the warming saves at the charger, all told (null where it was not weighed). */
                 val saves: Double? = null)

    // ── Navi L-052: the target by the situation ─────────────────────────────────────────────────────────────────────
    // (27.11.2026: "Lohnt es sich überhaupt, auf 25 Grad zu heizen, oder reichen 18 oder 20 Grad? Das sollte alles dynamisch
    // und so intelligent wie möglich passieren"): each target weighed by the minutes it saves at the charger against the
    // minutes it costs to charge back what the warming took - the battery's level at the charger, how much is charged
    // there, the charger's power and the heating rate learned at this outside temperature all go in.

    /** The targets weighed (°C). */
    val TARGETS = listOf(15.0, 18.0, 20.0, 23.0, 25.0)
    /** A warming saving less than this at the charger is not worth the hint. */
    const val WORTH_MIN = 3.0
    /** While it charges the battery warms by itself (the charge's losses, the car's own heating at the charger), K/min. */
    const val SELF_K_MIN = 0.3

    /**
     * The share of its full DC power the battery takes at [c] °C - the MEB as others measured it (cold it takes far less;
     * 25 °C and up all of it). A first guess: to be learned from the charges themselves (IDmate's power and battery
     * temperature per charge) once they are there.
     */
    fun powerShare(c: Double, t: List<Pair<Double, Double>> = SHARE): Double {
        if (c <= t.first().first) return t.first().second
        if (c >= t.last().first) return t.last().second
        val i = t.indexOfLast { it.first <= c }
        val (x0, y0) = t[i]; val (x1, y1) = t[i + 1]
        return y0 + (y1 - y0) * (c - x0) / (x1 - x0)
    }
    // Navi I-074: at 20 °C the car itself said "volle Ladeleistung verfügbar" (27.11.2026) - full power from there.
    // System E-062, against the car's own charges (03.12.2026): a battery warm from driving took 0.96-1.0 of the curve at
    // 18-24 °C; one charge begun at 14 °C took 0.77-0.82 at 13-17 °C - both as this table says. Below 13 °C nothing is
    // measured yet. That cold charge stayed at 0.85 until the battery read about 30 °C (its cold cells lag the reading),
    // but it warmed by about 1 K/min, not [SELF_K_MIN]: over its first quarter of an hour the two cancel, and the
    // minutes reckoned here fit - to be parted once more cold charges are there.
    private val SHARE = listOf(-5.0 to 0.22, 0.0 to 0.3, 5.0 to 0.42, 10.0 to 0.6, 15.0 to 0.8, FULL_POWER_C to 1.0)

    /**
     * The built-in table with the temperatures [learned] on the car's own charges in their place (Navi L-072): a
     * measured temperature replaces the built-in points within [NEAR_C] of it; colder than a measured temperature the
     * battery takes no more than there (the built-in cold side is only assumed, N-025); from [WARM_C] on all of it.
     */
    fun shareTable(learned: List<Pair<Double, Double>>?): List<Pair<Double, Double>> {
        val own = learned.orEmpty().filter { it.first in -25.0..WARM_C - 1 && it.second in 0.1..1.0 }
        if (own.isEmpty()) return SHARE
        val merged = (SHARE.filter { b -> own.none { Math.abs(it.first - b.first) < NEAR_C } } + own + (WARM_C to 1.0)).sortedBy { it.first }
        val out = ArrayList<Pair<Double, Double>>(merged.size)
        var cap = 1.0
        for ((c, s) in merged.asReversed()) { cap = minOf(cap, s); out += c to cap }
        return out.asReversed()
    }
    private const val NEAR_C = 2.5
    private const val WARM_C = 24.0

    /** Minutes to charge [car] from [fromPct] to [toPct] at a charger of [kw], the battery at [startC] and warming as it charges. */
    fun chargeMinutes(car: EnergyModel.Car, kw: Int, fromPct: Double, toPct: Double, startC: Double): Double {
        var t = 0.0; var c = startC; var pct = fromPct.coerceIn(0.0, 100.0)
        val end = toPct.coerceIn(0.0, 100.0)
        while (pct < end - 1e-9) {
            val part = minOf(1.0, end - pct)
            val dt = EnergyModel.dcMinutes(car, kw, pct, part, powerShare(c, car.shareTable))
            t += dt; c = minOf(c + SELF_K_MIN * dt, 30.0); pct += part
        }
        return t
    }

    /** A target weighed: warming [minutes] for [kwh], and the minutes it [saves] at the charger, all told. */
    class Weighed(val targetC: Double, val minutes: Double, val kwh: Double, val saves: Double)

    /**
     * The targets for a charge from [arrivePct] to [leavePct] at a charger of [kw], the battery at [batteryC] warming at
     * [rate] K/min: each above the battery now (by more than [CLOSE_C]) with what it saves - the charge cold, against the
     * charge warm from the level lowered by the warming's energy (that energy charged back counts in); none that would
     * bring the car below [leastPct] at the charger.
     */
    fun weigh(car: EnergyModel.Car, kw: Int, arrivePct: Double, leavePct: Double, batteryC: Double, rate: Double,
              leastPct: Double): List<Weighed> {
        val cold = chargeMinutes(car, kw, arrivePct, leavePct, batteryC)
        return TARGETS.filter { it > batteryC + CLOSE_C }.mapNotNull { target ->
            val min = (target - batteryC) / rate
            val kwh = min / 60.0 * HEATER_KW
            val arrive = arrivePct - kwh * 1000.0 / car.capacityWh * 100.0
            if (arrive < leastPct) return@mapNotNull null
            Weighed(target, min, kwh, cold - chargeMinutes(car, kw, arrive, leavePct, target))
        }
    }

    /** The best of [weighed]: the most minutes saved, of nearly equals (within a minute) the cooler; null when none is worth it. */
    fun best(weighed: List<Weighed>): Weighed? {
        val top = weighed.maxOfOrNull { it.saves } ?: return null
        if (top < WORTH_MIN) return null
        return weighed.filter { it.saves >= maxOf(WORTH_MIN, top - 1.0) }.minByOrNull { it.targetC }
    }

    /** The stop the warming is for: the levels at the charger and what the driver allows least there. */
    class Stop(val car: EnergyModel.Car, val arrivePct: Double, val leavePct: Double, val leastPct: Double)

    /** Minutes the battery needs from [batteryC] to [TARGET_C] at [rateKMin]; 0 when it is warm enough. */
    fun minutesNeeded(batteryC: Double, rateKMin: Double): Double =
        if (batteryC >= TARGET_C - CLOSE_C) 0.0 else (TARGET_C - batteryC) / rateKMin

    /**
     * The hint for a charger of [chargerKw] reached in [minutesToCharger], the battery at [batteryC] and the air at
     * [outsideC]; null when there is nothing to do yet: no fast charger, the battery warm enough, or still too far.
     */
    fun advice(batteryC: Double?, outsideC: Double?, chargerKw: Int, minutesToCharger: Double, rates: Rates, stop: Stop? = null): Advice? {
        if (batteryC == null || chargerKw < FAST_KW) return null
        val rate = rates.at(outsideC)
        if (stop == null) {
            val need = minutesNeeded(batteryC, rate)
            if (need <= 0.0) return null
            if (minutesToCharger > need + MARGIN_MIN) return null
            return Advice(need, need / 60.0 * HEATER_KW, batteryC)
        }
        // Navi L-052: the target worth most for this charge; started once the time left is what it takes
        val weighed = weigh(stop.car, chargerKw, stop.arrivePct, stop.leavePct, batteryC, rate, stop.leastPct)
        val pick = best(weighed) ?: return null
        if (minutesToCharger > pick.minutes + MARGIN_MIN) return null
        val why = weighed.joinToString { "%.0f °C %+.0f min (%.0f min, %.1f kWh)".format(java.util.Locale.ROOT, it.targetC, it.saves, it.minutes, it.kwh) } +
            "; charging %.0f -> %.0f %%".format(java.util.Locale.ROOT, stop.arrivePct, stop.leavePct)
        return Advice(pick.minutes, pick.kwh, batteryC, pick.targetC, why, pick.saves)
    }

    /**
     * Why [advice] says nothing (or what it says), in a line for the diagnosis log (Navi I-099, 04.12.2026: "der Akku hat
     * jetzt 12 Grad und ich fahre noch 34 Minuten bis zum nächsten Supercharger. Er sagt jetzt aber nicht, dass ich den
     * Akku vortemperieren sollte" - which of the conditions held the hint back could not be seen).
     */
    fun why(batteryC: Double?, outsideC: Double?, chargerKw: Int, minutesToCharger: Double, rates: Rates, stop: Stop? = null): String {
        if (batteryC == null) return "no battery temperature"
        if (chargerKw < FAST_KW) return "the charger has $chargerKw kW, under $FAST_KW"
        val rate = rates.at(outsideC)
        fun f(x: Double) = "%.0f".format(java.util.Locale.ROOT, x)
        val head = "battery ${f(batteryC)} °C, ${f(minutesToCharger)} min to the charger, %.2f K/min".format(java.util.Locale.ROOT, rate)
        if (stop == null) {
            val need = minutesNeeded(batteryC, rate)
            return if (need <= 0.0) "$head: warm enough" else if (minutesToCharger > need + MARGIN_MIN) "$head: start in ${f(minutesToCharger - need - MARGIN_MIN)} min"
                else "$head: hint, ${f(need)} min of warming"
        }
        val all = TARGETS.filter { it > batteryC + CLOSE_C }
        if (all.isEmpty()) return "$head: warm enough"
        val weighed = weigh(stop.car, chargerKw, stop.arrivePct, stop.leavePct, batteryC, rate, stop.leastPct)
        if (weighed.isEmpty()) return "$head: the level is too low for the warming (arriving with ${f(stop.arrivePct)} %, least ${f(stop.leastPct)} %)"
        val pick = best(weighed) ?: return "$head: not worth it, the best target saves %.1f min (under ${f(WORTH_MIN)})".format(java.util.Locale.ROOT, weighed.maxOf { it.saves })
        return if (minutesToCharger > pick.minutes + MARGIN_MIN) "$head: to ${f(pick.targetC)} °C saves ${f(pick.saves)} min - start in ${f(minutesToCharger - pick.minutes - MARGIN_MIN)} min"
            else "$head: hint, to ${f(pick.targetC)} °C saves ${f(pick.saves)} min"
    }

    /** Recent heating rates per outside-temperature band, in K/min. */
    class Rates(private val seen: Map<Int, List<Double>> = emptyMap()) {
        private fun band(c: Double) = Math.floorDiv(Math.floor(c).toInt(), BAND_C) * BAND_C

        fun bandOf(c: Double) = band(c)
        fun bands(): Map<Int, List<Double>> = seen

        data class Estimate(val rate: Double, val count: Int, val interpolated: Boolean = false)

        /** Each band keeps its own outlier resistance and small-sample limit, even when combined with another. */
        private fun estimate(values: List<Double>): Estimate {
            val l = values.sorted()
            val median = (l[(l.size - 1) / 2] + l[l.size / 2]) / 2
            return Estimate(if (l.size < TRUST_N) minOf(median, CAUTIOUS_RATE) else median, l.size)
        }

        /**
         * A missing band between two measured ones used to pick whichever was stored first on a tie.
         * Interpolate their estimates by band distance. Outside the measured range use the closest
         * observation, without extrapolating beyond it.
         */
        fun estimate(outsideC: Double?): Estimate {
            if (seen.isEmpty()) return Estimate(START_RATE_K_MIN, 0)
            if (outsideC == null || !outsideC.isFinite()) return estimate(seen.values.flatten())
            val b = band(outsideC)
            seen[b]?.let { return estimate(it) }
            val lower = seen.keys.filter { it < b }.maxOrNull()
            val upper = seen.keys.filter { it > b }.minOrNull()
            if (lower == null || upper == null) return estimate(seen.getValue(lower ?: upper!!))
            val cold = estimate(seen.getValue(lower))
            val warm = estimate(seen.getValue(upper))
            val weight = (b.toDouble() - lower) / (upper.toDouble() - lower)
            return Estimate(cold.rate + weight * (warm.rate - cold.rate), cold.count + warm.count, interpolated = true)
        }

        fun at(outsideC: Double?): Double = estimate(outsideC).rate

        /** What the rate at [outsideC] rests on, for the log. */
        fun said(outsideC: Double?): String {
            val e = estimate(outsideC)
            val n = e.count
            val basis = when {
                n == 0 -> "start value"
                e.interpolated -> "$n warmings, interpolated"
                n < TRUST_N -> "$n warming(s) seen, held back"
                else -> "$n warmings seen"
            }
            return "%.2f K/min (%s)".format(java.util.Locale.ROOT, e.rate, basis)
        }

        /** A warming of [kPerMin] seen at [outsideC]: kept, unless it is no warming. */
        fun learn(outsideC: Double, kPerMin: Double): Rates {
            if (!outsideC.isFinite() || kPerMin !in MIN_RATE..MAX_RATE) return this
            val b = band(outsideC)
            return Rates(seen + (b to ((seen[b] ?: emptyList()) + kPerMin).takeLast(KEEP)))
        }

        /** System L-119: the warmings seen in all, for the vehicle page. */
        fun learnedCount(): Int = seen.values.sumOf { it.size }

        fun encode(): String = seen.entries.joinToString(";") { (b, l) -> "$b:" + l.joinToString(",") { "%.2f".format(java.util.Locale.ROOT, it) } }

        override fun toString() = if (seen.isEmpty()) "start value %.1f K/min".format(java.util.Locale.ROOT, START_RATE_K_MIN)
            else seen.entries.sortedBy { it.key }.joinToString { (b, l) -> "%d..%d °C %.2f K/min (%d)".format(java.util.Locale.ROOT, b, b + BAND_C, estimate(l).rate, l.size) }

        companion object {
            const val BAND_C = 5
            const val KEEP = 10
            // Keep good measurements if one value or band in an older backup is malformed.
            fun decode(s: String?): Rates {
                val bands = mutableMapOf<Int, List<Double>>()
                for (part in s.orEmpty().split(';')) {
                    val b = part.substringBefore(':').toIntOrNull() ?: continue
                    if (b % BAND_C != 0) continue
                    val values = part.substringAfter(':', "").split(',').mapNotNull { it.toDoubleOrNull() }
                        .filter { it in MIN_RATE..MAX_RATE }
                    if (values.isNotEmpty()) bands[b] = (bands[b].orEmpty() + values).takeLast(KEEP)
                }
                return Rates(bands)
            }

            private fun prefs(c: Context) = c.getSharedPreferences("battery_warm", Context.MODE_PRIVATE)
            fun of(c: Context): Rates = decode(prefs(c).getString("rates", null))
            fun save(c: Context, r: Rates) { prefs(c).edit().putString("rates", r.encode()).apply() }
        }
    }

    // ── Navi L-053: the heating seen ─────────────────────────────────────────────────────────────────────────────────
    // (27.11.2026: "Wenn er erkennt, dass ich die Batterieheizung angemacht habe … sagt: Batterie wird geheizt, und trotzdem
    // noch die Temperatur und Zeit anzeigt, die bis zum Ladestopp zu erwarten sind … die kWh sollten gleich bleiben")

    /**
     * Sees a heating start: the battery [RISE_SEEN_C] warmer than [SEEN_WINDOW_MIN] minutes ago at most, on one source, not
     * charging. Quicker than [Watch], which wants 2 K for a rate to learn: the hint is to turn into "wird geheizt" soon.
     */
    class Seen {
        var fromC = Double.NaN; private set
        var sinceMs = 0L; private set
        private var source: String? = null
        private val readings = ArrayDeque<Pair<Long, Double>>()
        /** The smallest step between two readings seen: what one reading may be off (whole degrees: 1). */
        private var step = 1.0

        fun reset() { fromC = Double.NaN; sinceMs = 0L; source = null; readings.clear() }

        /**
         * A reading; true when it shows the battery being heated (from [fromC] at [sinceMs]). Navi I-074 (27.11.2026: "Er
         * erkennt eine Batterieheizung, obwohl sie gar nicht aktiviert ist … nur wenn er wirklich einen signifikanten
         * Anstieg erkennt, aber nicht einfach nur, weil die Batterie warm ist, kurz vorm Lader"): a degree in 20 minutes was
         * enough - the drive itself warms the battery so on the motorway. Now [RISE_SEEN_C] up at [SEEN_RATE_K_MIN] at
         * least within [SEEN_WINDOW_MIN] minutes, counted from the earliest of the coolest readings there less one step of
         * the readings (whole degrees read do not make a quick rise of a slow one), and only below [FULL_POWER_C] - warmer the car does not heat for
         * a charge ("keine Batterieheizung nötig, volle Ladeleistung verfügbar").
         */
        fun reading(c: Double, atMs: Long, src: String?): Boolean {
            if (src != source) { readings.clear(); source = src }
            readings.lastOrNull()?.let { (_, prev) -> val d = Math.abs(c - prev); if (d > 0.01) step = minOf(step, d) }
            readings.addLast(atMs to c)
            while (readings.first().first < atMs - SEEN_WINDOW_MIN * 60_000L) readings.removeFirst()
            val low = readings.minOf { it.second }
            val (t0, c0) = readings.first { it.second == low }
            val min = (atMs - t0) / 60_000.0
            // the rate as low as the readings allow: one step of them taken off (19 read may be 19.9)
            val heats = c0 < FULL_POWER_C && c - c0 >= RISE_SEEN_C && min > 0 && (c - c0 - step) / min >= SEEN_RATE_K_MIN
            if (heats) { fromC = c0; sinceMs = t0 }
            return heats
        }
    }
    const val RISE_SEEN_C = 2.0
    const val SEEN_RATE_K_MIN = 0.2
    const val SEEN_WINDOW_MIN = 15
    /** From here the car charges at full power and does not heat for a charge (the car's own words, 27.11.2026, at 20 °C). */
    const val FULL_POWER_C = 20.0

    /**
     * Navi I-074: a heating seen that does not go on - after [RATE_SEEN_MIN] minutes less than half [SEEN_RATE_K_MIN] since
     * its start, or the battery cooler than at the start - was none (or is over): no more "wird geheizt".
     */
    fun stillHeating(h: Heating, nowC: Double, nowMs: Long): Boolean {
        val min = (nowMs - h.sinceMs) / 60_000.0
        if (nowC < h.fromC) return false
        return min < RATE_SEEN_MIN || (nowC - h.fromC) / min >= SEEN_RATE_K_MIN / 2
    }

    /**
     * A heating going on for [charger]'s stop: begun at [fromC] at [sinceMs], [kwh] the whole heating as said first (it
     * stays, the heating is one), [targetC] what the hint aimed at.
     */
    class Heating(val charger: Charger, val fromC: Double, val sinceMs: Long, val kwh: Double, val targetC: Double)

    /** What the display shows while it heats: the battery now, about at the charger, minutes to the charger, the whole kWh. */
    class HeatingNow(val nowC: Double, val atChargerC: Double, val minutes: Double, val kwh: Double)

    /**
     * The battery at the charger, heated on from [nowC] for [minutesToCharger] at the rate seen since the start (from [h]'s
     * [Heating.fromC] at its time, once it is [RATE_SEEN_MIN] minutes old) or else [learned]; no warmer than [TARGET_C]
     * (the car stops there).
     */
    fun heatingNow(h: Heating, nowC: Double, nowMs: Long, minutesToCharger: Double, learned: Double): HeatingNow {
        val min = (nowMs - h.sinceMs) / 60_000.0
        val seen = if (min >= RATE_SEEN_MIN) ((nowC - h.fromC) / min).coerceIn(MIN_RATE, MAX_RATE) else learned
        return HeatingNow(nowC, minOf(TARGET_C, nowC + seen * minutesToCharger).coerceAtLeast(nowC), minutesToCharger, h.kwh)
    }
    const val RATE_SEEN_MIN = 8.0

    /** The whole heating's energy when it was not hinted at: from [fromC] to [toC] at [rate]. */
    fun heatingKwh(fromC: Double, toC: Double, rate: Double) = maxOf(0.0, toC - fromC) / rate / 60.0 * HEATER_KW

    /**
     * Learns the heating rate from the battery's readings: a rise of at least [RISE_C] within [WINDOW_MIN] minutes is a
     * warming (the driver started it, or the car does on its own), its rate goes to [Rates]. Readings come every few
     * minutes from IDmate; a reading that falls starts a new watch.
     */
    class Watch {
        private var startC = Double.NaN; private var startMs = 0L; private var lastC = Double.NaN
        private var lastMs = 0L; private var lastSource: String? = null

        /** System L-128: the rise the last rate was read from (a bare rate tells nothing of how it came about). */
        class Rise(val fromC: Double, val toC: Double, val minutes: Double)
        var last: Rise? = null
            private set

        /** Nothing seen so far counts (the car charged meanwhile). */
        fun reset() { startC = Double.NaN; lastC = Double.NaN; startMs = 0L; lastMs = 0L; lastSource = null }

        /**
         * A reading of [batteryC] at [atMs] from [source] ("stick", "backend" …); the rate in K/min when a warming has just
         * been seen, else null. A gap of more than [GAP_MIN] or another source starts anew (I-065: an old server value
         * followed by the stick's looked like a fast warming).
         */
        fun reading(batteryC: Double, atMs: Long, source: String? = null): Double? {
            val jump = lastMs > 0 && (atMs - lastMs > GAP_MIN * 60_000 || source != lastSource)
            if (lastC.isNaN() || jump || batteryC < lastC - 0.5 || atMs - startMs > WINDOW_MIN * 60_000) { startC = batteryC; startMs = atMs }
            lastC = batteryC; lastMs = atMs; lastSource = source
            val min = (atMs - startMs) / 60_000.0
            if (min < MIN_SPAN_MIN || batteryC - startC < RISE_C) return null
            val rate = (batteryC - startC) / min
            last = Rise(startC, batteryC, min)
            startC = batteryC; startMs = atMs
            return rate
        }

        companion object {
            // a slow heater as the MEB's: 2 °C within 40 min count (readings come from the stick every few seconds now)
            const val RISE_C = 2.0
            const val WINDOW_MIN = 40
            const val MIN_SPAN_MIN = 5.0
            /** Readings further apart than this are no watch of one warming. */
            const val GAP_MIN = 6
        }
    }
}
