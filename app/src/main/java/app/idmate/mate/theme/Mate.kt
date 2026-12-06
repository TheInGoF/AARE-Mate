// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.theme

import android.content.Context
import android.content.res.Resources
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.sp
import net.prototux.aare.R

/**
 * The colours of Mate, read from res/values/mate_colors.xml: the one place they are set. Nothing in the car
 * screen names a colour value of its own - another theme is another set of these resources.
 */
object Mate {
    /**
     * The ladder of text sizes of Mate's bar and pop-ups (O151): one size for one kind of text, a title larger than
     * the text below it, nothing smaller than [caption]. They are drawn [net.prototux.aare.Settings.SHELL_BASE]
     * times larger and then equal the car screen's own ladder (ui/theme/CarTheme: 18, 22, 24, 28, 36).
     */
    val caption = 14.sp     // a second line, a time, a count
    val body = 17.sp        // names, labels, what one reads and taps
    val heading = 19.sp     // a button's word, a line that leads a card
    val title = 22.sp       // what a card or a page is about
    val display = 28.sp     // the one large thing: what is being typed, a distance

    private var res: Resources? = null
    private val cache = HashMap<Int, Color>()

    /** Call before the first colour is read, and again when the resources change (another theme, night). */
    fun init(context: Context) {
        res = context.applicationContext.resources
        cache.clear()
        dayCache.clear()
    }

    /**
     * Night on the car's screen (System L-139): Mate's own surfaces are dark; by day they are light - each colour then
     * read from its twin mate_day_<name>, where there is one. A state: what is drawn follows the change at once.
     */
    var night: Boolean by mutableStateOf(true)

    private val dayCache = HashMap<Int, Color>()
    // looking a resource up by its name is slow (seconds for all at a cold start): each name once per run, kept over [init]
    private val twins = HashMap<Int, Int>()
    private val karteIds = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private fun c(id: Int): Color {
        if (night) return cache.getOrPut(id) { Color(res!!.getColor(id, null)) }
        return dayCache.getOrPut(id) {
            val r = res!!
            @Suppress("DiscouragedApi")
            val twin = twins.getOrPut(id) { r.getIdentifier(r.getResourceEntryName(id).replaceFirst("mate_", "mate_day_"), "color", r.getResourcePackageName(id)) }
            Color(r.getColor(if (twin != 0) twin else id, null))
        }
    }

    /**
     * The contrast colour the driver picked (System L-137), 0xRRGGBB already lifted by [MateAccent.fit]; null = the
     * resources' own. A state: what is drawn with [accent] follows a new choice at once.
     */
    private var picked: Int? by mutableStateOf(null)

    /** The driver's choice by its key in [MateAccent.choices]. */
    fun pick(key: String?) { picked = MateAccent.of(key) }

    private fun rgb(c: Int): Color = Color(0xFF000000.toInt() or c)

    /** The contrast colour on a light screen (the car's own apps by day): dark enough to read on white. */
    val accentDeep: Color? get() = picked?.let { rgb(MateAccent.deep(it)) }

    /**
     * A logo of Mate in the picked colour (System L-138): a copy with its teal replaced; the picture itself when
     * nothing is picked.
     */
    fun logo(icon: android.graphics.Bitmap?): android.graphics.Bitmap? {
        val accent = picked ?: return icon
        if (icon == null) return null
        val w = icon.width; val h = icon.height
        val px = IntArray(w * h)
        icon.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) { val p = px[i]; if (p ushr 24 != 0) px[i] = (p and 0xFF000000.toInt()) or MateAccent.tint(p and 0xFFFFFF, accent) }
        return android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
    }

    /**
     * The contrast colour on a map (System I-166): the picked one - by day its dark step, so it shows on the light
     * map - or [own], the tone the map had before, when nothing is picked.
     */
    fun onMap(night: Boolean, own: Color): Color = picked?.let { rgb(if (night) it else MateAccent.deep(it)) } ?: own

    /** True while the driver's own colour replaces the resources'. */
    val accentPicked: Boolean get() = picked != null

    /**
     * A colour of Mate Navi's map by its key in assets/navi/map-style-v4.json ("autobahn", "water" ...): mate_karte_<key>
     * by day, mate_karte_nacht_<key> by night - the block generated from IDmate's map (projekt/werkzeuge/navi-stil.mjs).
     */
    fun karte(context: Context, key: String, night: Boolean): Color? {
        val r = context.resources
        @Suppress("DiscouragedApi")
        val name = "mate_karte_" + (if (night) "nacht_" else "") + key
        val id = karteIds.getOrPut(name) { r.getIdentifier(name, "color", context.packageName) }
        return if (id == 0) null else Color(r.getColor(id, null))
    }

    val bg: Color get() = c(R.color.mate_bg)
    val bgLow: Color get() = c(R.color.mate_bg_low)
    val surface: Color get() = c(R.color.mate_surface)
    val surfaceHigh: Color get() = c(R.color.mate_surface_high)
    val line: Color get() = c(R.color.mate_line)
    val text: Color get() = c(R.color.mate_text)
    val textDim: Color get() = c(R.color.mate_text_dim)
    val textSoft: Color get() = c(R.color.mate_text_soft)
    val textFaint: Color get() = c(R.color.mate_text_faint)
    val accent: Color get() = picked?.let { rgb(if (night) it else MateAccent.deep(it)) } ?: c(R.color.mate_accent)
    val onAccent: Color get() = picked?.let { if (night) rgb(MateAccent.on(it)) else Color.White } ?: c(R.color.mate_on_accent)
    val accentContainer: Color get() = picked?.let { rgb(if (night) MateAccent.container(it, res!!.getColor(R.color.mate_bg, null) and 0xFFFFFF) else MateAccent.container(it, 0xFFFFFF)) } ?: c(R.color.mate_accent_container)
    /** Writing, arrows and numbers on [accentContainer]: the picked colour where it reads there, else nearer the screen's writing (Navi I-102). */
    val onAccentContainer: Color get() = picked?.let {
        val ground = if (night) res!!.getColor(R.color.mate_bg, null) and 0xFFFFFF else 0xFFFFFF
        val fg = if (night) it else MateAccent.deep(it)
        rgb(MateAccent.onContainer(fg, MateAccent.container(it, ground), text.toArgb() and 0xFFFFFF))
    } ?: accent
    val plate: Color get() = c(R.color.mate_plate)
    val scrim: Color get() = c(R.color.mate_scrim)
    val scrimSwitcher: Color get() = c(R.color.mate_scrim_switcher)
    val cardSolid: Color get() = c(R.color.mate_card_solid)
    val handle: Color get() = c(R.color.mate_handle)
    val call: Color get() = c(R.color.mate_call)
    val callEnd: Color get() = c(R.color.mate_call_end)
    val danger: Color get() = c(R.color.mate_danger)
    val mic: Color get() = c(R.color.mate_mic)
    val camera: Color get() = c(R.color.mate_camera)
    val mapLand: Color get() = c(R.color.mate_map_land)
    val routeEdge: Color get() = c(R.color.mate_route_edge)
    val routeHalo: Color get() = picked?.let { rgb(it).copy(alpha = 0x55 / 255f) } ?: c(R.color.mate_route_halo)
    val route: Color get() = picked?.let { rgb(it) } ?: c(R.color.mate_route)
    val routeAlt: Color get() = c(R.color.mate_route_alt)
    val floatEdge: Color get() = c(R.color.mate_float_edge)
    val routeAltEdge: Color get() = c(R.color.mate_route_alt_edge)
    val warn: Color get() = c(R.color.mate_warn)
    val logoPlate: Color get() = c(R.color.mate_logo_plate)
    val trafficClosed: Color get() = c(R.color.mate_traffic_closed)
    val trafficGround: Color get() = c(R.color.mate_traffic_ground)
    val signFace: Color get() = c(R.color.mate_sign_face)
    val signRing: Color get() = c(R.color.mate_sign_ring)
    val signText: Color get() = c(R.color.mate_sign_text)
}
