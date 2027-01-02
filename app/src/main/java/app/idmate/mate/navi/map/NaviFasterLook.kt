// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import app.idmate.mate.navi.route.NaviRouteDiff
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Position
import kotlin.math.cos

/**
 * Navi L-078 (14.12.2026: "zeig mal den Routenunterschied. Also gezoomt auf den Bereich, wo die Route sich ändert …
 * diese Map, wo ich diese zwei verschiedenen Routen angezeigt bekomme"): the faster route looked at beside the guided
 * one - what the map shows then and where on the screen. The map itself is the picture (north up, on the stretch where
 * the two roads differ), the card with the two roads and the keys lies over its top right corner.
 */
internal object NaviFasterLook {
    /** The part of the map left free by the cards, as the camera's padding in dp. */
    data class Frame(val start: Float, val top: Float, val end: Float, val bottom: Float)

    /**
     * The stretch of [d], both roads, as a box with some air around - never less than [MIN_SPAN_M] across (two short
     * roads side by side would fill the screen with a few houses).
     */
    fun box(d: NaviRouteDiff.Diff): BoundingBox {
        val pts = d.oursLine + d.otherLine
        var w = pts.minOf { it.longitude }; var e = pts.maxOf { it.longitude }
        var s = pts.minOf { it.latitude }; var n = pts.maxOf { it.latitude }
        val mLat = 111_320.0; val mLon = 111_320.0 * cos(Math.toRadians((s + n) / 2)).coerceAtLeast(0.1)
        val needLon = (maxOf((e - w) * mLon * (1 + 2 * AIR), MIN_SPAN_M) - (e - w) * mLon) / 2 / mLon
        val needLat = (maxOf((n - s) * mLat * (1 + 2 * AIR), MIN_SPAN_M) - (n - s) * mLat) / 2 / mLat
        w -= needLon; e += needLon; s -= needLat; n += needLat
        return BoundingBox(w, s, e, n)
    }

    /**
     * Where the stretch is shown on a map of [width] x [height] dp. At the left stand the turn card (to [turnRight]) and
     * the tiles (to [tilesRight], from [tilesTop] down), at the top right the card of the two roads (down to
     * [cardBottom]), at the right edge [endRoom] and at the bottom [bottomRoom] are taken. The stretch goes right of the
     * left column and below the card; in a narrow split, where that leaves too little, between the cards at the top and
     * the tiles at the bottom over the whole width.
     */
    fun frame(width: Float, height: Float, turnRight: Float, tilesRight: Float, tilesTop: Float, cardBottom: Float, endRoom: Float, bottomRoom: Float): Frame {
        val beside = Frame(maxOf(turnRight, tilesRight) + GAP, cardBottom + GAP, endRoom + GAP, bottomRoom + GAP)
        if (width - beside.start - beside.end >= MIN_W && height - beside.top - beside.bottom >= MIN_H) return beside
        val between = Frame(GAP, maxOf(cardBottom, if (turnRight > 0f) NaviFocus.top(height) else 0f) + GAP, endRoom + GAP,
            maxOf(if (tilesRight > 0f) height - tilesTop else 0f, bottomRoom) + GAP)
        if (height - between.top - between.bottom >= MIN_H_NARROW) return between
        // nothing fits well: under the card, the rest as it is
        return Frame(GAP, minOf(cardBottom + GAP, height / 2), GAP, minOf(bottomRoom + GAP, height / 4))
    }

    /** The point of [line] in its middle, for a road's sign. */
    fun middle(line: List<Position>): Position = pointAt(line, NaviRouteDiff.length(line) / 2)

    private const val AIR = 0.12
    private const val MIN_SPAN_M = 1_500.0
    private const val GAP = 24f
    private const val MIN_W = 280f
    private const val MIN_H = 200f
    private const val MIN_H_NARROW = 120f
}

/**
 * "Anzeigen": the map goes to the stretch where the two roads differ. The offer's own time starts anew - the driver is
 * looking at it now (Navi L-080: left alone, it is still taken by itself).
 */
internal fun NaviScreenState.showFaster(o: app.idmate.mate.navi.guide.NaviFaster.Offer) {
    if (o.diff == null || app.idmate.mate.navi.guide.NaviKeep.faster.value !== o || session.route.value !== o.source) return
    val now = android.os.SystemClock.uptimeMillis()
    fasterLook = o; mapFollow.pause(now)
    // Navi L-088: one only told of is not taken by itself after a look either, it stays a while longer
    if (o.round?.byItself == false) app.idmate.mate.navi.guide.NaviKeep.fasterShownUntil = now + app.idmate.mate.navi.guide.NaviFarClosure.SHOWN_MS
    else app.idmate.mate.navi.guide.NaviKeep.fasterTakeAt.value = app.idmate.mate.navi.guide.NaviFaster.deadline(now)
    net.prototux.aare.DiagLog.add(if (o.round != null) "the way round a closed road: shown beside the guided route (%d min longer)".format(java.util.Locale.ROOT, o.round.moreMin)
        else "faster route: shown beside the guided one (%d min faster)".format(java.util.Locale.ROOT, o.minutes), area = "NAVI")
}

/** The look at the faster route is over (taken, put away, or the offer gone): the map follows the car again. */
internal fun NaviScreenState.closeFasterLook() {
    if (fasterLook == null) return
    fasterLook = null; fasterCardBottom = 0f; mapFollow.recenter()
}
