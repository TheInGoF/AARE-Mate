// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.theme

import kotlin.math.pow

/**
 * The contrast colour the driver picks (System L-137): a hue to go with the car's paint or its ambient light.
 * Whatever is picked stays as bright as Mate's own teal has to be: [fit] lifts a colour until it stands out on
 * the dark screen and dark writing reads on it. Colours are 0xRRGGBB, nothing here needs Android.
 */
object MateAccent {
    /** The colour of the resources: nothing is replaced. */
    const val DEFAULT = "teal"

    /** The white at the left end of the slider. */
    const val WHITE = "white"

    /** The part of the slider that is white, as in the car's own ambient light slider; the rainbow follows. */
    const val WHITE_PART = 0.06

    /** The least brightness (relative luminance, 0-1): 8:1 against the screen's ground, 7:1 for dark writing on it. */
    const val MIN_LUMINANCE = 0.42

    /** The picked colour as drawn, or null for Mate's own (and for a key that says nothing). */
    fun of(key: String?): Int? = when {
        key == null || key == DEFAULT -> null
        key == WHITE -> 0xFFFFFF
        key.startsWith("hue:") -> key.substring(4).toIntOrNull()?.let { fit(hue(it)) }
        else -> null
    }

    /** The key of a place on the slider, 0 (left, white) to 1 (right, red again). Only the colour, no brightness. */
    fun keyAt(pos: Double): String {
        val p = pos.coerceIn(0.0, 1.0)
        return if (p < WHITE_PART) WHITE else "hue:" + ((p - WHITE_PART) / (1 - WHITE_PART) * 360).toInt().coerceIn(0, 359)
    }

    /** Where a key sits on the slider; Mate's own teal sits at its hue. */
    fun position(key: String?): Double = when {
        key == WHITE -> WHITE_PART / 2
        key != null && key.startsWith("hue:") -> WHITE_PART + (key.substring(4).toIntOrNull() ?: TEAL_HUE).coerceIn(0, 359) / 360.0 * (1 - WHITE_PART)
        else -> WHITE_PART + TEAL_HUE / 360.0 * (1 - WHITE_PART)
    }

    /** The colour drawn at a place on the slider: what picking it gives. */
    fun at(pos: Double): Int = of(keyAt(pos)) ?: 0xFFFFFF

    private const val TEAL_HUE = 165

    /** The full colour of a hue in degrees (red 0, green 120, blue 240). */
    fun hue(deg: Int): Int {
        val h = ((deg % 360) + 360) % 360 / 60.0
        val x = (255 * (1 - kotlin.math.abs(h % 2 - 1))).toInt()
        val (r, g, b) = when (h.toInt()) { 0 -> Triple(255, x, 0); 1 -> Triple(x, 255, 0); 2 -> Triple(0, 255, x); 3 -> Triple(0, x, 255); 4 -> Triple(x, 0, 255); else -> Triple(255, 0, x) }
        return (r shl 16) or (g shl 8) or b
    }

    /** [rgb] lifted towards white until it is bright enough; a bright colour stays as it is. */
    fun fit(rgb: Int): Int {
        var c = rgb and 0xFFFFFF
        var steps = 0
        while (luminance(c) < MIN_LUMINANCE && steps++ < 100) c = mix(c, 0xFFFFFF, 0.04)
        return c
    }

    /** The dark step of the colour behind a picked tile: mostly [ground], a little of the colour. */
    fun container(rgb: Int, ground: Int): Int = mix(ground, rgb, 0.22)

    /** The colour for a light screen: lowered until white writing reads on it and it reads on white (4.5:1). */
    fun deep(rgb: Int): Int {
        var c = rgb and 0xFFFFFF
        var steps = 0
        while (contrast(c, 0xFFFFFF) < 4.5 && steps++ < 100) c = mix(c, 0x000000, 0.04)
        return c
    }

    fun luminance(rgb: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(rgb shr 16 and 0xFF) + 0.7152 * ch(rgb shr 8 and 0xFF) + 0.0722 * ch(rgb and 0xFF)
    }

    /** The contrast of two colours as WCAG counts it, 1-21. */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a); val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun mix(a: Int, b: Int, t: Double): Int {
        fun ch(shift: Int): Int { val x = a shr shift and 0xFF; val y = b shr shift and 0xFF; return (x + (y - x) * t).toInt().coerceIn(0, 255) }
        // at least one step towards b, or a colour close to it would never arrive
        val m = (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        return if (m == a && a != b) b else m
    }
}
