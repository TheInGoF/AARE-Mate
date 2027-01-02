// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import app.idmate.mate.core.GeoMath
import android.content.Context
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import app.idmate.mate.navi.charge.ChargeAsk
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeRolling
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.map.NaviDebug
import app.idmate.mate.navi.map.NaviPins
import app.idmate.mate.navi.route.NaviResume
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.route.TripRules
import app.idmate.mate.navi.search.Places
import app.idmate.mate.navi.traffic.NaviFlowTiles
import app.idmate.mate.navi.traffic.NaviJams
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.navi.traffic.TomTomBudget
import app.idmate.mate.navi.vehicle.CarDataService
import app.idmate.mate.navi.vehicle.ChargeEnergy
import app.idmate.mate.navi.vehicle.ChargeHeights
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

/**
 * The guided trip outside the screen (16.11.2026, the night run: with the music in front the guidance ended - Mate Navi
 * lived only while shown). As Google Maps does, the trip goes on behind the other areas: the session, its position
 * source and voice live here for the process, with what the trip is (destination, stops, line); the spoken
 * instructions and the turns for the car's cluster and head-up display are given from here, shown or not. The screen
 * shows the trip and takes the driver's choices.
 */
internal object NaviKeep {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    internal var made: Triple<NaviSession, NaviLiveLocation, NaviSpeaker>? = null

    /** A test sentence in Mate Navi's voice, as a prompt goes (the debug app); false while Mate Navi was not opened yet. */
    fun sayTest(text: String): Boolean = made?.third?.let { it.warn(text); true } ?: false

    /** The session, its live position and voice - made once with what the screen gives the first time. */
    fun parts(context: Context, options: RouteOptions, makeSession: (CoroutineScope, NaviLiveLocation) -> NaviSession): Triple<NaviSession, NaviLiveLocation, NaviSpeaker> {
        // the route settings changed in the meantime (the phone app's page Navi): the session takes them as they are now,
        // during a trip too - a new route after leaving the guided one asks with them (System L-147 V2 / Navi I-111; the
        // session was made anew only while no trip ran, a trip kept the settings of its start)
        made?.let { m -> if (m.first.routeOptions != options) m.first.routeOptions = options }
        return made ?: run {
            val app = context.applicationContext
            val live = NaviLiveLocation(app)
            Triple(makeSession(scope, live), live, NaviSpeaker(app)).also { made = it; watch(app, it.first, it.third)
                it.third.prepareWarnings(listOf(app.getString(net.prototux.aare.R.string.mate_navi_warn_new_route))) }
        }
    }

    // the trip: kept over the screen coming and going
    val guiding = mutableStateOf(false)
    val testDrive = mutableStateOf<Boolean?>(null)
    val target = mutableStateOf<Places.Place?>(null)
    val destination = mutableStateOf<Position?>(null)
    val routeJson = mutableStateOf<String?>(null)
    val drawnLine = mutableStateOf<List<Position>>(emptyList())
    /**
     * Navi I-083: the route [drawnLine] was drawn for. A guided route other than this one is drawn anew - not by Ferrostar's
     * count of new routes, which starts at 0 again with every route Mate puts in itself (the line stayed on the old route).
     */
    @Volatile var drawnFor: uniffi.ferrostar.Route? = null
    val limits = mutableStateOf<NaviLimits?>(null)
    val chargeStops = mutableStateOf<List<ChargePlanner.Stop>>(emptyList())
    val ownStops = mutableStateOf<List<Pair<Position, String>>>(emptyList())
    val startedAt = mutableLongStateOf(0L)
    val plannedKm = mutableDoubleStateOf(0.0)
    /**
     * The way driven on this trip, over every route it had (19.11.2026: "Bei einer abgeschlossenen Route zeigt er an, Fahrt
     * dauert 22 Minuten, das stimmt, aber er zeigt an 0,9 Kilometer, weil er die Kilometer vor der Routenneuberechnung
     * vergessen hat"): added up from the guidance's progress, a new route taken from where the car is. [startSoc] the
     * level at the start, for the energy the trip took.
     */
    val drivenTotalM = mutableDoubleStateOf(0.0)
    @Volatile var startSoc: Double? = null
    @Volatile private var drivenRoute: Any? = null
    @Volatile private var drivenLast = 0.0
    fun startTrip(soc: Double?) { drivenTotalM.doubleValue = 0.0; drivenRoute = null; drivenLast = 0.0; startSoc = soc; eta = null; closuresHandled.clear(); farClosures.clear(); visited.clear() }
    /** Navi I-075: the planned chargers the car reached on this trip (no more stops to guard). */
    val visited: MutableSet<Charger> = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

    /**
     * The arrival as said and as it came, for the log (19.11.2026: "auf einer 15-Minuten-Route, hat er sich um 5 Minuten
     * verschätzt ... Ich sollte 8 Uhr ankommen, jetzt komme ich erst 8.05 Uhr an. Er hat die Staus und sowas drin gehabt mit
     * plus 2 Minuten, plus 1 Minute ... dass wir den Log haben, dass wir am Ball bleiben können"): the arrival said at the
     * start with what it was made of, every change of a minute or more (looked at every 2 min, at least every 5 min), and
     * at the end the difference, the time standing (lights, jams) and Valhalla's time for the way against the time driven.
     */
    internal class Eta(val startMs: Long, val saidMs: Long, val routeS: Double, val trafficS: Double, val chargeS: Double) {
        var lastLogMs = startMs; var lastSaidMs = saidMs; var standingS = 0.0
        var lastTickMs = startMs; var lastRemainingM = Double.NaN; var valhallaS = 0.0; var lastDurationS = Double.NaN
        var done = false
        /** Navi I-113: the car made way since this start (until then a drifting arrival is the wait, not lateness). */
        var moved = false
        /** System I-181: the shift against the start's time the last warning named (minutes). */
        var warnedShift = 0.0
        /**
         * Navi I-091, what the drive shows of the way's time on the town's roads ([drive], NaviWayTime.Drive), and the
         * most the traffic was said to cost.
         */
        val drive = app.idmate.mate.navi.route.NaviWayTime.Drive(); var mostTrafficS = 0.0; var lastRoute: Any? = null
    }
    /** With this much traffic said on the way the drive tells nothing about the town's everyday state. */
    internal const val JAM_DAY_S = 120.0
    @Volatile internal var eta: Eta? = null

    internal fun clock(ms: Long) = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date(ms))
    internal fun min(s: Double) = "%.1f".format(java.util.Locale.ROOT, s / 60)

    internal const val ETA_LOOK_MS = 120_000L
    internal const val ETA_EVERY_MS = 300_000L
    /** One step of the guidance on route [r] ([lengthM] long): what it adds to the way driven (a new route counts from where it begins). */
    fun noteProgress(r: Any, lengthM: Double, remainingM: Double) {
        val done = lengthM - remainingM
        if (r !== drivenRoute) { drivenRoute = r; drivenLast = done; return }
        val d = done - drivenLast
        // forward only, and no jumps (a snap onto a far part of the line is no driving)
        if (d > 0 && d < MAX_STEP_M) drivenTotalM.doubleValue += d
        drivenLast = done
    }
    private const val MAX_STEP_M = 3000.0
    /** No "Neue Route" this long after a route set on purpose (System I-091). */
    internal const val QUIET_AFTER_GO_MS = 60_000L
    internal const val NEW_ROUTE_SAY_MS = 60_000L
    /**
     * Navi L-029 step F: the charging plan kept up to date on the way, made when the guidance starts; [rollingRoute] the
     * route its track was made of, [rollingDriven] how far along it the car was at the last check. [heights] the heights
     * of the planned routes, for the tracks of the routes the trip gets on the way.
     */
    @Volatile var rolling: ChargeRolling? = null
    @Volatile var rollingRoute: uniffi.ferrostar.Route? = null
    @Volatile var rollingDriven = 0.0
    @Volatile var heights: ChargeHeights? = null
    @Volatile var weather: ChargeEnergy.Weather? = null
    /** Navi L-056: the speeds recommended per stretch of the trip being guided */
    val speedLegs = mutableStateOf<ChargeSpeed.Legs?>(null)
    /** Navi L-056 step 2: the charging stop the car drove away from (not a card closed by a tap) - the speeds ahead anew */
    val leftCharger = mutableStateOf<ChargePlanner.Stop?>(null)
    /** Navi L-062: the planned charging stop the car stands at (also with its card closed), until it drives away */
    val stoppedAt = mutableStateOf<ChargePlanner.Stop?>(null)

    /**
     * Navi L-062 (29.11.2026: "das Ladeziel weiterhin anzeigen während der Ladung, damit man weiß, wann man weiterfahren
     * kann … nicht was das Auto denkt anhand der letzten Geschwindigkeiten, sondern was Mate berechnet, wenn ich jetzt 120
     * fahre den nächsten Abschnitt: lad bitte bis 75 %, dann kommst du mit deinen 5 % an"): at a charging stop, the level
     * to charge to - what the next stretch takes (the plan's own model on this route, at the stretch's speed) on top of the
     * least level at the next charger or the destination - and the minutes to it; worked out anew every [TARGET_MS].
     */
    class ChargeTarget(val percent: Double, val minutes: Double, val arrivePercent: Double, val toCharger: Boolean,
                       val toName: String?, val kmh: Int?, val beyondMax: Boolean, val ready: Boolean)
    val chargeTarget = mutableStateOf<ChargeTarget?>(null)
    /**
     * Navi I-082: the charge target kept at a charging stop ([NaviResume.Target]), shown at once when the car comes back on
     * there - before the trip is guided again and [chargeTarget] is worked out live; with the stop it was for.
     */
    val keptTarget = mutableStateOf<Pair<ChargeTarget, ChargePlanner.Stop?>?>(null)

    /**
     * Navi L-064: the levels the driver set for chargers of this trip (charger, percent), once - planned with them
     * ([ChargePlanner.Rules.targetAt]); forgotten when the trip ends.
     */
    val chargeOverrides = mutableStateOf<List<Pair<Charger, Double>>>(emptyList())
    fun chargeTargetFor(c: Charger): Double? = chargeOverrides.value.firstOrNull { GeoMath.metres(it.first.at, c.at) < OVERRIDE_SAME_M }?.second
    fun setChargeTarget(c: Charger, percent: Double?) {
        chargeOverrides.value = chargeOverrides.value.filter { GeoMath.metres(it.first.at, c.at) >= OVERRIDE_SAME_M } +
            listOfNotNull(percent?.let { c to it })
    }
    private const val OVERRIDE_SAME_M = 60.0

    /** Navi I-089: own stops at chargers where the driver took the charging out (all stops removed) - stops, not charging stops. */
    val noCharge = mutableStateOf<List<Position>>(emptyList())
    fun noChargeAt(p: Position) = noCharge.value.any { GeoMath.metres(it, p) < NaviTripPlan.OWN_AT_CHARGER_M }
    fun noChargeHere(p: Position) { if (!noChargeAt(p)) noCharge.value = noCharge.value + listOf(p) }
    internal var targetWatch: kotlinx.coroutines.Job? = null
    internal var wayWatch: kotlinx.coroutines.Job? = null
    internal const val TARGET_MS = 20_000L

    internal const val WAY_FIRST_MS = 30_000L
    internal const val WAY_EVERY_MS = 10 * 60_000L

    /**
     * The target from the level [soc] now, what the next stretch takes ([used] percent) and the least level at its end
     * ([least]): that on top; reached already - "ready", the level at the end as it would be; [minutes] to charge to it.
     */
    fun targetFrom(soc: Double, used: Double, least: Double, chargeUpTo: Double, toCharger: Boolean, name: String?, kmh: Int?,
                   /** Navi L-064: the level the driver set for this charger, at least */
                   atLeast: Double? = null, minutes: (Double) -> Double): ChargeTarget {
        val want = maxOf(least + used, atLeast ?: 0.0)
        val goal = want.coerceIn(0.0, 100.0)
        val ready = soc >= want
        return ChargeTarget(goal, if (ready) 0.0 else minutes(goal), if (ready) soc - used else goal - used, toCharger, name, kmh,
            want > chargeUpTo + 0.5 && atLeast == null, ready)
    }
    @Volatile var leftWeighed: ChargePlanner.Stop? = null
    /** Navi L-056: one step slower (110, then 100) while the next stop is in doubt - and the stop it was for */
    val speedStep = mutableStateOf<Pair<Position?, Int>?>(null)

    /** A planned charging stop just reached (as ABRP: what to charge to and how long); gone once the car drives on. */
    val atCharger = mutableStateOf<ChargePlanner.Stop?>(null)
    /** What the last look at the traffic found, by kind, as logged (only a change is logged). */
    @Volatile internal var lastTrafficSaid = ""
    @Volatile internal var lastFlowSaid = ""

    /** F2 step 2: the incidents on the guided route ahead (TomTom), renewed every [TRAFFIC_MS] while guiding. */
    val trafficAhead = mutableStateOf<List<NaviTraffic.Ahead>>(emptyList())
    /** The flow's slow stretches on the guided route, in metres along it (0 slow, 1 jam, 2 standing). */
    val flowAhead = mutableStateOf<List<NaviFlowTiles.Slow>>(emptyList())

    /** Metres driven on the guided route now (0 without one) - for test hooks. */
    fun drivenM(): Double {
        val session = made?.first ?: return 0.0
        val r = session.route.value ?: return 0.0
        val t = (session.state.value.tripState as? uniffi.ferrostar.TripState.Navigating) ?: return 0.0
        return r.distance - t.progress.distanceRemaining
    }

    /** Where along [r] (metres from its start) it takes a ramp - off or on - or a fork. */
    fun rampsAt(r: uniffi.ferrostar.Route): List<Double> {
        val out = ArrayList<Double>(); var m = 0.0
        for (st in r.steps) {
            val t = st.visualInstructions.firstOrNull()?.primaryContent?.maneuverType
            if (t == uniffi.ferrostar.ManeuverType.OFF_RAMP || t == uniffi.ferrostar.ManeuverType.ON_RAMP || t == uniffi.ferrostar.ManeuverType.FORK) out += m + st.distance
            m += st.distance
        }
        return out
    }

    /** What the incidents ahead of [drivenM] cost, in seconds (those TomTom gives a delay for) - for the look for a faster road. */
    fun incidentDelayS(drivenM: Double): Double = trafficAhead.value.filter { it.alongM > drivenM && NaviTraffic.onOurWay(it) }.sumOf { (it.incident.delayS ?: 0).toDouble() } +
        (NaviDebug.fakeDelayS ?: 0)

    /**
     * What the jams on route [r] cost from [drivenM] on, in seconds - for the arrival. Navi I-091: the very jams the map
     * names ("+4 min": TomTom's reports and the flow's slow stretches, each place once), so the arrival says what the
     * signs say; inside a jam the part of it still ahead counts (it fell out of the arrival at the jam's start before).
     */
    fun trafficDelayS(r: uniffi.ferrostar.Route, drivenM: Double): Double =
        NaviJams.delayAheadS(NaviJams.jams(trafficAhead.value, flowAhead.value, drivenM) { m -> app.idmate.mate.navi.map.freeMs(r, m) }, drivenM) +
            (NaviDebug.fakeDelayS ?: 0)

    /**
     * The same for the arrival said with the times learned on the roads (Navi L-085): where it is slow every day they have
     * that already, so of a jam there only what goes beyond it counts.
     */
    fun arrivalDelayS(r: uniffi.ferrostar.Route, drivenM: Double): Double =
        NaviJams.jams(trafficAhead.value, flowAhead.value, drivenM) { m -> app.idmate.mate.navi.map.freeMs(r, m) }
            .let { NaviJams.delayAheadS(it, drivenM) - app.idmate.mate.navi.route.LearnedTimes.everyDayS(r, it, drivenM) } + (NaviDebug.fakeDelayS ?: 0)

    /**
     * Navi L-070 (04.12.2026: "Für mich wäre ein Pop-up-Feld wichtig, das dann auftaucht, so: Achtung, Straßensperrung da
     * und da, muss umgeplant werden"): a closed road the route goes round - shown as a card over the map until tapped
     * away or [CLOSURE_NOTICE_MS] are over.
     */
    class ClosureNotice(val title: String, val detail: String)
    val closureNotice = mutableStateOf<ClosureNotice?>(null)
    /**
     * Navi L-076: the least level at the destination the chosen trip was planned with, where it is not the driver's
     * reserve (the destination is a charger or home, or the driver was asked and no stop was planned for the reserve) -
     * every later plan of the trip counts with it ([ChargePlanner.Rules.of]). Null: the reserve.
     */
    @Volatile var arriveLeast: Double? = null
    /**
     * Navi L-079: what the driver wants at this trip's destination where it is not the reserve (home with a wallbox: his
     * value for home; a charger: that of a charging stop). Null: the reserve. Below it the level on the tile gets its
     * orange frame - a charge is looked for only below [arriveLeast].
     */
    @Volatile var arriveWanted: Double? = null
    /** Navi L-082: what the guided trip was planned with in IDmate, in place of Mate's settings; null: a trip of Mate's own. */
    val tripRules = mutableStateOf<TripRules?>(null)
    internal const val CLOSURE_NOTICE_MS = 30_000L

    /** F2: a faster route found while guiding, until taken or left ([NaviFaster.Offer]). */
    val faster = mutableStateOf<NaviFaster.Offer?>(null)
    internal var fasterCheckedAt = 0L
    /** Navi L-080: when the offer in [faster] is taken by itself (the device's uptime, ms); 0: not by itself. */
    val fasterTakeAt = mutableStateOf(0L)
    /** Navi I-115: the roads the driver left on this trip (an offer put away, or the road a faster one was taken from). */
    internal val fasterLeft = ArrayList<NaviFaster.Left>()
    /** Navi I-115: the other road last said aloud, and when (uptime ms) - the same one offered again soon is not said again. */
    internal var fasterSaid: Pair<Position, Long>? = null

    /** The closures looked at on this trip: when a way round each was last looked for ([Long.MAX_VALUE]: offered). */
    internal val closuresHandled = HashMap<String, Long>()
    /** Navi L-088: what was done on this trip about the closed roads far ahead. */
    internal val farClosures = ArrayList<NaviFarClosure.Known>()
    /** Navi L-088: a closure only told of is shown until then (uptime ms). */
    internal var fasterShownUntil = 0L
    /**
     * Navi L-069 (b), I-101: the driver chose the route through a closed road for this trip - no way round is offered
     * on the way and the closed stretch is not kept out of new routes; the closure is still said and shown.
     */
    @Volatile var throughClosure = false

    internal const val CLOSURE_AHEAD_M = 20_000.0
    internal const val CLOSURE_RETRY_MS = 2 * 60_000L

    /**
     * The next turn for the bar behind another area: the manoeuvre's type, a roundabout's exit angle (0: none; 19.11.2026:
     * "im Bedienfeld ... nur ein verkrüppeltes Kreisverkehrssymbol ..., dass ich in den Kreisverkehr reinfahren soll, aber
     * nicht welche Ausfahrt" - the bar got the type alone), the distance.
     */
    class NextTurn(val type: Int, val angle: Int, val distance: androidx.car.app.model.Distance)
    val nextTurn = mutableStateOf<NextTurn?>(null)

    internal const val JAM_MIN_S = 60
    internal const val JAM_MAX = 40

    internal var watching: Job? = null
    internal var rerouteWatch: Job? = null
    internal var preparedFor: List<String> = emptyList()
    internal var warnWatch: Job? = null

    /** The speed for the warnings: the test value, the simulation's own (it runs [SIM_WARP] times as fast), the car's. */
    internal fun speedMs(t: TripState.Navigating, session: NaviSession): Double? {
        NaviDebug.speedKmh?.let { return it }
        if (session.simulating) return t.userLocation.speed?.value?.let { it / SIM_WARP }
        val car = net.prototux.aare.car.CarData.state.value.speed?.takeIf { System.currentTimeMillis() - it.atMillis < 3000 }?.value?.metersPerSecond?.toDouble()
        return car ?: t.userLocation.speed?.value
    }
    private const val SIM_WARP = 3

    /**
     * How long from an announcement being due to its sound in the car: the position comes once a second (on average half
     * a second old when the distance is passed), the music is lowered first (MediaFade.DOWN_MS), the player starts and the
     * sound goes over USB to the car and its buffer. The announcements are computed ahead, so no computing time.
     */
    internal const val LEAD_MS = 1_300L

    /** The speed the car covers ground at in real time (a test drive runs [SIM_WARP] times as fast, its time is real). */
    internal fun leadSpeedMs(t: TripState.Navigating, session: NaviSession): Double? =
        if (session.simulating) t.userLocation.speed?.value else speedMs(t, session)

    /**
     * The current step's announcement due now when it is said [LEAD_MS] early: of those whose distance before the turn is
     * reached within the way the car covers meanwhile, the nearest to the turn. Null without a step (Ferrostar's own then).
     */
    internal fun dueInstruction(t: TripState.Navigating, speedMs: Double?): uniffi.ferrostar.SpokenInstruction? {
        val step = t.remainingSteps.firstOrNull() ?: return null
        if (insideRoundabout(step)) return null
        val i = dueIndex(t.progress.distanceToNextManeuver, speedMs, step.spokenInstructions.map { it.triggerDistanceBeforeManeuver }) ?: return null
        return step.spokenInstructions[i]
    }

    /**
     * The step inside a roundabout: it ends where the roundabout is left. Navi I-100 (04.12.2026: "in 300 Meter ... im
     * Kreisverkehr die zweite Ausfahrt rausnehmen. Und dann sagt er danach in 50 Metern Kreisverkehr ... die zweite Ansage
     * hinter der ersten Kreisverkehransage ist aktuell komplett unnütz"): the exit was said before the roundabout; the
     * step in it has words of its own, said on driving in. They are not said - the distance still counts down.
     */
    internal fun insideRoundabout(step: uniffi.ferrostar.RouteStep): Boolean =
        leavesRoundabout(step.visualInstructions.firstOrNull()?.primaryContent?.maneuverType)

    internal fun leavesRoundabout(type: uniffi.ferrostar.ManeuverType?): Boolean =
        type == uniffi.ferrostar.ManeuverType.EXIT_ROUNDABOUT || type == uniffi.ferrostar.ManeuverType.EXIT_ROTARY

    /** What is said of [step]: nothing inside a roundabout. */
    internal fun spoken(step: uniffi.ferrostar.RouteStep): List<uniffi.ferrostar.SpokenInstruction> =
        if (insideRoundabout(step)) emptyList() else step.spokenInstructions

    /** Of the announcements' [triggers] (metres before the turn), the one due [leftM] before it at [speedMs]; null for none. */
    internal fun dueIndex(leftM: Double, speedMs: Double?, triggers: List<Double>): Int? {
        val early = (speedMs ?: 0.0).coerceIn(0.0, 70.0) * LEAD_MS / 1000.0
        return triggers.indices.filter { leftM - early <= triggers[it] }.minByOrNull { triggers[it] }
    }
    /**
     * How long standing (under 3 km/h) near the route's end has to last to be the arrival; null: it does not count.
     * Navi I-064 (24.11.2026: "die Navigation schon abgebrochen hat, bevor ich überhaupt in der Nähe des Ziels war … er sollte
     * schon ein bisschen darauf achten, dass er nicht im Umkreis von 300 Meter die Navigation dann beendet"): 5 s standing
     * 106 m before the end - a red light or the closed road ahead - had ended the trip. Now: in P ([parked]) on a car park
     * near it ([ARRIVE_CROW_M]) at once; without P only right at the end ([ARRIVE_NEAR_M]), there after [ARRIVE_STAND_S].
     */
    internal const val ARRIVE_CROW_M = 120.0
    internal const val ARRIVE_WAY_M = 300.0
    internal const val ARRIVE_NEAR_M = 40.0
    internal const val ARRIVE_STAND_S = 5
    internal const val ARRIVE_P_WAY_M = 2000.0
    internal const val ARRIVE_P_S = 3
    internal const val STOP_NEAR_M = 300.0
    /**
     * 25.11.2026 ("wenn das Fahrzeug sich allgemein länger als 3 Sekunden im Parkmodus befindet. Auch wenn das Ziel dann
     * vielleicht 300 Meter entfernt ist, weil es in der Fußgängerzone ist"): P held [ARRIVE_P_S] seconds within the last
     * [ARRIVE_P_WAY_M] of the way is the arrival too - not at a charging or own stop (the caller passes [parked] false there).
     */
    internal fun standNeededS(kmh: Double?, wayLeftM: Double, crowM: Double?, parked: Boolean): Int? = when {
        kmh == null || kmh >= 3.0 || crowM == null -> null
        parked && crowM <= ARRIVE_CROW_M && wayLeftM <= ARRIVE_WAY_M -> 2
        parked && wayLeftM <= ARRIVE_P_WAY_M -> ARRIVE_P_S
        crowM <= ARRIVE_NEAR_M && wayLeftM <= ARRIVE_NEAR_M * 2 -> ARRIVE_STAND_S
        else -> null
    }
    // every 10 min at first (17.11.2026: "reicht auch, wenn wir alle 10 TomTom fragen"); every 5 min since Navi I-097
    // (04.12.2026: "ich weiß nicht, wie aktuell die sind und wie oft wir die abrufen … stumpf darauf zu vertrauen …
    // funktioniert halt gerade nicht": at 130 km/h ten minutes are 22 km) - the whole way ahead since Navi
    // L-088: one call for 60 km of it, some 280 on a day of 500 km; the month's budget (TomTomBudget) still ends it
    internal const val TRAFFIC_MS = 300_000L
    /** With less than [TRAFFIC_NEAR_M] of the way left: asked this often. */
    internal const val TRAFFIC_NEAR_MS = 240_000L
    internal const val TRAFFIC_NEAR_M = 30_000.0
    internal const val FASTER_MS = 300_000L
    /** Navi L-080 ("nach 30 Sekunden, er übernimmt die neue Route automatisch"): an offer left alone this long is taken. */
    internal const val FASTER_TAKE_MS = 30_000L
    internal const val MIN_DELAY_S = 300.0
    internal const val MIN_SAVING_S = 300.0
    /** With the month's calls nearly spent ([TomTomBudget.tight]) this much is asked each time, the whole way every [TRAFFIC_FULL_MS]. */
    internal const val TRAFFIC_AHEAD_M = 50_000.0
    internal const val TRAFFIC_FULL_MS = 900_000L
    /** The flow's tiles are asked for this far ahead (some 20 of them; the whole way would be thousands a day). */
    internal const val FLOW_AHEAD_M = 30_000.0
    internal fun startM(all: List<Position>, start: Int): Double { var m = 0.0; for (k in 1..start) m += GeoMath.metres(all[k - 1], all[k]); return m }
    internal const val TRAFFIC_SAY_M = 3_000.0

    /**
     * The planned charging stops still to charge at: those ahead among the waypoints and the one the car stands at
     * (16.11.2026: once its waypoint was passed the tile said "0 % am Ziel" and the arrival lost its 24 min).
     */
    fun stillToCharge(t: TripState.Navigating): List<ChargePlanner.Stop> {
        // Navi I-081: the waypoints still ahead as Mate asked for them - the planned chargers among them, exactly
        val vias = made?.first?.let { it.viasOf(it.route.value) }
        val left = (t.remainingWaypoints.size - 1).coerceAtLeast(0)
        if (vias != null && left <= vias.size) {
            val chargers = vias.takeLast(left).filter { it.charger }
            val ahead = chargeStops.value.filter { s -> s.charger !in visited && chargers.any { GeoMath.metres(it.at, s.charger.at) < NaviStops.STOP_MATCH_M } }
            return (listOfNotNull(atCharger.value) + ahead).distinct()
        }
        // a charger reached already is behind (I-080: a waypoint of the driver's own just after it is not the charger again)
        val ahead = chargeStops.value.filter { s -> s.charger !in visited && t.remainingWaypoints.any { w ->
            GeoMath.metres(Position(longitude = w.coordinate.lng, latitude = w.coordinate.lat), s.charger.at) < NaviStops.STOP_MATCH_M } }
        return (listOfNotNull(atCharger.value) + ahead).distinct()
    }
    internal const val LEAVE_M = 300.0
    internal const val THERE_M = 60.0
    internal const val NEAR_M = 150.0
    /** The car the trip was made with: another one starts afresh (a test drive in the desk window, then the real car). */
    var car: String? = null

    /**
     * Navi I-001 ("Unter Navigieren werden keine letzten Ziele angezeigt"): the destination goes into "Letzte Ziele" on
     * arrival whatever is on the screen - before, only when Mate Navi was in front at that moment - and when the driver
     * ends the guidance close to it ([nearEnd]). Not for test drives.
     */
    fun notePin(app: Context, nearEnd: Boolean = true) {
        if (!nearEnd || testDrive.value == true) return
        val at = destination.value ?: return
        val onMap = app.getString(net.prototux.aare.R.string.places_on_map)
        NaviPins.add(app, at, target.value?.name?.takeIf { it != onMap && !it.startsWith("mate-test") } ?: "")
    }

    /** The saved trip that went on by itself after a stop (its time of saving): once per saved trip. */
    @Volatile var autoResumed = 0L
    /** The driver took charging stops out of this trip (trip plan): the plan on the way adds or moves none. */
    @Volatile var noNewStops = false
    /** A trip going on after a stop is being started: its way driven and its time count on. */
    @Volatile var continuing = false

    /**
     * A break with the car off (22.11.2026: "Nach einer kurzen Pause auf der Raststätte, also keine 5 Minuten, hat der
     * Mate seine Navigation nicht weitergeführt, sondern musste neu berechnen … bis zu 10 Minuten nicht unbedingt
     * abgebrochen … sondern weiter im Hintergrund wartet"): the trip waits silently this long for the car to come back.
     */
    internal const val AWAY_MS = 10 * 60_000L
    /** The car is gone and the trip waits for it ([carGone]); the voice is silent meanwhile. */
    @Volatile var away = false
        internal set
    internal var awayJob: kotlinx.coroutines.Job? = null
    /** When the guide loop last saw the car standing (or in P) near the end, and how; null while driving or far away. */
    @Volatile internal var stillNearEnd: Pair<Long, String>? = null

}
