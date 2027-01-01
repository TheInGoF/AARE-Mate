// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import net.prototux.aare.R

/** The track as a line, north up: the best lap (or the way so far), coloured from its slowest to its fastest place, and the car. */
@Composable
internal fun TrackLine(view: TrackView, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(20.dp)).background(Mate.surface).padding(16.dp)) {
        val line = view.line
        if (line.size < 3) {
            Text(stringResource(R.string.track_line_empty), style = MaterialTheme.typography.bodyMedium, color = Mate.textDim, modifier = Modifier.align(Alignment.Center))
            return@Box
        }
        val drawn = remember(line) { DrawnLine(line) }
        // from little above the ground to the accent, by day and by night (the ground itself may be see-through)
        val slow = lerp(Mate.surface.compositeOver(Mate.cardSolid), Mate.text, 0.28f); val fast = Mate.accent; val car = Mate.text; val ring = Mate.surface
        Canvas(Modifier.matchParentSize().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 44.dp)) {
            val s = drawn.scale(size.width, size.height)
            fun at(x: Double, y: Double) = Offset((size.width / 2 + (x - drawn.midX) * s).toFloat(), (size.height / 2 - (y - drawn.midY) * s).toFloat())
            val w = 9.dp.toPx()
            for (i in 1 until line.size) if (!drawn.gap(i))
                drawLine(lerp(slow, fast, drawn.share(i)), at(drawn.x[i - 1], drawn.y[i - 1]), at(drawn.x[i], drawn.y[i]), w, StrokeCap.Round)
            view.here?.takeIf { view.running }?.let { h ->
                val (x, y) = drawn.plane.of(h.lat, h.lon); val c = at(x, y)
                drawCircle(ring, 15.dp.toPx(), c); drawCircle(car, 11.dp.toPx(), c)
            }
        }
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            Text(kmh(drawn.vMin), style = MaterialTheme.typography.labelMedium, color = Mate.textDim)
            Box(Modifier.width(160.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(Brush.horizontalGradient(listOf(slow, fast))))
            Text(kmh(drawn.vMax) + " km/h", style = MaterialTheme.typography.labelMedium, color = Mate.textDim)
        }
    }
}

/** The line in metres around its first place. */
internal class DrawnLine(private val line: List<TrackPoint>) {
    val plane = GeoPlane(line.first())
    val x = DoubleArray(line.size); val y = DoubleArray(line.size)
    val vMin = line.minOf { it.v }; val vMax = line.maxOf { it.v }
    init { line.forEachIndexed { i, p -> plane.of(p.lat, p.lon).let { (e, n) -> x[i] = e; y[i] = n } } }
    val midX = (x.min() + x.max()) / 2; val midY = (y.min() + y.max()) / 2
    fun scale(w: Float, h: Float): Double = minOf(w / (x.max() - x.min()).coerceAtLeast(20.0), h / (y.max() - y.min()).coerceAtLeast(20.0))
    fun share(i: Int): Float = if (vMax - vMin < 1) 1f else (((line[i - 1].v + line[i].v) / 2 - vMin) / (vMax - vMin)).toFloat().coerceIn(0f, 1f)
    /** No position for a stretch: nothing drawn across it. */
    fun gap(i: Int): Boolean = line[i].d - line[i - 1].d > 400
}
