// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.idmate.mate.navi.vehicle.EnergyModel
import app.idmate.mate.theme.Mate
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay
import net.prototux.aare.R
import net.prototux.aare.Settings
import net.prototux.aare.host.templates.LocalCarBottomInset

/**
 * System L-156, E-068: the app "Track" in the car's app list - laps and drag values for a closed track. One press on "start",
 * everything else comes by itself; large targets and large figures, nothing to do while driving.
 */
@Composable
internal fun TrackScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { TrackRecorder.open(ctx) }
    val view by TrackRecorder.view.collectAsState()
    var load by remember { mutableIntStateOf(TrackRecorder.load(ctx)) }
    val mass = remember { EnergyModel.Car(capacityWh = 0, socPercent = 0.0, gtx = Settings(ctx).evVariant == "gtx").massKg.toInt() }
    // the lap's clock runs on between two positions
    var now by remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(view.running) { while (view.running) { now = TrackRecorder.now(); delay(100) } }
    TrackContent(view, now, mass, load, modifier,
        onStart = { TrackRecorder.start(ctx) }, onStop = { TrackRecorder.stop() },
        onLoad = { TrackRecorder.setLoad(ctx, it); load = TrackRecorder.load(ctx) }, onClear = { TrackRecorder.clear(ctx) })
}

@Composable
internal fun TrackContent(view: TrackView, now: Double, mass: Int, load: Int, modifier: Modifier, onStart: () -> Unit, onStop: () -> Unit,
    onLoad: (Int) -> Unit, onClear: () -> Unit, startWithDrag: Boolean = false) {
    var drag by rememberSaveable { mutableStateOf(startWithDrag) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = LocalCarBottomInset.current + 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TrackButton(stringResource(R.string.track_tab_laps), !drag, Modifier.weight(1f)) { drag = false }
                TrackButton(stringResource(R.string.track_tab_drag), drag, Modifier.weight(1f)) { drag = true }
                if (view.running) TrackButton(stringResource(R.string.track_stop), true, Modifier.weight(1f), Mate.callEnd, Color.White, onStop)
                else TrackButton(stringResource(R.string.track_start), true, Modifier.weight(1f), Mate.call, Color.White, onStart)
            }
            if (!view.running) Text(stringResource(R.string.track_closed_only), style = MaterialTheme.typography.bodyMedium, color = Mate.warn)
            Live(view)
            if (drag) DragPanel(view, wide) else LapPanel(view, now, wide)
            if (!view.running) Setup(mass, load, view.dragBest.isNotEmpty(), onLoad, onClear)
        }
    }
}

/** Speed, power at the road and acceleration, as they are. */
@Composable
private fun Live(view: TrackView) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val m = Modifier.weight(1f)
        Figure(stringResource(R.string.track_speed), view.speedKmh?.takeIf { view.running }?.let { num("%.0f", it) } ?: DASH, "km/h", m)
        Figure(stringResource(R.string.track_power), view.powerKw?.takeIf { view.running }?.let { num("%.0f", it) } ?: DASH, "kW", m)
        Figure(stringResource(R.string.track_power_peak), view.peakKw.takeIf { it >= 1 }?.let { num("%.0f", it) } ?: DASH, "kW", m)
        Figure(stringResource(R.string.track_g), view.g?.takeIf { view.running }?.let { num("%.2f", it) } ?: DASH, "g", m)
    }
}

@Composable
private fun LapPanel(view: TrackView, now: Double, wide: Boolean) {
    val times: @Composable (Modifier) -> Unit = { m -> Column(m, verticalArrangement = Arrangement.spacedBy(12.dp)) { LapTimes(view, now) } }
    val line: @Composable (Modifier) -> Unit = { m -> TrackLine(view, m) }
    if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) { times(Modifier.weight(1f)); line(Modifier.weight(1f).heightIn(min = 340.dp)) }
    else { times(Modifier.fillMaxWidth()); line(Modifier.fillMaxWidth().heightIn(min = 300.dp)) }
}

@Composable
private fun LapTimes(view: TrackView, now: Double) {
    val since = view.lapSince
    Card {
        val running = view.running && since != null
        Text(stringResource(R.string.track_lap_now, view.laps.size + 1), style = MaterialTheme.typography.labelLarge, color = Mate.textDim)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(if (running) lapTime((now - since!!).coerceAtLeast(0.0), 1) else DASH, style = BIG, color = Mate.text, maxLines = 1)
            view.delta?.takeIf { running }?.let { d ->
                // a sign and a colour: readable without the colour too
                Text((if (d <= 0) "−" else "+") + num("%.1f", abs(d)), style = MIDDLE, color = if (d <= 0) Mate.accent else Mate.warn, maxLines = 1,
                    modifier = Modifier.padding(bottom = 8.dp))
            }
        }
        if (!running) Text(stringResource(when { view.running -> R.string.track_looking; else -> R.string.track_laps_hint }),
            style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Figure(stringResource(R.string.track_lap_last), view.laps.lastOrNull()?.let { lapTime(it.seconds, 2) } ?: DASH, "", Modifier.weight(1f))
        Figure(stringResource(R.string.track_lap_best), view.best?.let { lapTime(it.seconds, 2) } ?: DASH, "", Modifier.weight(1f), Mate.accent)
    }
    if (view.before != null) Text(stringResource(R.string.track_known, lapTime(view.before, 2)), style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
    if (view.laps.isNotEmpty()) Card {
        Row { for ((t, w) in listOf(R.string.track_col_lap to 0.7f, R.string.track_col_time to 1.3f, R.string.track_col_top to 1f, R.string.track_col_low to 1f, R.string.track_col_mean to 1f))
            Text(stringResource(t), Modifier.weight(w), style = MaterialTheme.typography.labelMedium, color = Mate.textDim, maxLines = 1) }
        for (l in view.laps.takeLast(SHOWN_LAPS).reversed()) Row {
            val c = if (l === view.best) Mate.accent else Mate.text
            for ((t, w) in listOf(l.number.toString() to 0.7f, lapTime(l.seconds, 2) to 1.3f, kmh(l.vMax) to 1f, kmh(l.vMin) to 1f, kmh(l.vMean) to 1f))
                Text(t, Modifier.weight(w), style = MaterialTheme.typography.titleMedium.merge(TABULAR), color = c, maxLines = 1)
        }
        Text(stringResource(R.string.track_laps_unit), style = MaterialTheme.typography.labelMedium, color = Mate.textDim)
    }
}

@Composable
private fun DragPanel(view: TrackView, wide: Boolean) {
    Text(stringResource(if (view.running) R.string.track_drag_running else R.string.track_drag_hint), style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
    for (row in DragKind.entries.chunked(if (wide) 4 else 2)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (k in row) Card(Modifier.weight(1f)) {
            val last = view.drag[k]; val best = view.dragBest[k]
            Text(dragName(k), style = MaterialTheme.typography.titleMedium, color = Mate.text, maxLines = 1)
            Text((last ?: best)?.let { dragValue(it) } ?: DASH, style = MIDDLE, color = if (last != null && last == best) Mate.accent else if (last == null) Mate.textDim else Mate.text, maxLines = 1)
            Text(best?.let { stringResource(R.string.track_drag_best, dragValue(it)) + dragExtra(it) } ?: " ", style = MaterialTheme.typography.labelMedium, color = Mate.textDim, maxLines = 1)
        }
    }
}

@Composable
private fun Setup(mass: Int, load: Int, kept: Boolean, onLoad: (Int) -> Unit, onClear: () -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.track_load, load), style = MaterialTheme.typography.titleMedium, color = Mate.text)
                Text(stringResource(R.string.track_load_hint, mass + load), style = MaterialTheme.typography.bodySmall, color = Mate.textDim)
            }
            TrackButton("−", false, Modifier.widthIn(min = 88.dp)) { onLoad(load - 25) }
            TrackButton("+", false, Modifier.widthIn(min = 88.dp)) { onLoad(load + 25) }
        }
    }
    if (kept) {
        var sure by remember { mutableStateOf(false) }
        // asks back, and takes the question back by itself
        LaunchedEffect(sure) { if (sure) { delay(6_000); sure = false } }
        TrackButton(stringResource(if (sure) R.string.track_clear_sure else R.string.track_clear), sure, Modifier.widthIn(min = 320.dp),
            Mate.danger, Color.White) { if (sure) onClear(); sure = !sure }
    }
}

// ---------------------------------------------------------------- pieces

@Composable
internal fun Card(modifier: Modifier = Modifier.fillMaxWidth(), content: @Composable () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(Mate.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun Figure(label: String, value: String, unit: String, modifier: Modifier, color: Color = Mate.text) {
    Card(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Mate.textDim, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(value, style = MIDDLE, color = color, maxLines = 1)
            if (unit.isNotEmpty()) Text(unit, style = MaterialTheme.typography.labelLarge, color = Mate.textDim, modifier = Modifier.padding(bottom = 5.dp))
        }
    }
}

@Composable
private fun TrackButton(label: String, on: Boolean, modifier: Modifier, color: Color = Mate.accent, ink: Color = Mate.onAccent, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 72.dp).clip(RoundedCornerShape(18.dp)).background(if (on) color else Mate.surfaceHigh)
        .clickable(onClick = onClick).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.titleLarge, color = if (on) ink else Mate.text, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center, maxLines = 1)
    }
}

@Composable
internal fun num(format: String, v: Double): String = String.format(LocalResources.current.configuration.locales[0], format, v)
@Composable
internal fun kmh(ms: Double): String = num("%.0f", ms * 3.6)
@Composable
private fun lapTime(s: Double, digits: Int): String = lapTime(s, digits, LocalResources.current.configuration.locales[0])

/** 83.456 s: "1:23.46" (in the locale's own decimal sign). */
internal fun lapTime(seconds: Double, digits: Int, locale: Locale): String {
    val unit = if (digits == 1) 10 else 100
    // the clock shown with tenths runs on, the finished time is rounded
    val all = if (digits == 1) (seconds * unit).toLong() else Math.round(seconds * unit)
    val minutes = all / (60 * unit)
    return String.format(locale, if (digits == 1) "%d:%04.1f" else "%d:%05.2f", minutes, (all - minutes * 60 * unit) / unit.toDouble())
}

@Composable
private fun dragName(k: DragKind): String = when (k) {
    DragKind.TO_TOP -> stringResource(R.string.track_drag_top)
    DragKind.EIGHTH -> stringResource(R.string.track_drag_eighth)
    DragKind.QUARTER -> stringResource(R.string.track_drag_quarter)
    DragKind.BRAKE -> stringResource(R.string.track_drag_brake)
    else -> stringResource(R.string.track_drag_from_to, k.from, k.to)
}

@Composable
private fun dragValue(r: DragResult): String = if (r.kind == DragKind.BRAKE) num("%.1f", r.metres) + " m" else num(if (r.seconds < 100) "%.2f" else "%.1f", r.seconds) + " s"

/** What belongs to the time: the speed at the line, the top speed. */
@Composable
private fun dragExtra(r: DragResult): String = when (r.kind) {
    DragKind.TO_TOP, DragKind.EIGHTH, DragKind.QUARTER -> " · " + num("%.0f", r.endKmh) + " km/h"
    else -> ""
}

private const val DASH = "–"
private const val SHOWN_LAPS = 8
private val TABULAR = TextStyle(fontFeatureSettings = "tnum")
private val BIG = TextStyle(fontSize = 84.sp, lineHeight = 92.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
private val MIDDLE = TextStyle(fontSize = 38.sp, lineHeight = 46.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
