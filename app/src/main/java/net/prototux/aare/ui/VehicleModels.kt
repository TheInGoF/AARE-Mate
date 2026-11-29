// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.prototux.aare.R
import net.prototux.aare.host.EnergyModel
import net.prototux.aare.ui.car.navi.ChargeBuffer
import net.prototux.aare.ui.car.navi.NaviPreheat
import kotlin.math.roundToInt

/**
 * System L-119 (29.11.2026: "eine Fahrzeugseite, wo ich diese Modelle einsehen kann … visuell dargestellt, damit ich als
 * Nutzer mit wenigen Überlegungen sehe: das ist mein Fahrzeug, so funktioniert mein Fahrzeug … nicht eine riesige
 * Datenstatistik, sondern zeigen, dass das Mate-System einfach überlegen ist"): Mate's three models of the car at a
 * glance, worked out with the very functions the planning uses - what it takes by speed and weather, how fast it charges
 * by the battery's temperature, and how long to warm the battery up (Navi L-063: to what is enough, not VW's 25 °C).
 */
internal object VehicleModels {
    /** The speeds the consumption is shown for. */
    val SPEEDS = (50..160 step 5).map { it.toDouble() }
    /** The level the charge curve is shown over, and the charge of the example. */
    val LEVELS = (0..100 step 2).map { it.toDouble() }
    const val FROM_PCT = 10.0
    const val TO_PCT = 80.0
    /** The warming example arrives with this much: the warming's energy comes off it (at 10 % VW's 25 °C would not be allowed). */
    const val HEAT_FROM_PCT = 20.0
    /** The charger the curve and the warming are shown for (kW). */
    const val CHARGER_KW = 300
    /** Head wind of the example, m/s (20 km/h). */
    const val WIND_MS = 20 / 3.6
    /** The battery of the warming example when the car's own is warm already or unknown. */
    const val EXAMPLE_BATTERY_C = 8.0
    /** VW's target (what the car asks for), the one Mate weighs against. */
    const val VW_C = NaviPreheat.TARGET_C

    /** kWh/100 km at [kmh] and [celsius] outside: the planning's own power ([EnergyModel.tripW], the climate's change). */
    fun kwh100(car: EnergyModel.Car, kmh: Double, celsius: Double = car.outsideCelsius.toDouble()): Double =
        (EnergyModel.tripW(kmh, car) + EnergyModel.climateDeltaW(celsius, car)) / kmh / 10.0

    /** Km from a full battery at [kwh100]. */
    fun rangeKm(car: EnergyModel.Car, kwh100: Double): Double = car.capacityWh / 1000.0 / kwh100 * 100.0

    /** What a head wind of [WIND_MS] adds at [kmh], in percent. */
    fun windPercent(car: EnergyModel.Car, kmh: Double): Double = EnergyModel.windW(kmh, WIND_MS, car) / EnergyModel.tripW(kmh, car) * 100.0

    /** kW into the battery at [pct] at a charger of [kw], the battery at [batteryC] - as the planning counts it. */
    fun chargeKw(car: EnergyModel.Car, kw: Int, pct: Double, batteryC: Double): Double =
        minOf(kw * 1000.0, EnergyModel.dcCurveW(pct / 100.0 * car.capacityWh, car) * NaviPreheat.powerShare(batteryC)) / 1000.0

    /** Minutes from [from] to [to] percent, the battery at [batteryC] at the start and warming as it charges. */
    fun chargeMinutes(car: EnergyModel.Car, batteryC: Double, from: Double = FROM_PCT, to: Double = TO_PCT, kw: Int = CHARGER_KW): Double =
        NaviPreheat.chargeMinutes(car, kw, from, to, batteryC)

    /**
     * The warming example (Navi L-063): from [batteryC] warming at [rate] K/min, for a charge from [HEAT_FROM_PCT] to [TO_PCT] at
     * [CHARGER_KW] - every target weighed, Mate's pick, and VW's [VW_C] for the comparison (null when it is warm enough).
     */
    class Heat(val weighed: List<NaviPreheat.Weighed>, val pick: NaviPreheat.Weighed?, val vw: NaviPreheat.Weighed?)

    fun heat(car: EnergyModel.Car, batteryC: Double, rate: Double, least: Double = 5.0): Heat {
        val w = NaviPreheat.weigh(car, CHARGER_KW, HEAT_FROM_PCT, TO_PCT, batteryC, rate, least)
        return Heat(w, NaviPreheat.best(w), w.firstOrNull { it.targetC == VW_C })
    }

    /** The model's name: the car as chosen in the settings. */
    fun carName(variant: String): String = when (variant) { "pro" -> "ID.7 Pro"; "gtx" -> "ID.7 GTX"; else -> "ID.7 Pro S" }

    /** The car the planning reckons with now; without a level of late one with a level of half (the models need none). */
    fun carOf(context: Context): EnergyModel.Car =
        net.prototux.aare.host.CarDataService.car(context) ?: run {
            val s = net.prototux.aare.Settings(context)
            val idmate = net.prototux.aare.dash.DashData.energy(context)?.takeIf { s.evUseIdmateCurve }
            EnergyModel.Car(
                capacityWh = idmate?.capacityKwh?.let { (it * 1000).toInt() } ?: if (s.evVariant == "pro") 77_000 else 86_000,
                socPercent = 50.0, gtx = s.evVariant == "gtx",
                consumptionKwh100 = net.prototux.aare.dash.DashData.consumption(context),
                outsideCelsius = (idmate?.tExt ?: net.prototux.aare.dash.DashData.outsideCelsius(context))?.toFloat() ?: 15f,
                curve = idmate?.let { m -> m.speeds.indices.map { m.speeds[it] to m.kwh100[it] } })
        }
}

/** A line of a chart: its points (x, y), its colour, drawn bold when it is the one that counts now. */
private class ChartLine(val points: List<Pair<Double, Double>>, val color: Color, val bold: Boolean = false, val dashed: Boolean = false)

/**
 * A plain line chart: [lines] over [xs] to [ys] (ranges), the grid at [xTicks] and [yTicks], [marker] a vertical line at
 * that x with a dot on each bold line.
 */
@Composable
private fun ModelChart(lines: List<ChartLine>, xs: ClosedFloatingPointRange<Double>, ys: ClosedFloatingPointRange<Double>,
                       xTicks: List<Double>, yTicks: List<Double>, xLabel: (Double) -> String, yLabel: (Double) -> String,
                       marker: Double? = null, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    val markColor = MaterialTheme.colorScheme.onSurface
    val style = TextStyle(fontSize = 11.sp, color = label)
    Canvas(modifier.fillMaxWidth().height(200.dp)) {
        val left = 44.dp.toPx(); val bottom = 22.dp.toPx(); val top = 6.dp.toPx(); val right = 8.dp.toPx()
        val w = size.width - left - right; val h = size.height - top - bottom
        fun x(v: Double) = left + ((v - xs.start) / (xs.endInclusive - xs.start)).toFloat() * w
        fun y(v: Double) = top + h - ((v.coerceIn(ys.start, ys.endInclusive) - ys.start) / (ys.endInclusive - ys.start)).toFloat() * h
        yTicks.forEach { t ->
            drawLine(grid, Offset(left, y(t)), Offset(left + w, y(t)), strokeWidth = 1f)
            val m = measurer.measure(yLabel(t), style)
            drawText(m, topLeft = Offset(left - m.size.width - 6.dp.toPx(), y(t) - m.size.height / 2f))
        }
        xTicks.forEach { t ->
            val m = measurer.measure(xLabel(t), style)
            drawText(m, topLeft = Offset(x(t) - m.size.width / 2f, top + h + 4.dp.toPx()))
        }
        lines.sortedBy { it.bold }.forEach { l ->
            if (l.points.size < 2) return@forEach
            val p = Path().apply { l.points.forEachIndexed { i, (a, b) -> if (i == 0) moveTo(x(a), y(b)) else lineTo(x(a), y(b)) } }
            drawPath(p, l.color, style = Stroke(width = (if (l.bold) 3.5f else 2f).dp.toPx(), cap = StrokeCap.Round,
                pathEffect = if (l.dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null))
        }
        marker?.let { mx ->
            drawLine(markColor.copy(alpha = 0.5f), Offset(x(mx), top), Offset(x(mx), top + h), strokeWidth = 1.5f)
            lines.filter { it.bold }.forEach { l ->
                val yv = interpolate(l.points, mx) ?: return@forEach
                drawCircle(l.color, 6.dp.toPx(), Offset(x(mx), y(yv)))
                drawCircle(Color.White, 2.5f.dp.toPx(), Offset(x(mx), y(yv)))
            }
        }
    }
}

private fun interpolate(points: List<Pair<Double, Double>>, x: Double): Double? {
    if (points.isEmpty()) return null
    if (x <= points.first().first) return points.first().second
    for (i in 1 until points.size) {
        val (x0, y0) = points[i - 1]; val (x1, y1) = points[i]
        if (x <= x1) return if (x1 == x0) y1 else y0 + (y1 - y0) * (x - x0) / (x1 - x0)
    }
    return points.last().second
}

@Composable
private fun ModelCard(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(20.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

/** A line of the legend: its colour and words. */
@Composable
private fun Key(color: Color, text: String, bold: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 18.dp, height = if (bold) 5.dp else 3.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A figure in big type with its words below - the line a glance takes in. */
@Composable
private fun Figure(value: String, words: String, color: Color = MaterialTheme.colorScheme.primary, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = color)
        Text(words, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun de(v: Double, digits: Int = 1) = String.format(java.util.Locale.GERMANY, "%.${digits}f", v)

/**
 * The page (System L-119): the car and what Mate knows of it on top, then the three models - consumption, charging,
 * warming the battery. [car], [rates], [batteryC], [stretches] and [missPer100] from the device (given for the pictures).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VehicleModelsPage(
    car: EnergyModel.Car = VehicleModels.carOf(LocalContext.current),
    variant: String = net.prototux.aare.Settings(LocalContext.current).evVariant,
    trips: Int = net.prototux.aare.dash.DashData.energy(LocalContext.current)?.trips ?: 0,
    rates: NaviPreheat.Rates = NaviPreheat.Rates.of(LocalContext.current),
    batteryC: Double? = net.prototux.aare.dash.DashData.batteryCelsius(LocalContext.current),
    buffer: ChargeBuffer = ChargeBuffer.of(LocalContext.current),
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        VehicleHeader(car, variant, trips, rates, buffer)
        ConsumptionCard(car, trips)
        ChargeCard(car, batteryC)
        PreheatCard(car, rates, batteryC)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleHeader(car: EnergyModel.Car, variant: String, trips: Int, rates: NaviPreheat.Rates, buffer: ChargeBuffer) {
    val accent = MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(22.dp)) {
        Text(VehicleModels.carName(variant) + " · " + (car.capacityWh / 1000) + " kWh", style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.vehicle_hero), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Spacer(Modifier.height(14.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun chip(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, color = accent,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 6.dp))
            chip(if (car.curve != null && trips > 0) stringResource(R.string.vehicle_fact_trips, trips) else stringResource(R.string.vehicle_fact_physics))
            buffer.missPer100?.let { chip(stringResource(R.string.vehicle_fact_hits, de(it), buffer.stretches)) }
            val learned = rates.learnedCount()
            chip(if (learned > 0) stringResource(R.string.vehicle_fact_heat, de(rates.at(car.outsideCelsius.toDouble()), 2), learned)
                else stringResource(R.string.vehicle_fact_heat_start))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConsumptionCard(car: EnergyModel.Car, trips: Int) {
    var kmh by remember { mutableFloatStateOf(120f) }
    val now = car.outsideCelsius.toDouble().roundToInt().toDouble()
    val cold = minOf(0.0, now - 10); val warm = maxOf(20.0, now + 10)
    val main = MaterialTheme.colorScheme.primary
    val coldC = Color(0xFF3D8BD9); val warmC = Color(0xFFE0A030)
    fun line(c: Double) = VehicleModels.SPEEDS.map { it to VehicleModels.kwh100(car, it, c) }
    val lines = listOf(ChartLine(line(warm), warmC), ChartLine(line(cold), coldC), ChartLine(line(now), main, bold = true))
    val top = (lines.flatMap { l -> l.points.map { it.second } }.maxOrNull() ?: 30.0).let { Math.ceil(it / 5) * 5 }
    val at = VehicleModels.kwh100(car, kmh.toDouble())
    ModelCard(stringResource(R.string.vehicle_cons_title)) {
        Row {
            Figure(de(at) + " kWh", stringResource(R.string.vehicle_cons_per100, kmh.roundToInt()), modifier = Modifier.weight(1f))
            Figure(VehicleModels.rangeKm(car, at).roundToInt().toString() + " km", stringResource(R.string.vehicle_cons_range), modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        ModelChart(lines, 50.0..160.0, 10.0..top, listOf(60.0, 80.0, 100.0, 120.0, 140.0, 160.0), (10..top.toInt() step 5).map { it.toDouble() },
            { "${it.roundToInt()}" }, { "${it.roundToInt()}" }, marker = kmh.toDouble())
        Text(stringResource(R.string.vehicle_axis_cons), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(kmh, { kmh = (it / 5).roundToInt() * 5f }, valueRange = 50f..160f)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Key(main, stringResource(R.string.vehicle_temp_now, now.roundToInt()), bold = true)
            Key(coldC, "${cold.roundToInt()} °C"); Key(warmC, "${warm.roundToInt()} °C")
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Figure("+" + VehicleModels.windPercent(car, kmh.toDouble()).roundToInt() + " %", stringResource(R.string.vehicle_cons_wind), MaterialTheme.colorScheme.tertiary)
            val c = (VehicleModels.kwh100(car, kmh.toDouble(), cold) / at - 1) * 100
            Figure("%+d %%".format(c.roundToInt()), stringResource(R.string.vehicle_cons_cold, cold.roundToInt()), MaterialTheme.colorScheme.tertiary)
        }
        Spacer(Modifier.height(10.dp))
        Note(when {
            car.curve != null -> stringResource(R.string.vehicle_cons_source_idmate, trips, now.roundToInt())
            car.consumptionKwh100 != null -> stringResource(R.string.vehicle_cons_source_physics, de(car.consumptionKwh100))
            else -> stringResource(R.string.vehicle_cons_source_plain)
        })
        if (car.curve != null && Math.abs(car.recentFactor - 1) >= 0.02)
            Note(stringResource(R.string.vehicle_cons_recent, ((car.recentFactor - 1) * 100).roundToInt()))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChargeCard(car: EnergyModel.Car, batteryNow: Double?) {
    var bc by remember { mutableFloatStateOf((batteryNow ?: 10.0).toFloat().coerceIn(-5f, 30f)) }
    val main = MaterialTheme.colorScheme.primary
    val warmC = Color(0xFF2EA86B); val coldC = Color(0xFF3D8BD9)
    fun line(c: Double) = VehicleModels.LEVELS.map { it to VehicleModels.chargeKw(car, VehicleModels.CHARGER_KW, it, c) }
    val lines = listOf(ChartLine(line(25.0), warmC, dashed = true), ChartLine(line(5.0), coldC, dashed = true), ChartLine(line(bc.toDouble()), main, bold = true))
    val warmMin = VehicleModels.chargeMinutes(car, 25.0); val coldMin = VehicleModels.chargeMinutes(car, 5.0)
    val nowMin = VehicleModels.chargeMinutes(car, bc.toDouble())
    ModelCard(stringResource(R.string.vehicle_charge_title)) {
        Row {
            Figure("${nowMin.roundToInt()} min", stringResource(R.string.vehicle_charge_time, VehicleModels.FROM_PCT.toInt(), VehicleModels.TO_PCT.toInt(), bc.roundToInt()), modifier = Modifier.weight(1f))
            Figure("${VehicleModels.chargeKw(car, VehicleModels.CHARGER_KW, 20.0, bc.toDouble()).roundToInt()} kW", stringResource(R.string.vehicle_charge_peak), modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        ModelChart(lines, 0.0..100.0, 0.0..220.0, listOf(0.0, 20.0, 40.0, 60.0, 80.0, 100.0), listOf(0.0, 50.0, 100.0, 150.0, 200.0),
            { "${it.roundToInt()} %" }, { "${it.roundToInt()}" })
        Text(stringResource(R.string.vehicle_axis_charge, VehicleModels.CHARGER_KW), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(bc, { bc = it.roundToInt().toFloat() }, valueRange = -5f..30f)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Key(main, stringResource(R.string.vehicle_battery_at, bc.roundToInt()), bold = true)
            Key(warmC, stringResource(R.string.vehicle_charge_warm, warmMin.roundToInt()))
            Key(coldC, stringResource(R.string.vehicle_charge_cold, coldMin.roundToInt()))
        }
        Spacer(Modifier.height(10.dp))
        Note(stringResource(R.string.vehicle_charge_source, car.capacityWh / 1000, NaviPreheat.FULL_POWER_C.roundToInt()))
    }
}

@Composable
private fun PreheatCard(car: EnergyModel.Car, rates: NaviPreheat.Rates, batteryNow: Double?) {
    var bc by remember { mutableFloatStateOf((batteryNow?.takeIf { it < NaviPreheat.FULL_POWER_C - NaviPreheat.CLOSE_C } ?: VehicleModels.EXAMPLE_BATTERY_C).toFloat().coerceIn(-5f, 18f)) }
    val out = car.outsideCelsius.toDouble()
    val rate = rates.at(out)
    val heat = VehicleModels.heat(car, bc.toDouble(), rate)
    val main = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.outline
    val saveC = Color(0xFF2EA86B)
    ModelCard(stringResource(R.string.vehicle_heat_title)) {
        val learned = rates.learnedCount()
        Note(if (learned > 0) stringResource(R.string.vehicle_heat_rate, de(rate, 2), out.roundToInt(), learned)
            else stringResource(R.string.vehicle_heat_rate_start, de(rate, 2)))
        Spacer(Modifier.height(10.dp))
        val pick = heat.pick
        val vw = heat.vw
        if (pick == null) Note(stringResource(R.string.vehicle_heat_none, bc.roundToInt()))
        else {
            Row {
                Figure("${pick.targetC.roundToInt()} °C", stringResource(R.string.vehicle_heat_pick, pick.minutes.roundToInt(), de(pick.kwh)), modifier = Modifier.weight(1f))
                if (vw != null && vw !== pick)
                    Figure(VW_TEXT, stringResource(R.string.vehicle_heat_vw, vw.minutes.roundToInt(), de(vw.kwh)), dim, Modifier.weight(1f))
            }
            if (vw != null && vw !== pick) {
                Spacer(Modifier.height(6.dp))
                val slower = (vw.saves - pick.saves).coerceAtLeast(0.0)
                Text(stringResource(R.string.vehicle_heat_saves, (vw.minutes - pick.minutes).roundToInt(), de(vw.kwh - pick.kwh),
                    if (slower < 0.5) stringResource(R.string.vehicle_heat_same) else stringResource(R.string.vehicle_heat_slower, slower.roundToInt())),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(12.dp))
        // each target: warming (bar) and what it saves at the charger (green), Mate's pick marked, VW's named
        val longest = heat.weighed.maxOfOrNull { maxOf(it.minutes, it.saves) }?.coerceAtLeast(1.0) ?: 1.0
        heat.weighed.forEach { w ->
            val isPick = w === pick
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${w.targetC.roundToInt()} °C", style = MaterialTheme.typography.labelLarge, fontWeight = if (isPick) FontWeight.Bold else FontWeight.Normal,
                    color = if (isPick) main else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(52.dp))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth((w.minutes / longest).toFloat().coerceIn(0.02f, 1f)).height(10.dp).clip(CircleShape)
                        .background(if (isPick) main else dim.copy(alpha = 0.6f)))
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.fillMaxWidth((w.saves.coerceAtLeast(0.0) / longest).toFloat().coerceIn(0.02f, 1f)).height(6.dp).clip(CircleShape)
                        .background(saveC.copy(alpha = if (isPick) 1f else 0.5f)))
                }
                Column(Modifier.padding(start = 12.dp).width(132.dp)) {
                    Text(stringResource(R.string.vehicle_heat_row, w.minutes.roundToInt()) + if (w.targetC == VehicleModels.VW_C) " · VW" else "",
                        style = MaterialTheme.typography.labelMedium, color = if (isPick) main else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.vehicle_heat_row_saves, w.saves.roundToInt()), style = MaterialTheme.typography.labelMedium, color = saveC)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Key(main, stringResource(R.string.vehicle_heat_key_warm), bold = true); Key(saveC, stringResource(R.string.vehicle_heat_key_saves))
        }
        Slider(bc, { bc = it.roundToInt().toFloat() }, valueRange = -5f..18f)
        Note(stringResource(R.string.vehicle_heat_example, bc.roundToInt(), VehicleModels.CHARGER_KW, VehicleModels.HEAT_FROM_PCT.toInt(), VehicleModels.TO_PCT.toInt(), out.roundToInt()))
    }
}

private val VW_TEXT = "${VehicleModels.VW_C.roundToInt()} °C"
