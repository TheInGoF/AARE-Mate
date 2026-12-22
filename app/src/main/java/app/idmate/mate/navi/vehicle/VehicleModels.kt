// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.vehicle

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
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.idmate.mate.link.DashData
import kotlin.math.roundToInt
import net.prototux.aare.R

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

    /** A flat 100 km using the planner's full calculation, including the minimum load for heating. */
    fun kwh100(car: EnergyModel.Car, kmh: Double, celsius: Double = car.outsideCelsius.toDouble()): Double =
        ChargeEnergy.pieceWh(kmh, 100_000.0, 0.0, 0.0, celsius, 0.0, car) / 1000.0

    /** Km from a full battery at [kwh100]. */
    fun rangeKm(car: EnergyModel.Car, kwh100: Double): Double = car.capacityWh / 1000.0 / kwh100 * 100.0

    /** What a head wind of [WIND_MS] adds at [kmh], in percent. */
    fun windPercent(car: EnergyModel.Car, kmh: Double): Double {
        val windy = ChargeEnergy.pieceWh(kmh, 100_000.0, 0.0, WIND_MS, null, 0.0, car)
        return (windy / 1000.0 / kwh100(car, kmh) - 1) * 100
    }

    /** Power is linear between support points. The graph and the peak must include every one of them. */
    fun chargeLine(car: EnergyModel.Car, batteryC: Double): List<Pair<Double, Double>> =
        (listOf(0.0) + car.dcTable.map { it.first }).map { it to chargeKw(car, CHARGER_KW, it, batteryC) }

    /** kW into the battery at [pct] at a charger of [kw], the battery at [batteryC] - as the planning counts it. */
    fun chargeKw(car: EnergyModel.Car, kw: Int, pct: Double, batteryC: Double): Double =
        minOf(kw * 1000.0, EnergyModel.dcCurveW(pct / 100.0 * car.capacityWh, car) * NaviPreheat.powerShare(batteryC, car.shareTable)) / 1000.0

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
        CarDataService.car(context) ?: CarDataService.modelAt(context, 50.0)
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
        val xLabels = xTicks.map { measurer.measure(xLabel(it), style) }
        val yLabels = yTicks.map { measurer.measure(yLabel(it), style) }
        val left = yLabels.maxOf { it.size.width } + 8.dp.toPx()
        val right = xLabels.last().size.width / 2f + 6.dp.toPx()
        val bottom = xLabels.maxOf { it.size.height } + 6.dp.toPx()
        val top = yLabels.maxOf { it.size.height } / 2f + 2.dp.toPx()
        val w = size.width - left - right; val h = size.height - top - bottom
        if (w <= 0f || h <= 0f) return@Canvas
        fun x(v: Double) = left + ((v - xs.start) / (xs.endInclusive - xs.start)).toFloat() * w
        fun y(v: Double) = top + h - ((v.coerceIn(ys.start, ys.endInclusive) - ys.start) / (ys.endInclusive - ys.start)).toFloat() * h
        yTicks.forEachIndexed { index, t ->
            drawLine(grid, Offset(left, y(t)), Offset(left + w, y(t)), strokeWidth = 1f)
            val m = yLabels[index]
            drawText(m, topLeft = Offset(left - m.size.width - 6.dp.toPx(), y(t) - m.size.height / 2f))
        }
        // Keep both ends legible even with a large system font or a narrow window.
        var nextLeft = 0f
        val lastLeft = x(xTicks.last()) - xLabels.last().size.width / 2f
        xTicks.forEachIndexed { index, t ->
            val m = xLabels[index]
            val start = x(t) - m.size.width / 2f
            val end = start + m.size.width + 6.dp.toPx()
            if (index == xTicks.lastIndex || (start >= nextLeft && end <= lastLeft)) {
                drawText(m, topLeft = Offset(start, top + h + 4.dp.toPx()))
                nextLeft = end
            }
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

@Composable
private fun decimal(v: Double, digits: Int = 1) =
    String.format(LocalConfiguration.current.locales[0], "%.${digits}f", v)

@Composable
private fun ModelSlider(label: String, value: Float, unit: String, range: IntRange, step: Int = 1, change: (Float) -> Unit) {
    val shown = "${value.roundToInt()} $unit"
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Text(shown, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
    Slider(value, { change((it / step).roundToInt() * step.toFloat()) },
        modifier = Modifier.semantics { contentDescription = label; stateDescription = shown },
        valueRange = range.first.toFloat()..range.last.toFloat(), steps = (range.last - range.first) / step - 1)
}

/**
 * The page (System L-119): the car and what Mate knows of it on top, then the three models - consumption, charging,
 * warming the battery. [car], [rates], [batteryC], [stretches] and [missPer100] from the device (given for the pictures).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VehicleModelsPage(
    car: EnergyModel.Car = VehicleModels.carOf(LocalContext.current),
    variant: String = net.prototux.aare.Settings(LocalContext.current).evVariant,
    trips: Int = DashData.energy(LocalContext.current)?.trips ?: 0,
    rates: NaviPreheat.Rates = NaviPreheat.Rates.of(LocalContext.current),
    batteryC: Double? = DashData.batteryCelsius(LocalContext.current),
    buffer: ChargeBuffer = ChargeBuffer.of(LocalContext.current),
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        VehicleHeader(car, variant, trips, rates, buffer)
        ConsumptionCard(car)
        ChargeCard(car, batteryC)
        PreheatCard(car, rates, batteryC)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleHeader(car: EnergyModel.Car, variant: String, trips: Int, rates: NaviPreheat.Rates, buffer: ChargeBuffer) {
    val accent = MaterialTheme.colorScheme.primary
    val capacity = decimal(car.capacityWh / 1000.0, if (car.capacityWh % 1000 == 0) 0 else 1)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(22.dp)) {
        Text(VehicleModels.carName(variant) + " · " + capacity + " kWh", style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.vehicle_hero), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Spacer(Modifier.height(14.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun chip(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, color = accent,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 6.dp))
            chip(when {
                car.curve == null -> stringResource(R.string.vehicle_fact_physics)
                trips > 0 -> pluralStringResource(R.plurals.vehicle_fact_trips, trips, trips)
                else -> stringResource(R.string.vehicle_fact_idmate)
            })
            buffer.missPer100?.let { chip(pluralStringResource(R.plurals.vehicle_fact_hits, buffer.stretches, decimal(it), buffer.stretches)) }
            val estimate = rates.estimate(car.outsideCelsius.toDouble())
            chip(if (estimate.count > 0) pluralStringResource(R.plurals.vehicle_fact_heat, estimate.count, decimal(estimate.rate, 2), estimate.count)
                else stringResource(R.string.vehicle_fact_heat_start))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConsumptionCard(car: EnergyModel.Car) {
    var kmh by rememberSaveable { mutableFloatStateOf(120f) }
    val now = car.outsideCelsius.toDouble()
    val cold = minOf(0.0, now - 10); val warm = maxOf(20.0, now + 10)
    val main = MaterialTheme.colorScheme.primary
    val coldC = Color(0xFF3D8BD9); val warmC = Color(0xFFE0A030)
    fun line(c: Double) = VehicleModels.SPEEDS.map { it to VehicleModels.kwh100(car, it, c) }
    val lines = listOf(ChartLine(line(warm), warmC), ChartLine(line(cold), coldC), ChartLine(line(now), main, bold = true))
    val low = minOf(10, lines.minOf { line -> line.points.minOf { it.second } }.toInt() / 5 * 5)
    val high = lines.maxOf { line -> line.points.maxOf { it.second } }
    val tick = maxOf(1, kotlin.math.ceil((high - low) / 30).toInt()) * 5
    val top = low + maxOf(1, kotlin.math.ceil((high - low) / tick).toInt()) * tick
    val at = VehicleModels.kwh100(car, kmh.toDouble())
    ModelCard(stringResource(R.string.vehicle_cons_title)) {
        Row {
            Figure(decimal(at) + " kWh", stringResource(R.string.vehicle_cons_per100, kmh.roundToInt()), modifier = Modifier.weight(1f))
            Figure(VehicleModels.rangeKm(car, at).roundToInt().toString() + " km", stringResource(R.string.vehicle_cons_range), modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        ModelChart(lines, 50.0..160.0, low.toDouble()..top.toDouble(), listOf(60.0, 80.0, 100.0, 120.0, 140.0, 160.0), (low..top step tick).map { it.toDouble() },
            { "${it.roundToInt()}" }, { "${it.roundToInt()}" }, marker = kmh.toDouble())
        Text(stringResource(R.string.vehicle_axis_cons), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ModelSlider(stringResource(R.string.vehicle_speed_control), kmh, "km/h", 50..160, 5) { kmh = it }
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
            car.curve != null -> stringResource(R.string.vehicle_cons_source_idmate, now.roundToInt())
            car.consumptionKwh100 != null -> stringResource(R.string.vehicle_cons_source_physics, decimal(car.consumptionKwh100))
            else -> stringResource(R.string.vehicle_cons_source_plain)
        })
        if (car.curve != null && Math.abs(car.recentFactor - 1) >= 0.02)
            Note(stringResource(R.string.vehicle_cons_recent, ((car.recentFactor - 1) * 100).roundToInt()))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChargeCard(car: EnergyModel.Car, batteryNow: Double?) {
    var bc by rememberSaveable { mutableFloatStateOf((batteryNow ?: 10.0).roundToInt().coerceIn(-5, 30).toFloat()) }
    val main = MaterialTheme.colorScheme.primary
    val warmC = Color(0xFF2EA86B); val coldC = Color(0xFF3D8BD9)
    val selected = VehicleModels.chargeLine(car, bc.toDouble())
    val peak = selected.maxBy { it.second }
    val warm = VehicleModels.chargeLine(car, 25.0)
    val top = kotlin.math.ceil(warm.maxOf { it.second } / 50).toInt() * 50
    val lines = listOf(ChartLine(warm, warmC, dashed = true), ChartLine(VehicleModels.chargeLine(car, 5.0), coldC, dashed = true),
        ChartLine(selected, main, bold = true))
    val warmMin = VehicleModels.chargeMinutes(car, 25.0); val coldMin = VehicleModels.chargeMinutes(car, 5.0)
    val nowMin = VehicleModels.chargeMinutes(car, bc.toDouble())
    ModelCard(stringResource(R.string.vehicle_charge_title)) {
        Row {
            Figure("${nowMin.roundToInt()} min", stringResource(R.string.vehicle_charge_time, VehicleModels.FROM_PCT.toInt(), VehicleModels.TO_PCT.toInt(), bc.roundToInt()), modifier = Modifier.weight(1f))
            Figure("${peak.second.roundToInt()} kW", stringResource(R.string.vehicle_charge_peak, peak.first.roundToInt()), modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        ModelChart(lines, 0.0..100.0, 0.0..top.toDouble(), listOf(0.0, 20.0, 40.0, 60.0, 80.0, 100.0), (0..top step 50).map { it.toDouble() },
            { "${it.roundToInt()} %" }, { "${it.roundToInt()}" }, marker = peak.first)
        Text(stringResource(R.string.vehicle_axis_charge, VehicleModels.CHARGER_KW), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ModelSlider(stringResource(R.string.vehicle_charge_control), bc, "°C", -5..30) { bc = it }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Key(main, stringResource(R.string.vehicle_battery_at, bc.roundToInt()), bold = true)
            Key(warmC, stringResource(R.string.vehicle_charge_warm, warmMin.roundToInt()))
            Key(coldC, stringResource(R.string.vehicle_charge_cold, coldMin.roundToInt()))
        }
        Spacer(Modifier.height(10.dp))
        val adjusted = car.dcTable != EnergyModel.dcTable(car.capacityWh, null) || car.shareTable != NaviPreheat.shareTable(null)
        Text(stringResource(if (adjusted) R.string.vehicle_charge_learned else R.string.vehicle_charge_builtin),
            style = MaterialTheme.typography.labelLarge)
        Note(stringResource(R.string.vehicle_charge_source))
    }
}

@Composable
private fun PreheatCard(car: EnergyModel.Car, rates: NaviPreheat.Rates, batteryNow: Double?) {
    var bc by rememberSaveable {
        val example = batteryNow?.takeIf { it < NaviPreheat.FULL_POWER_C - NaviPreheat.CLOSE_C } ?: VehicleModels.EXAMPLE_BATTERY_C
        mutableFloatStateOf(example.roundToInt().coerceIn(-5, 18).toFloat())
    }
    val out = car.outsideCelsius.toDouble()
    val estimate = rates.estimate(out)
    val rate = estimate.rate
    val heat = VehicleModels.heat(car, bc.toDouble(), rate)
    val main = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.outline
    val saveC = Color(0xFF2EA86B)
    ModelCard(stringResource(R.string.vehicle_heat_title)) {
        Note(when {
            estimate.count == 0 -> stringResource(R.string.vehicle_heat_rate_start, decimal(rate, 2))
            estimate.interpolated -> stringResource(R.string.vehicle_heat_interpolated, decimal(rate, 2), out.roundToInt(), estimate.count)
            else -> pluralStringResource(R.plurals.vehicle_heat_rate, estimate.count, decimal(rate, 2), out.roundToInt(), estimate.count)
        })
        ModelSlider(stringResource(R.string.vehicle_heat_control), bc, "°C", -5..18) { bc = it }
        Spacer(Modifier.height(10.dp))
        val pick = heat.pick
        val vw = heat.vw
        if (pick == null) Note(stringResource(R.string.vehicle_heat_none, bc.roundToInt()))
        else {
            Row {
                Figure("${pick.targetC.roundToInt()} °C", stringResource(R.string.vehicle_heat_pick, pick.minutes.roundToInt(), decimal(pick.kwh)), modifier = Modifier.weight(1f))
                if (vw != null && vw !== pick)
                    Figure(VW_TEXT, stringResource(R.string.vehicle_heat_vw, vw.minutes.roundToInt(), decimal(vw.kwh)), dim, Modifier.weight(1f))
            }
            if (vw != null && vw !== pick) {
                Spacer(Modifier.height(6.dp))
                val slower = (vw.saves - pick.saves).coerceAtLeast(0.0)
                Text(stringResource(R.string.vehicle_heat_saves, (vw.minutes - pick.minutes).roundToInt(), decimal(vw.kwh - pick.kwh),
                    if (slower < 0.5) stringResource(R.string.vehicle_heat_same) else stringResource(R.string.vehicle_heat_slower, slower.roundToInt())),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(12.dp))
        // each target: warming (bar) and what it saves at the charger (green), Mate's pick marked, VW's named
        val longest = heat.weighed.maxOfOrNull { maxOf(it.minutes, it.saves) }?.coerceAtLeast(1.0) ?: 1.0
        heat.weighed.forEach { w ->
            val isPick = w === pick
            val saved = w.saves.roundToInt()
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${w.targetC.roundToInt()} °C", style = MaterialTheme.typography.labelLarge, fontWeight = if (isPick) FontWeight.Bold else FontWeight.Normal,
                    color = if (isPick) main else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(52.dp))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth((w.minutes / longest).toFloat().coerceIn(0.02f, 1f)).height(10.dp).clip(CircleShape)
                        .background(if (isPick) main else dim.copy(alpha = 0.6f)))
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.fillMaxWidth(if (saved > 0) (w.saves / longest).toFloat() else 0f).height(6.dp).clip(CircleShape)
                        .background(saveC.copy(alpha = if (isPick) 1f else 0.5f)))
                }
                Column(Modifier.padding(start = 12.dp).width(132.dp)) {
                    Text(stringResource(R.string.vehicle_heat_row, w.minutes.roundToInt()) + if (w.targetC == VehicleModels.VW_C) " · VW" else "",
                        style = MaterialTheme.typography.labelMedium, color = if (isPick) main else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(when {
                        saved > 0 -> stringResource(R.string.vehicle_heat_row_saves, saved)
                        saved < 0 -> stringResource(R.string.vehicle_heat_row_extra, -saved)
                        else -> stringResource(R.string.vehicle_heat_row_even)
                    }, style = MaterialTheme.typography.labelMedium, color = if (saved > 0) main else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Key(main, stringResource(R.string.vehicle_heat_key_warm), bold = true); Key(saveC, stringResource(R.string.vehicle_heat_key_saves))
        }
        Note(stringResource(R.string.vehicle_heat_example, bc.roundToInt(), VehicleModels.CHARGER_KW, VehicleModels.HEAT_FROM_PCT.toInt(), VehicleModels.TO_PCT.toInt(), out.roundToInt()))
    }
}

private val VW_TEXT = "${VehicleModels.VW_C.roundToInt()} °C"
