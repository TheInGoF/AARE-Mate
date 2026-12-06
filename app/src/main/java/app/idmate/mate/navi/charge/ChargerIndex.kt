// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import app.idmate.mate.core.GeoMath
import android.content.Context
import kotlin.math.cos
import kotlin.math.floor
import org.maplibre.spatialk.geojson.Position

/** A fast charger: where, its highest power, how many points, who runs it. */
internal class Charger(val at: Position, val kw: Int, val points: Int, val operator: String) {
    /** The network it belongs to ([ChargeNetworks]), found once when the list is read. */
    val network: String? = ChargeNetworks.of(operator)
}

/**
 * The fast chargers (50 kW and up) of Germany and Denmark shipped with the app (assets/navi/fast-chargers.tsv, made by
 * projekt/werkzeuge/schnelllader.py from OpenStreetMap), in a grid of 0.1° cells
 * for looking up what lies near a route. Read once, on first use.
 */
internal class ChargerIndex private constructor(private val cells: Map<Long, List<Charger>>) {

    /** Chargers of at least [minKw] within [radiusM] of [p]. */
    fun near(p: Position, radiusM: Double, minKw: Int): List<Charger> {
        val dLat = radiusM / M_PER_DEG
        val dLon = radiusM / (M_PER_DEG * cos(Math.toRadians(p.latitude)))
        val out = ArrayList<Charger>()
        for (la in cell(p.latitude - dLat)..cell(p.latitude + dLat))
            for (lo in cell(p.longitude - dLon)..cell(p.longitude + dLon))
                cells[key(la, lo)]?.forEach { c -> if (c.kw >= minKw && GeoMath.metres(c.at, p) <= radiusM) out += c }
        return out
    }

    /** Every charger of at least [minKw] that [keep] takes, wherever it lies (System L-099: the driver's networks on the map). */
    fun all(minKw: Int, keep: (Charger) -> Boolean): List<Charger> = cells.values.flatMap { l -> l.filter { it.kw >= minKw && keep(it) } }

    companion object {
        private const val CELL = 0.1
        const val M_PER_DEG = 111_320.0
        @Volatile private var loaded: ChargerIndex? = null

        fun get(context: Context): ChargerIndex = loaded ?: synchronized(this) {
            loaded ?: read(context).also { loaded = it }
        }

        /**
         * Read in the background at Mate's start (System I-180, log 06.12.2026: the screen's thread held 3.3 to 4.7 s in
         * reading the list, once after each start - the navigation's screen asked for it first, on that thread).
         */
        fun warm(context: Context) {
            if (loaded != null) return
            val app = context.applicationContext
            Thread({ runCatching { get(app) } }, "charger-index").apply { priority = Thread.MIN_PRIORITY }.start()
        }

        private fun read(context: Context): ChargerIndex {
            val cells = HashMap<Long, MutableList<Charger>>()
            context.assets.open("navi/fast-chargers.tsv").bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
                    val f = line.split('\t')
                    if (f.size < 4) return@forEach
                    // runs of spaces in the register ("Söhne  GmbH") made one - the pattern only where there are some
                    // (I-180: a matcher for each of the 21 800 lines took most of the time)
                    val op = f.getOrElse(4) { "" }.trim().let { if ("  " in it || '\t' in it) it.replace(SPACES, " ") else it }
                    val c = Charger(Position(longitude = f[1].toDouble(), latitude = f[0].toDouble()), f[2].toInt(), f[3].toInt(), op)
                    cells.getOrPut(key(cell(c.at.latitude), cell(c.at.longitude))) { ArrayList() } += c
                }
            }
            return ChargerIndex(cells)
        }

        private fun cell(deg: Double) = floor(deg / CELL).toInt()
        private fun key(lat: Int, lon: Int) = (lat.toLong() shl 32) or (lon.toLong() and 0xffffffffL)

    }
}

private val SPACES = Regex("\\s+")
