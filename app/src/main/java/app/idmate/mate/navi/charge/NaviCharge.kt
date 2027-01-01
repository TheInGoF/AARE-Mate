// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.map.floatEdge
import app.idmate.mate.navi.route.NaviFerries
import app.idmate.mate.navi.route.TripRules
import app.idmate.mate.navi.vehicle.CarDataService
import app.idmate.mate.navi.vehicle.EnergyModel
import app.idmate.mate.theme.Mate
import kotlin.math.roundToInt
import net.prototux.aare.R
import uniffi.ferrostar.RouteStep

/**
 * The battery at the destination (wish O170 of 16.11.2026): above the speed, the state of charge expected on
 * arrival - from the car's level now and the energy model (IDmate's curve when its server serves one, else the
 * physics), step by step over what is left of the route at each step's own speed. Below the driver's least level at
 * the destination ([reservePercent]) the trip needs a charge on the way: a small "+" in a circle at the tile, like a battery's plus pole.
 */
internal object NaviCharge {
    /** The driver's least level at the destination (O205, as the planning's [ChargePlanner.Rules.atDestination]). */
    fun reservePercent(context: Context, trip: TripRules? = NaviKeep.tripRules.value): Double =
        trip?.atDestination ?: net.prototux.aare.Settings(context).chargeMinAtDestination.toDouble()
    /** The driver's least level at a charger (O205, [ChargePlanner.Rules.atCharger]): below it the tile turns to the warning colour. */
    fun chargerWarnPercent(context: Context): Double = NaviKeep.tripRules.value?.atCharger ?: net.prototux.aare.Settings(context).chargeMinAtCharger.toDouble()

    /** [atCharger]: the level on arrival at the next planned charging stop (not at the destination). */
    /** [spread]: ± percent where the drive's own model counts it (ChargeRolling.spreadAt), null where it is not known. */
    /**
     * [needsCharge]: below the least level the trip counts with - a charge is needed (the plus pole). Navi L-079: [low]
     * below what the driver wants there - the level gets an orange frame, no charger is looked for because of it.
     */
    class Arrival(val percent: Double, val needsCharge: Boolean, val atCharger: Boolean = false, val spread: Double? = null,
                  val low: Boolean = needsCharge)

    /**
     * Energy in Wh for the first [untilM] metres of [steps] (the first step only from [firstLeftM] on) - the way to a
     * charging stop ahead.
     */
    fun energyWhUntil(steps: List<RouteStep>, firstLeftM: Double?, untilM: Double, car: EnergyModel.Car): Double {
        // a ferry's step costs no energy (NaviFerries): its metres still count towards [untilM]
        val ferry = steps.map { NaviFerries.isFerry(it) }
        val parts = partsUntil(steps.map { it.distance to it.duration }, firstLeftM, untilM)
        val used = steps.withIndex().filter { (_, st) -> st.distance > 0 && st.duration > 0 }.map { it.index }
        return parts.withIndex().sumOf { (k, p) -> if (ferry[used[k]]) 0.0 else EnergyModel.tripW(p.first, car) * p.second / 3600.0 }
    }

    /**
     * The pieces of the first [untilM] metres of [steps] (each its metres and seconds; the first only from [firstLeftM]
     * on): each piece's speed (km/h) and the seconds it takes at it.
     */
    fun partsUntil(steps: List<Pair<Double, Double>>, firstLeftM: Double?, untilM: Double): List<Pair<Double, Double>> {
        var left = untilM
        val out = ArrayList<Pair<Double, Double>>()
        for ((i, st) in steps.withIndex()) {
            if (left <= 0) break
            val (dist, dur) = st
            if (dist <= 0 || dur <= 0) continue
            val stepM = if (i == 0 && firstLeftM != null) firstLeftM.coerceIn(0.0, dist) else dist
            val m = minOf(stepM, left)
            out += (dist / dur * 3.6) to (dur * m / dist)
            left -= m
        }
        return out
    }

    /**
     * The level on arrival at the next charging stop, [aheadM] metres on (19.11.2026: "Ich brauche nicht das Endziel
     * angezeigt bekommen in dem kleinen Buttonfeld, sondern mit wie viel Prozent ich an der Ladestation ankomme" - the tile
     * said 31 % at home where the plan said 20 % at the IONITY); null when the car's level is not known. Below [warnPercent]
     * (the driver's least level at a charger, [chargerWarnPercent]) the tile warns.
     */
    fun arrivalAtCharger(context: Context, steps: List<RouteStep>, firstLeftM: Double?, aheadM: Double, warnPercent: Double): Arrival? {
        val car = CarDataService.car(context) ?: return null
        val p = car.socPercent - energyWhUntil(steps, firstLeftM, aheadM, car) / car.capacityWh * 100.0
        return Arrival(p, p < warnPercent, atCharger = true)
    }

    /** Energy in Wh for [steps] (the first one only from [firstLeftM] on). */
    fun energyWh(steps: List<RouteStep>, firstLeftM: Double?, car: EnergyModel.Car): Double = steps.withIndex().sumOf { (i, s) ->
        if (s.distance <= 0 || s.duration <= 0 || NaviFerries.isFerry(s)) 0.0 else {
            val share = if (i == 0 && firstLeftM != null) (firstLeftM / s.distance).coerceIn(0.0, 1.0) else 1.0
            val kmh = s.distance / s.duration * 3.6
            EnergyModel.tripW(kmh, car) * (s.duration * share) / 3600.0
        }
    }

    /**
     * The level on arrival, or null when the car's level is not known; below [leastPercent] it needs a charge, below
     * [wantedPercent] (what the driver wants there) it is framed (Navi L-079).
     */
    fun arrival(context: Context, steps: List<RouteStep>, firstLeftM: Double?, leastPercent: Double, chargedPercent: Double = 0.0,
                wantedPercent: Double = leastPercent): Arrival? {
        val car = CarDataService.car(context) ?: return null
        val wh = energyWh(steps, firstLeftM, car)
        // what the planned stops ahead put in (their leaving less their arriving level)
        val p = car.socPercent - wh / car.capacityWh * 100.0 + chargedPercent
        return Arrival(p, p < leastPercent, low = p < wantedPercent)
    }

    /** Navi L-079: the least level this trip counts with at its destination, and what the driver wants there. */
    fun tripLevels(context: Context): Pair<Double, Double> {
        val reserve = reservePercent(context)
        return (NaviKeep.arriveLeast ?: reserve) to (NaviKeep.arriveWanted ?: reserve)
    }
}

/**
 * Navi L-079 ("dass der Ladestand dann einen orangen Rahmen bekommt"): the frame around a level below what the driver
 * wants at the destination. Drawn around the figure, [outX] and [outY] beyond it - the layout stays as it is, the tile
 * does not jump when the frame comes or goes.
 */
internal fun Modifier.lowFrame(low: Boolean, outX: Dp = 8.dp, outY: Dp = 3.dp): Modifier = if (!low) this else drawBehind {
    val x = outX.toPx(); val y = outY.toPx()
    drawRoundRect(Mate.warn, Offset(-x, -y), Size(size.width + 2 * x, size.height + 2 * y), CornerRadius(10.dp.toPx()), style = Stroke(2.dp.toPx()))
}

/** A "+" in a circle, like a battery's plus pole. */
@Composable
internal fun PlusPole(modifier: Modifier) {
    val ring = Mate.warn
    val face = Mate.cardSolid
    Canvas(modifier) {
        val r = size.minDimension / 2
        val c = Offset(size.width / 2, size.height / 2)
        drawCircle(face, r, c)
        drawCircle(ring, r - r * 0.09f, c, style = Stroke(r * 0.18f))
        val a = r * 0.48f
        drawLine(ring, Offset(c.x - a, c.y), Offset(c.x + a, c.y), r * 0.2f, StrokeCap.Round)
        drawLine(ring, Offset(c.x, c.y - a), Offset(c.x, c.y + a), r * 0.2f, StrokeCap.Round)
    }
}
