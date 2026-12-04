// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.traffic.NaviTraffic.Incident
import app.idmate.mate.theme.Mate

/** The signs of the traffic's incidents (from NaviTraffic): their pictures, bitmaps for the map and words. */
internal object NaviTrafficSigns {
    /**
     * The road sign of an incident [kind] (as [TrafficSign]: the white triangle with its red edge and the picture) as a
     * bitmap [px] wide, for the map (19.11.2026: road works the route runs through drawn with their sign, not a closure's X).
     */
    @androidx.compose.runtime.Composable
    fun rememberSignImage(kind: Int, px: Int): ImageBitmap {
        val painter = androidx.compose.ui.graphics.vector.rememberVectorPainter(icon(kind))
        val density = androidx.compose.ui.platform.LocalDensity.current
        return androidx.compose.runtime.remember(kind, px, painter) {
            val img = ImageBitmap(px, px)
            val canvas = androidx.compose.ui.graphics.Canvas(img)
            val w = px.toFloat()
            androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(density, androidx.compose.ui.unit.LayoutDirection.Ltr, canvas,
                androidx.compose.ui.geometry.Size(w, w)) {
                val tri = androidx.compose.ui.graphics.Path().apply { moveTo(w / 2, w * 0.04f); lineTo(w * 0.97f, w * 0.90f); lineTo(w * 0.03f, w * 0.90f); close() }
                drawPath(tri, androidx.compose.ui.graphics.Color.White)
                drawPath(tri, androidx.compose.ui.graphics.Color(0xFFD32F2F), style = androidx.compose.ui.graphics.drawscope.Stroke(w * 0.11f,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round))
                val inner = w * 0.42f
                val dx = (w - inner) / 2; val dy = w * 0.42f
                drawContext.transform.translate(dx, dy)
                with(painter) { draw(androidx.compose.ui.geometry.Size(inner, inner),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(androidx.compose.ui.graphics.Color.Black)) }
                drawContext.transform.translate(-dx, -dy)
            }
            img
        }
    }

    /**
     * A closed road's sign (17.11.2026: "kleine X rot mit roten Rand"): a red cross in a red ring on the map's light
     * ground (dark at night), [px] wide - small, repeated along the closed stretch.
     */
    fun closedImage(px: Int, night: Boolean): ImageBitmap {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = px / 2f
        val red = Mate.trafficClosed.toArgb()
        p.color = (if (night) Mate.bg else Mate.trafficGround).toArgb()
        c.drawCircle(r, r, r - 1, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = px * 0.11f; p.color = red
        c.drawCircle(r, r, r - p.strokeWidth / 2 - 1, p)
        p.strokeWidth = px * 0.12f; p.strokeCap = Paint.Cap.ROUND
        val a = px * 0.32f; val b = px - a
        c.drawLine(a, a, b, b, p); c.drawLine(b, a, a, b, p)
        return bmp.asImageBitmap()
    }

    /**
     * An incident's kind as a sign (18.11.2026: "ein kleines Baustellenlogo ... dass dort ein Baustellenzeichen wäre, statt
     * nur ein Ausrufezeichen. Bei Gefahrenstellen kann man ruhig ein Ausrufezeichen machen").
     */
    fun icon(kind: Int): androidx.compose.ui.graphics.vector.ImageVector = when (kind) {
        9 -> ROAD_WORKS
        6 -> JAM
        // a lane closed is no closure: the road narrows (Zeichen 120), only a closed road gets the red ring (19.11.2026:
        // "Ladestops als Durchfahrtsverbot angezeigt ... die falsche Symbolzuordnung")
        7 -> NARROWS
        8 -> androidx.compose.material.icons.Icons.Rounded.Block
        1 -> ACCIDENT
        14 -> BROKEN_DOWN
        else -> androidx.compose.material.icons.Icons.Rounded.Warning
    }

    /**
     * The picture of the German sign for road works (Zeichen 123 "Arbeitsstelle"; 19.11.2026: "Eine Baustelle wird
     * normalerweise mit Bauarbeiter, mit Schippe und einem kleinen Sandberg dargestellt" - before a spanner): a worker bent
     * forward, digging with a shovel into a heap of sand on his right. Drawn here, black on the sign's white.
     */
    val ROAD_WORKS: androidx.compose.ui.graphics.vector.ImageVector by lazy {
        val black = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black)
        fun line(vararg xy: Float) = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            moveTo(xy[0], xy[1]); var i = 2; while (i < xy.size) { lineTo(xy[i], xy[i + 1]); i += 2 } }.nodes
        androidx.compose.ui.graphics.vector.ImageVector.Builder("RoadWorks", 24.dp, 24.dp, 24f, 24f).apply {
            val round = androidx.compose.ui.graphics.StrokeCap.Round
            val join = androidx.compose.ui.graphics.StrokeJoin.Round
            // the heap of sand, to the right on the ground
            addPath(androidx.compose.ui.graphics.vector.PathBuilder().apply {
                moveTo(13.6f, 21f); curveTo(15.2f, 17.4f, 17.2f, 15.6f, 19.1f, 15.6f); curveTo(21f, 15.6f, 22.4f, 17.6f, 23.4f, 21f); close() }.nodes,
                fill = black)
            // head, at the upper end of the body bent forward (19.11.2026: "Kopf vom Bauarbeiter hängt runter")
            addPath(androidx.compose.ui.graphics.vector.PathBuilder().apply {
                moveTo(12.3f, 5.6f); arcTo(1.9f, 1.9f, 0f, true, true, 16.1f, 5.6f); arcTo(1.9f, 1.9f, 0f, true, true, 12.3f, 5.6f); close() }.nodes,
                fill = black)
            // body bent forward, from the shoulders to the hip
            addPath(line(12.9f, 8.4f, 8.4f, 13.2f), stroke = black, strokeLineWidth = 3.2f, strokeLineCap = round, strokeLineJoin = join)
            // legs: one stepping forward, one back
            addPath(line(8.4f, 13.2f, 10.6f, 16.6f, 10.2f, 20.6f), stroke = black, strokeLineWidth = 2.3f, strokeLineCap = round, strokeLineJoin = join)
            addPath(line(8.4f, 13.2f, 6.6f, 16.8f, 4.4f, 20.4f), stroke = black, strokeLineWidth = 2.3f, strokeLineCap = round, strokeLineJoin = join)
            // arms down to the shovel's handle
            addPath(line(12.6f, 9.0f, 13.6f, 11.8f, 15.3f, 14.0f), stroke = black, strokeLineWidth = 1.9f, strokeLineCap = round, strokeLineJoin = join)
            // the shovel: handle from behind the hands down into the sand, the blade at its end
            addPath(line(11.6f, 9.8f, 17.6f, 16.8f), stroke = black, strokeLineWidth = 1.8f, strokeLineCap = round)
            addPath(line(16.6f, 17.6f, 18.8f, 15.6f, 20.2f, 17.6f, 18.4f, 19.6f), fill = black)
        }.build()
    }

    /**
     * The picture of Zeichen 120 "Verengte Fahrbahn", for a lane closed (TomTom's kind 7): the two edges of the road coming
     * closer from both sides and going on narrower. Black on the sign's white.
     */
    val NARROWS: androidx.compose.ui.graphics.vector.ImageVector by lazy {
        val black = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black)
        fun line(vararg xy: Float) = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            moveTo(xy[0], xy[1]); var i = 2; while (i < xy.size) { lineTo(xy[i], xy[i + 1]); i += 2 } }.nodes
        androidx.compose.ui.graphics.vector.ImageVector.Builder("Narrows", 24.dp, 24.dp, 24f, 24f).apply {
            val round = androidx.compose.ui.graphics.StrokeCap.Round
            val join = androidx.compose.ui.graphics.StrokeJoin.Round
            addPath(line(5f, 22f, 5f, 15f, 9.5f, 10f, 9.5f, 3f), stroke = black, strokeLineWidth = 2.6f, strokeLineCap = round, strokeLineJoin = join)
            addPath(line(19f, 22f, 19f, 15f, 14.5f, 10f, 14.5f, 3f), stroke = black, strokeLineWidth = 2.6f, strokeLineCap = round, strokeLineJoin = join)
        }.build()
    }

    /**
     * A car from the side, 10 x 5.4 units, its nose to the right (left when [mirror]): body, cabin and two wheels, turned
     * by [rotate] degrees about its middle, times [scale], its corner at [x], [y].
     */
    private fun androidx.compose.ui.graphics.vector.ImageVector.Builder.car(x: Float, y: Float, scale: Float = 1f, rotate: Float = 0f, mirror: Boolean = false) {
        val black = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black)
        val a = Math.toRadians(rotate.toDouble()); val c = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
        fun t(px: Float, py: Float): Pair<Float, Float> {
            val mx = (if (mirror) 10f - px else px) - 5f; val my = py - 2.7f
            return (x + (5f + mx * c - my * sn) * scale) to (y + (2.7f + mx * sn + my * c) * scale)
        }
        fun shape(pts: List<Pair<Float, Float>>) = androidx.compose.ui.graphics.vector.PathBuilder().apply {
            pts.forEachIndexed { i, (px, py) -> val (tx, ty) = t(px, py); if (i == 0) moveTo(tx, ty) else lineTo(tx, ty) }; close() }.nodes
        val body = listOf(0.4f to 2.3f, 2.4f to 2.0f, 3.4f to 0.4f, 6.8f to 0.4f, 8.0f to 2.0f, 9.6f to 2.3f, 10f to 2.8f, 10f to 4.2f,
            0f to 4.2f, 0f to 2.7f)
        addPath(shape(body), fill = black)
        listOf(2.4f, 7.6f).forEach { cx -> addPath(shape((0 until 10).map { k ->
            val w = k * Math.PI / 5; (cx + 1.15f * Math.cos(w).toFloat()) to (4.4f + 1.15f * Math.sin(w).toFloat()) }), fill = black) }
    }

    /**
     * A jam as the German sign 124 "Stau" shows it (19.11.2026: before a traffic light, which says nothing of a jam):
     * cars close behind one another, the queue going away up the sign.
     */
    val JAM: androidx.compose.ui.graphics.vector.ImageVector by lazy {
        androidx.compose.ui.graphics.vector.ImageVector.Builder("Jam", 24.dp, 24.dp, 24f, 24f).apply {
            car(11.0f, 3.6f, 1.0f); car(5.6f, 9.0f, 1.15f); car(0.2f, 14.6f, 1.3f)
        }.build()
    }

    /** An accident (19.11.2026: "dann ist das 3. Symbol = dem vierten"): two cars run into each other, a burst above. */
    val ACCIDENT: androidx.compose.ui.graphics.vector.ImageVector by lazy {
        val black = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black)
        androidx.compose.ui.graphics.vector.ImageVector.Builder("Accident", 24.dp, 24.dp, 24f, 24f).apply {
            car(0.4f, 12.6f, 1.15f, rotate = 14f); car(12.1f, 12.6f, 1.15f, rotate = -14f, mirror = true)
            // the crash: short strokes going out from where they met
            val round = androidx.compose.ui.graphics.StrokeCap.Round
            listOf(floatArrayOf(12f, 9.6f, 12f, 6.4f), floatArrayOf(9.6f, 10.2f, 8.2f, 7.6f), floatArrayOf(14.4f, 10.2f, 15.8f, 7.6f))
                .forEach { l -> addPath(androidx.compose.ui.graphics.vector.PathBuilder().apply { moveTo(l[0], l[1]); lineTo(l[2], l[3]) }.nodes,
                    stroke = black, strokeLineWidth = 1.6f, strokeLineCap = round) }
        }.build()
    }

    /** A broken-down car: a car standing, the warning triangle set up behind it. Before a car on a lift. */
    val BROKEN_DOWN: androidx.compose.ui.graphics.vector.ImageVector by lazy {
        val black = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black)
        androidx.compose.ui.graphics.vector.ImageVector.Builder("BrokenDown", 24.dp, 24.dp, 24f, 24f).apply {
            car(9.0f, 12.2f, 1.45f)
            // the warning triangle on its stand
            addPath(androidx.compose.ui.graphics.vector.PathBuilder().apply { moveTo(4.6f, 13.2f); lineTo(8.2f, 19.4f); lineTo(1.0f, 19.4f); close() }.nodes,
                stroke = black, strokeLineWidth = 1.5f, strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round)
            addPath(androidx.compose.ui.graphics.vector.PathBuilder().apply { moveTo(4.6f, 19.4f); lineTo(4.6f, 20.8f) }.nodes,
                stroke = black, strokeLineWidth = 1.2f)
        }.build()
    }

    /** An incident's kind as a short word: Stau, Unfall, Straße gesperrt ... */
    fun word(context: android.content.Context, kind: Int): String = context.getString(when (kind) {
        1 -> net.prototux.aare.R.string.traffic_accident
        6 -> net.prototux.aare.R.string.traffic_jam
        7 -> net.prototux.aare.R.string.traffic_lane_closed
        8 -> net.prototux.aare.R.string.traffic_road_closed
        9 -> net.prototux.aare.R.string.traffic_roadworks
        14 -> net.prototux.aare.R.string.traffic_broken_down
        else -> net.prototux.aare.R.string.traffic_incident
    })

    /** What is said for [i] at [metres] ahead: "Stau in 3 Kilometern, etwa 6 Minuten Verzögerung". */
    fun spoken(context: android.content.Context, i: Incident, metres: Double, kind: Int = i.kind): String {
        val where = if (metres >= 1000) context.getString(net.prototux.aare.R.string.traffic_in_km, Math.round(metres / 1000.0).toInt())
            else context.getString(net.prototux.aare.R.string.traffic_in_m, (Math.round(metres / 100.0) * 100).toInt().coerceAtLeast(100))
        val delay = i.delayS?.takeIf { it >= 60 }?.let { context.getString(net.prototux.aare.R.string.traffic_delay_say, Math.round(it / 60.0).toInt()) }
        return listOfNotNull(word(context, kind) + " " + where, delay).joinToString(", ")
    }
}

/**
 * An incident drawn like the German road sign (18.11.2026: "ein kleines Baustellenlogo ... Bei Gefahrenstellen kann man
 * ruhig ein Ausrufezeichen machen"): a white triangle with a red edge and the sign's picture in black (road works,
 * a jam, an accident, a broken-down car, "!" for any other danger), a white disc with a red ring for a closed road only (a lane closed is the triangle of
 * Zeichen 120, "Verengte Fahrbahn").
 */
@androidx.compose.runtime.Composable
internal fun TrafficSign(kind: Int, size: androidx.compose.ui.unit.Dp, modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier) {
    val red = androidx.compose.ui.graphics.Color(0xFFD32F2F)
    val closed = kind == 8
    androidx.compose.foundation.layout.Box(modifier.size(size), contentAlignment = androidx.compose.ui.Alignment.Center) {
        androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.matchParentSize()) {
            val w = this.size.minDimension
            if (closed) {
                drawCircle(androidx.compose.ui.graphics.Color.White, w / 2)
                drawCircle(red, w / 2 - w * 0.08f, style = androidx.compose.ui.graphics.drawscope.Stroke(w * 0.16f))
            } else {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w / 2, w * 0.04f); lineTo(w * 0.97f, w * 0.90f); lineTo(w * 0.03f, w * 0.90f); close()
                }
                drawPath(path, androidx.compose.ui.graphics.Color.White)
                drawPath(path, red, style = androidx.compose.ui.graphics.drawscope.Stroke(w * 0.11f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
        }
        if (!closed) {
            val inner = size * 0.42f
            if (NaviTrafficSigns.icon(kind) == androidx.compose.material.icons.Icons.Rounded.Warning)
                androidx.compose.material3.Text("!", color = androidx.compose.ui.graphics.Color.Black, fontWeight = androidx.compose.ui.text.font.FontWeight.Black,
                    fontSize = androidx.compose.ui.unit.TextUnit(size.value * 0.42f, androidx.compose.ui.unit.TextUnitType.Sp),
                    modifier = androidx.compose.ui.Modifier.padding(top = size * 0.18f))
            else androidx.compose.material3.Icon(NaviTrafficSigns.icon(kind), null, tint = androidx.compose.ui.graphics.Color.Black,
                modifier = androidx.compose.ui.Modifier.padding(top = size * 0.2f).size(inner))
        }
    }
}
