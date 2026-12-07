// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.vehicle.ChargeBuffer
import app.idmate.mate.navi.vehicle.EnergyModel
import org.maplibre.spatialk.geojson.Position

/**
 * The charging plan kept up to date while driving (Navi L-029 step F, N-016: "Während der Fahrt alle paar Kilometer lokal
 * neu rechnen mit dem echten Ladestand (rollende Planung): liegt der Stand über dem Plan, wandert der nächste Stopp weiter
 * nach vorn ..., darunter nach hinten - nur bei einer Änderung ein Server-Aufruf"). Every [CHECK_M] the chain is worked out
 * on the device from where the car is, with the level it really has and with what it really took against the model so
 * far ([scale]). The stops change only when it is worth it - no flapping: the plan as it is no longer keeps the least
 * levels (at once), or another chain saves at least [SAVE_MIN] minutes, found at two checks in a row, and not within
 * [CALM_M] of the last change. Only then the caller asks the map server for the route over the new stops.
 *
 * It also notes for [ChargeBuffer] what the model missed on each stretch driven between charging (step D).
 *
 * [check] and [retrack] run off the main thread while the screen reads [levelAt], [spreadAt] and [alongM]: the changing
 * state is kept under the object's lock, and [track] is read once per look (it may be swapped meanwhile).
 */
internal class ChargeRolling(track: ChargePlanner.Track, private val car: EnergyModel.Car,
                             rules: ChargePlanner.Rules, private val near: (Position, Double, Int) -> List<Charger>,
                             startSoc: Double, chain: List<Charger>, private val own: List<Charger> = emptyList(),
                             /** The hit list's miss per 100 km of earlier drives (ChargeBuffer.missPer100), null: none yet. */
                             private val learnedMissPer100: Double? = null,
                             /** Navi L-077 (e): what the car took against the model earlier on this trip ([learned] of the plan before). */
                             earlier: Learned? = null,
                             /** Navi L-077: where along [track] the car is as the plan starts (a route partly driven already). */
                             startM: Double = 0.0,
                             /** System L-128: the same stretch with what stands behind the figure, for the model data. Read by no decision. */
                             private val detail: ((Stretch) -> Unit)? = null,
                             /** A stretch driven: percent the car used more than the model said, and its km (for the hit list). */
                             private val stretch: (Double, Double) -> Unit = { _, _ -> }) {
    /**
     * A stretch driven between two charges (System L-128): the level at its start and end, what the car took and what
     * the model said for it (both in percent of the battery), how much of the model's figure came from the pace driven
     * against the pace planned ([pacePercent], Navi I-071), the factor the drive stood at ([scale]: the car takes this
     * much of the model) and whether it ended in a charge (else: the arrival).
     */
    class Stretch(val km: Double, val fromPercent: Double, val toPercent: Double, val takenPercent: Double, val modelPercent: Double,
                  val pacePercent: Double, val scale: Double, val charged: Boolean)

    enum class Kind {
        /** The plan holds. */
        KEEP,
        /** The stops change ([Decision.chain]): the route over them is to be planned. */
        MOVE,
        /** No chain keeps the least levels any more, not even with other stops. */
        LOW
    }

    /**
     * What a check found; [why] in words for the log (level now against the plan, old and new stop). Navi L-077: [asIs] the
     * plan over the stops as they are (the figures the driver is asked with), [saves] the minutes another chain saves.
     */
    class Decision(val kind: Kind, val chain: List<Charger>, val result: ChargeChain.Result?, val why: String, val urgent: Boolean = false,
                   val asIs: ChargeChain.Result? = null, val saves: Double = 0.0,
                   /** [Kind.MOVE]: the stops as the check found them, put back by [undo]. */
                   val was: List<Charger>? = null)

    /**
     * Navi L-077 (e): what the car took against the model on this trip so far - the percent it took, the percent the model
     * said for it and the km - for a new plan of the same trip and for the trip kept over a restart of Mate (the drive of
     * 06.12.2026: after updates on the way the factor of x1.26 was partly lost, the forecasts were off).
     */
    class Learned(val takenPercent: Double, val modelPercent: Double, val km: Double)

    @Volatile private var track: ChargePlanner.Track = track

    /**
     * The least levels and the rest the plan keeps to; set anew while driving (Navi L-077 c: the destination's least level
     * of a plan done on the way) - without the object's lock, a check under way goes on with the rules it began with.
     */
    @Volatile var rules: ChargePlanner.Rules = rules

    /** The stops still ahead, in order. */
    @Volatile var chain: List<Charger> = chain; private set
    /** How many times the stops changed (each one request to the map server). */
    var moves = 0; private set

    // what [scale], [levelAt] and [spreadAt] read is guarded by this lock alone, not by the object: the screen reads them on
    // the main thread while a [check] plans for a long time under the object's lock (a stall of the map otherwise)
    private val scaleLock = Any()
    // the stretch since the start or the last charging: level, and the model's percent used before the present track
    private var refSoc = startSoc
    private var refM = startM
    // what the car took and what the model said on the stretches before the last charging (the car stays the car) - from
    // the plan before on this trip too (Navi L-077)
    private var takenEarlier = earlier?.takenPercent ?: 0.0
    private var modelEarlier = earlier?.modelPercent?.coerceAtLeast(0.0) ?: 0.0
    private var kmEarlier = earlier?.km?.coerceAtLeast(0.0) ?: 0.0
    // Navi I-071 (27.11.2026: "nicht einfach über die aktuelle Fahrweise angepasst werden, sondern anhand der
    // Straßenverhältnisse"): what the model says the stretches driven took at the speed they were really driven at, against
    // what it said at the planned speed - the speed is the driver's choice, not the car's error; kept out of [scale]
    private var paceSinceRef = 0.0
    private var paceM = -1.0; private var paceMs = 0L
    // chargers given up as the next stop: going back to one takes [BACK_MIN]
    private val left = HashSet<Charger>()
    // chargers whose way led far round the route (Navi I-067): not offered again on this trip
    private val refused = HashSet<Charger>()

    /** The way over [chargers] went far round the route: none of them is taken again on this trip (Navi I-067). */
    @Synchronized fun refuse(chargers: Collection<Charger>) { refused += chargers }
    private var usedBefore = 0.0; private var kmBefore = 0.0
    // what the plan said at this place: the level it was made with and the model's use since
    private var planSoc = startSoc; private var planM = startM; private var planUsedBefore = 0.0
    // the level and the place of the last look: written under [scaleLock] together with [refSoc] and [refM], so that
    // [learned] never sees the level after a charging with the stretch before it (Navi L-077)
    private var lastSoc = startSoc
    private var lastM = startM
    private var lastCheckM = -1e9
    private var lastMoveM = -1e9
    private var proposal: Charger? = null
    // what the last move changed besides the stops, for [undo]: the stop it gave up, and what the plan said before it
    private var undoLeft: Charger? = null
    private var undoPlan: DoubleArray? = null

    /** The model's percent used on the present track from [fromM] to [toM]. */
    private fun used(fromM: Double, toM: Double): Double { val t = track; return (whAt(t, toM) - whAt(t, fromM)) / car.capacityWh * 100.0 }

    private fun whAt(t: ChargePlanner.Track, m: Double): Double = along(t, t.wh, m)

    /** Seconds the plan's model takes from [fromM] to [toM] along the present track (minutes to a charger). */
    fun secondsBetween(fromM: Double, toM: Double): Double { val t = track; return secAt(t, toM) - secAt(t, fromM) }

    private fun secAt(t: ChargePlanner.Track, m: Double): Double = along(t, t.seconds, m)

    /** [ys] of the track's points at [m] along it, in a straight line between the points either side. */
    private fun along(t: ChargePlanner.Track, ys: DoubleArray, m: Double): Double {
        val i = indexAt(t, m)
        if (i <= 0) return ys[0]
        val a = t.metres[i - 1]; val b = t.metres[i]
        val k = if (b > a) ((m - a) / (b - a)).coerceIn(0.0, 1.0) else 1.0
        return ys[i - 1] + (ys[i] - ys[i - 1]) * k
    }

    private fun indexAt(m: Double): Int = indexAt(track, m)

    private fun indexAt(t: ChargePlanner.Track, m: Double): Int {
        var lo = 0; var hi = t.size - 1
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (t.metres[mid] < m) lo = mid + 1 else hi = mid }
        return lo
    }

    /**
     * What the car really took against the model since [refSoc]: above 1 it takes more. Trusted the more the further it
     * has gone - quicker when it takes more (to be safe), slower when it takes less.
     */
    fun scale(drivenM: Double, soc: Double): Double = synchronized(scaleLock) {
        val model = modelEarlier + usedBefore + used(refM, drivenM) + paceSinceRef
        val km = kmEarlier + kmBefore + (drivenM - refM) / 1000
        if (model < MIN_USED) return@synchronized 1.0
        val seen = ((takenEarlier + refSoc - soc) / model).coerceIn(LOW_SCALE, HIGH_SCALE)
        val trust = if (seen >= 1) minOf(1.0, km / TRUST_UP_KM) else minOf(1.0, km / TRUST_DOWN_KM)
        1 + (seen - 1) * trust
    }

    /** The route changed (the stops moved, a new route from here): the plan goes on on [newTrack] from its start. */
    @Synchronized fun retrack(newTrack: ChargePlanner.Track, drivenM: Double, newChain: List<Charger> = chain) {
        planUsedBefore += used(planM, drivenM); planM = 0.0
        paceM = -1.0
        // the new track and the start of its stretch together, so a reader never sees one without the other
        synchronized(scaleLock) { usedBefore += used(refM, drivenM); kmBefore += (drivenM - refM) / 1000; refM = 0.0; lastM = 0.0; track = newTrack }
        // the last change where it lies on the new track (it starts where the car is): the calm after it holds on
        chain = newChain; lastCheckM = -1e9; lastMoveM -= drivenM
    }

    /**
     * Navi L-077 (e): what the car took against the model on this trip up to the last look ([Learned]); never less than
     * nothing of the model or the km (kept with the trip, a wrong figure would last).
     */
    fun learned(): Learned = synchronized(scaleLock) {
        val m = lastM
        Learned(takenEarlier + refSoc - lastSoc, (modelEarlier + usedBefore + used(refM, m) + paceSinceRef).coerceAtLeast(0.0),
            (kmEarlier + kmBefore + (m - refM) / 1000).coerceAtLeast(0.0))
    }

    /**
     * The level at [toM] along the present track, from [soc] at [drivenM] (19.11.2026: the tile above the speed counted
     * with a model of its own - no weather, heights or temperature, nothing learned from the drive - and drifted from
     * the plan: "Wenn die Route sagt, okay, er braucht noch 36% und ich habe 40, dann komme ich mit 4 an"). The plan's
     * model along the way, times what the car really took so far ([scale]).
     */
    fun levelAt(drivenM: Double, soc: Double, toM: Double): Double = synchronized(scaleLock) { soc - used(drivenM, toM) * scale(drivenM, soc) }

    /**
     * How sure [levelAt] is, as ± percent (N-019 step 1, E-029: "Anzeige ‚Ankunft 11 % ± 2' mit schrumpfendem ±"): the
     * car's whole-percent reading ([READING]) and the model's error on what is still to go - [REL_START] of it at the
     * start, down to [REL_LEARNED] once the drive has shown how the car takes it (the same trust as [scale]). Shrinks as
     * the way ahead gets shorter and the drive longer.
     */
    fun spreadAt(drivenM: Double, soc: Double, toM: Double): Double = synchronized(scaleLock) {
        val ahead = maxOf(0.0, used(drivenM, toM) * scale(drivenM, soc))
        val km = kmEarlier + kmBefore + (drivenM - refM) / 1000
        val trust = minOf(1.0, km / TRUST_DOWN_KM)
        // before the drive has taught anything: what earlier drives missed per 100 km (the hit list, E-030), else [REL_START]
        val kmAhead = maxOf(0.0, toM - drivenM) / 1000
        val atStart = learnedMissPer100?.let { it * kmAhead / 100.0 } ?: (ahead * REL_START)
        val err = atStart + (ahead * REL_LEARNED - atStart) * trust
        Math.sqrt(READING * READING + err * err)
    }

    /** The present track's length in metres. */
    val endM: Double get() = track.metres.last()

    /** The model's percent used from [fromM] to [toM] along the present track (a test drive's level is made of it). */
    fun modelUsed(fromM: Double, toM: Double) = used(fromM, toM)

    /**
     * The route over the new stops could not be had, or the driver is asked first (Navi L-077): the stops of before stay
     * ([MOVE] undone, no further change for a while) - the stop it gave up is not given up, the plan's levels as before.
     */
    @Synchronized fun undo(old: List<Charger>) {
        chain = old; moves--
        undoLeft?.let { left -= it }; undoLeft = null
        undoPlan?.let { (s, m, u) -> planSoc = s; planM = m; planUsedBefore = u }; undoPlan = null
        lastCurrent = lastAsIs
    }

    /**
     * The move [d] undone, as the screen does with each one (Navi L-077: asked about, never taken by itself) - unless the
     * stops changed since the check (I-189: the driver's "Alternative vorschlagen" taken while the check was planning;
     * the stops of before came back in the plan while the route went over the new ones).
     */
    @Synchronized fun undo(d: Decision) {
        val was = d.was ?: return
        if (d.kind == Kind.MOVE && chain === d.chain) undo(was)
    }

    /**
     * Navi L-077: a move asked about and taken by the driver later on (the route over its stops is in, [retrack] put them
     * in [chain]): counted, the stop of [old] it gives up counts as left, and the plan starts here - its level [soc] at
     * [drivenM] along the present track (0 right after [retrack]), the calm after a change from here on.
     */
    @Synchronized fun taken(old: List<Charger>, soc: Double, drivenM: Double) {
        moves++
        old.firstOrNull()?.let { if (it !in chain) left += it }
        planSoc = soc; planM = drivenM; planUsedBefore = 0.0
        lastMoveM = drivenM; proposal = null
    }

    /** Arrived: the last stretch for [ChargeBuffer] (under [scaleLock] alone: no wait for a check still planning). */
    fun arrived(drivenM: Double, soc: Double) = noteStretch(drivenM, soc, charged = false)

    private fun noteStretch(drivenM: Double, soc: Double, charged: Boolean) {
        val (taken, model, km) = synchronized(scaleLock) {
            Triple(refSoc - soc, usedBefore + used(refM, drivenM) + paceSinceRef, kmBefore + (drivenM - refM) / 1000) }
        stretch(taken - model, km)
        // System L-128: the same with what stands behind it; whatever the receiver does, the drive goes on
        detail?.let { d -> runCatching {
            val (from, pace) = synchronized(scaleLock) { refSoc to paceSinceRef }
            d(Stretch(km, from, soc, taken, model, pace, scale(drivenM, soc), charged))
        } }
    }

    /**
     * The same route with a better track (its limits or works came in, Navi I-071): the metres are the same, only what the
     * model expects ahead changes.
     */
    fun replaceTrack(newTrack: ChargePlanner.Track) { synchronized(scaleLock) { track = newTrack } }

    /**
     * I-071: the stretch from the last pace mark to [drivenM], driven in the time since [atMs] - what the model would have
     * said at that speed against what it said at the planned one, added to the model (so [scale] keeps only its own error).
     */
    private fun pace(drivenM: Double, atMs: Long) {
        val fromM = paceM; val fromMs = paceMs
        paceM = drivenM; paceMs = atMs
        if (fromM < 0 || drivenM - fromM < PACE_MIN_M || atMs <= fromMs) return
        val realKmh = (drivenM - fromM) / ((atMs - fromMs) / 1000.0) * 3.6
        val planS = secondsBetween(fromM, drivenM)
        if (planS <= 0 || realKmh !in PACE_KMH) return
        val planKmh = (drivenM - fromM) / planS * 3.6
        if (planKmh !in PACE_KMH) return
        val ratio = (EnergyModel.tripW(realKmh, car) / realKmh) / (EnergyModel.tripW(planKmh, car) / planKmh)
        synchronized(scaleLock) { paceSinceRef += used(fromM, drivenM) * (ratio - 1) }
    }

    /**
     * The check at [drivenM] along the track with the car's [soc]; null between checks ([force]: now). A level that rose
     * since the last one is a charging: the stretch before it is noted and a new one starts.
     */
    @Synchronized fun check(drivenM: Double, soc: Double, force: Boolean = false, atMs: Long? = null): Decision? {
        if (atMs != null) pace(drivenM, atMs)
        if (soc > lastSoc + CHARGED_PERCENT) {
            noteStretch(drivenM, lastSoc, charged = true)
            synchronized(scaleLock) {
                takenEarlier += refSoc - lastSoc; modelEarlier += usedBefore + used(refM, drivenM) + paceSinceRef; kmEarlier += kmBefore + (drivenM - refM) / 1000
                refSoc = soc; refM = drivenM; usedBefore = 0.0; kmBefore = 0.0; paceSinceRef = 0.0
                lastSoc = soc; lastM = drivenM
            }
            planSoc = soc; planM = drivenM; planUsedBefore = 0.0
        }
        synchronized(scaleLock) { lastSoc = soc; lastM = drivenM }
        if (!force && drivenM - lastCheckM < CHECK_M) return null
        lastCheckM = drivenM
        val from = indexAt(drivenM)
        chain = chain.filter { c -> alongM(c) > drivenM + PASSED_M }
        val ownAhead = own.filter { c -> alongM(c) > drivenM + PASSED_M }
        val scale = scale(drivenM, soc)
        // the plan as it is (its stops, each may be left out) and the best of all from here
        val current = onChain(chain, ownAhead, from, soc, scale, rules)
        val best = ChargeChain.plan(track, car, soc, { p, r, kw -> near(p, r, kw).filter { it !in refused } }, rules, from, scale, ownAhead, keep = chain)
        val bestChain = best.links.map { it.cand.charger }.filter { it !in own }
        val expected = planSoc - planUsedBefore - used(planM, drivenM)
        val why = "level %.0f %% instead of the plan's %.0f %%, the car takes x%.2f of the model".format(java.util.Locale.ROOT, soc, expected, scale)
        lastCurrent = current; lastAsIs = current
        // only the next stop decides: the later ones are looked at again on the way, with more known by then
        if (bestChain.firstOrNull() == chain.firstOrNull()) { proposal = null; return Decision(Kind.KEEP, chain, current, why, asIs = current) }
        // the next stop (or the destination) out of reach with its least level: at once; else only when worth it
        // (the buffer is there for the error of the model: half of it may go before the stop has to change at once)
        val urgent = firstShort(current, drivenM) > firstBuffer(current, drivenM) / 2
        if (firstShort(best, drivenM) > ChargeChain.SHORT_OK && best.shortPercent >= current.shortPercent - ChargeChain.SHORT_OK) {
            proposal = null
            return Decision(if (urgent) Kind.LOW else Kind.KEEP, chain, current, why, urgent, asIs = current)
        }
        val saves = current.cost - best.cost
        if (!urgent) {
            // a later stop short of its level is looked at once it is the next one (else the stop flaps: 18 % more use
            // made the stop after next fall short, the next one moved for it, and back once that had passed)
            val back = bestChain.firstOrNull()?.let { it in left } == true
            if (saves < (if (back) BACK_MIN else SAVE_MIN) || drivenM - lastMoveM < CALM_M || current.shortPercent > ChargeChain.SHORT_OK) {
                proposal = null; return Decision(Kind.KEEP, chain, current, why, asIs = current) }
            // the other chain must hold with [HOLD] % more than the least levels (it is not taken to be left again soon)
            val held = onChain(bestChain, ownAhead, from, soc, scale, rules.copy(buffer = { km -> rules.buffer(km) + HOLD }))
            if (held.shortPercent > ChargeChain.SHORT_OK) { proposal = null; return Decision(Kind.KEEP, chain, current, why, asIs = current) }
            // and the next check must find the same next stop
            if (proposal != bestChain.firstOrNull()) {
                proposal = bestChain.firstOrNull()
                return Decision(Kind.KEEP, chain, current, why + "; another chain saves %.0f min, waiting for the next check".format(java.util.Locale.ROOT, saves), asIs = current)
            }
        }
        val old = chain
        undoLeft = old.firstOrNull()?.takeIf { it !in bestChain && left.add(it) }
        undoPlan = doubleArrayOf(planSoc, planM, planUsedBefore)
        chain = bestChain; proposal = null; lastMoveM = drivenM; moves++
        planSoc = soc; planM = drivenM; planUsedBefore = 0.0
        lastCurrent = best
        return Decision(Kind.MOVE, bestChain, best, "$why; " + (if (urgent) (if (current.links.isEmpty()) "without a stop the destination falls short by %.1f %%" else "the next stop falls short by %.1f %%").format(java.util.Locale.ROOT, firstShort(current, drivenM))
            else "saves %.0f min".format(java.util.Locale.ROOT, saves)) +
            "; stops ${old.joinToString { name(it) }.ifEmpty { "none" }} -> ${bestChain.joinToString { name(it) }.ifEmpty { "none" }}", urgent,
            asIs = current, saves = saves, was = old)
    }

    /** The plan over [stops] (and the driver's [ownAhead]) from track index [from]: each stop may be left out. */
    private fun onChain(stops: List<Charger>, ownAhead: List<Charger>, from: Int, soc: Double, scale: Double, r: ChargePlanner.Rules) =
        ChargeChain.solve(track, ChargeCorridor.candidates(track, { _, _, _ -> emptyList() }, r, from, ownAhead, stops), car, soc, r, from, scale)

    /** How much [res] falls short of the least level (with its buffer) at its first stop, or at the destination without one. */
    private fun firstShort(res: ChargeChain.Result, drivenM: Double): Double {
        val l = res.links.firstOrNull()
        return if (l != null) (if (l.cand.mandatory) 0.0 else rules.atCharger + rules.buffer((l.cand.alongM - drivenM) / 1000) - l.arrive)
        else rules.atDestination + rules.buffer((track.metres.last() - drivenM) / 1000) - res.arrivePercent
    }

    /** The buffer at the first stop of [res] (or the destination). */
    private fun firstBuffer(res: ChargeChain.Result, drivenM: Double): Double =
        rules.buffer(((res.links.firstOrNull()?.cand?.alongM ?: track.metres.last()) - drivenM) / 1000)

    /** The plan of the last check (the levels to charge to at the stops ahead, for the card at the charger). */
    var lastCurrent: ChargeChain.Result? = null; private set
    /** Navi I-110: the plan over the stops as they were at the last check, before any move (what a move undone leaves). */
    var lastAsIs: ChargeChain.Result? = null; private set

    /**
     * What to charge to at [c] standing there at [drivenM] with [soc] (the card at the charger): the plan from here over
     * the stops ahead, this one first, [HOLD] % above the least levels.
     */
    @Synchronized fun leaveAt(c: Charger, drivenM: Double, soc: Double): Double {
        val from = indexAt(drivenM)
        // with [HOLD] % on top: a little more charged now, so that a little more use on the way changes no stop
        val held = rules.copy(buffer = { km -> rules.buffer(km) + HOLD })
        val res = ChargeChain.solve(track, ChargeCorridor.candidates(track, { _, _, _ -> emptyList() }, held, from,
            listOf(c) + own.filter { alongM(it) > drivenM + PASSED_M }, chain.filter { it !== c && alongM(it) > drivenM + PASSED_M }),
            car, soc, held, from, scale(drivenM, soc))
        return res.links.firstOrNull { it.cand.charger === c }?.leave ?: soc
    }

    private fun name(c: Charger) = "%s %d kW at %.0f km".format(java.util.Locale.ROOT, c.network ?: "other", c.kw, alongM(c) / 1000)

    /** Where [c] lies along the present track. */
    fun alongM(c: Charger): Double {
        val t = track
        var best = 0; var bd = Double.MAX_VALUE
        for (i in 0 until t.size) { val d = GeoMath.metres(t.points[i], c.at); if (d < bd) { bd = d; best = i } }
        return t.metres[best]
    }

    companion object {
        const val CHECK_M = 5_000.0
        const val SAVE_MIN = 5.0
        const val CALM_M = 20_000.0
        /** Minutes another chain must save to go back to a stop given up before. */
        const val BACK_MIN = 15.0
        /** A level this much higher than at the last check: the car charged. */
        const val CHARGED_PERCENT = 3.0
        private const val PASSED_M = 500.0
        /** Percent more than the least levels another chain must keep before it is taken. */
        private const val HOLD = 1.5
        private const val MIN_USED = 2.0
        private const val TRUST_UP_KM = 30.0
        private const val TRUST_DOWN_KM = 60.0
        /** The level is read in whole percent, a few minutes old: about this much either way. */
        const val READING = 0.6
        /** The model's error on the way ahead before the drive has taught anything, and once it has. */
        const val REL_START = 0.12
        const val REL_LEARNED = 0.04
        private const val LOW_SCALE = 0.7
        private const val HIGH_SCALE = 1.5
        /** I-071: stretches shorter than this are no measure of the speed; speeds outside these are no driving (a stop, a jump). */
        private const val PACE_MIN_M = 500.0
        private val PACE_KMH = 15.0..230.0
    }
}
