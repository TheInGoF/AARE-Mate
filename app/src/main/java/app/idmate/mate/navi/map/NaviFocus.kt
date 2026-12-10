// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

/**
 * Navi I-114 (10.12.2026: "Problem in der geteilten Ansicht, 2/3 Navi, 1/3 Podcast, dass der Navigationspfeil hinter dem
 * Reiseplan-Feld ist"): where the camera holds the car while guiding, so that the tiles at the bottom left (speed, arrival)
 * do not cover it. The camera holds the car in the middle of the width and in the middle of what lies below [FOCUS_TOP];
 * in a split the map is narrow and that spot lies under the tiles. Then the car goes beside the tiles where the map has
 * room to their right, above them where it has none (a quarter). All in dp of the map.
 */
internal object NaviFocus {
    /** What the camera's padding gets beside its top: [start] moves the car right, [bottom] moves it up. */
    data class Pad(val start: Float, val bottom: Float)
    val NONE = Pad(0f, 0f)

    /** Clear map between the car and the tiles. */
    private const val GAP = 16f
    /** The map the car keeps to its right when it stands beside the tiles (the way ahead bends right too). */
    private const val ROOM = 72f
    /** The arrow lies on the road (tilted): about this much of its size in height. */
    private const val LYING = 0.75f
    /** The least height the camera keeps between its top and bottom padding. */
    private const val STRIP = 48f

    /**
     * The padding for a map of [width] x [height] whose tiles reach to [tilesRight] from the left and up to [tilesTop]
     * from the top (0 x 0: no tiles shown).
     */
    fun pad(width: Float, height: Float, tilesRight: Float, tilesTop: Float): Pad {
        if (width <= 0f || height <= 0f || tilesRight <= 0f || tilesTop >= height) return NONE
        val half = ARROW.value / 2
        val x = width / 2
        val y = (height + FOCUS_TOP.value) / 2
        val covered = x - half < tilesRight + GAP && y + half * LYING > tilesTop - GAP
        if (!covered) return NONE
        // beside the tiles: the car's middle at least this far right
        val besideX = tilesRight + GAP + half
        if (besideX + half + ROOM <= width) return Pad(start = 2 * besideX - width, bottom = 0f)
        // above them: its middle at most this far down - never above the top of where the car may stand, and the camera
        // keeps a strip of the map to look at (top and bottom together never take the whole height)
        val aboveY = (tilesTop - GAP - half * LYING).coerceAtLeast(FOCUS_TOP.value + STRIP / 2)
        return Pad(start = 0f, bottom = (height + FOCUS_TOP.value - 2 * aboveY).coerceIn(0f, (height - FOCUS_TOP.value - STRIP).coerceAtLeast(0f)))
    }

    /** Where the car's middle stands with [pad] on a map of [width] x [height] (for the pictures and the tests). */
    fun at(width: Float, height: Float, pad: Pad): Pair<Float, Float> =
        (width + pad.start) / 2 to (height + FOCUS_TOP.value - pad.bottom) / 2

    /** The padding in use glides to the one wanted, [DP_PER_S] at most: the map does not jump when a tile grows a line. */
    fun glide(now: Float, want: Float, dtMs: Long): Float {
        val step = DP_PER_S * dtMs.coerceIn(0, 200) / 1000f
        return if (kotlin.math.abs(want - now) <= step) want else now + step * kotlin.math.sign(want - now)
    }
    private const val DP_PER_S = 320f
}
