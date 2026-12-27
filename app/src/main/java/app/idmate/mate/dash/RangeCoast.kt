// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.dash

import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot

/**
 * The range area kept on land (System I-200, 26.12.2026: "Eventuell schiebt der Wind die Reichweite rauf aufs Meer").
 * IDmate cuts its area at the coast. Mate stretches it to the range of now (L-087, I-147), and the coast went along: out to
 * sea with more range, back inland with less. Now the stretched area is cut with the land, and where the water held the
 * area - not the energy - the land is taken in as far as the range carries: the coast itself, the shore behind a bay.
 */
internal object RangeCoast {
    /** Bearings in half degrees. */
    private const val BINS = 720
    /** So many bearings (4 degrees) with their edge on land at least, to count as the end of the energy. */
    private const val SPIT = 8
    /** A loop smaller than this is not drawn (as IDmate's own outline). */
    private const val MIN_LOOP_KM2 = 30.0
    /** Water anywhere this far beyond the outline (km): the area ends at the coast there, or at a river's mouth or lagoon. */
    private val BEYOND_KM = doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0)
    private const val KM_PER_DEG = 111.2
    /** More cells than this (some 2500 km across): left uncut. */
    private const val MAX_CELLS = 8_000_000L

    /**
     * [moved], the closed rings ([lon, lat]) of the area stretched by [factor] from [center], cut at the coast; [drawn] the
     * same rings as IDmate drew them around [origin]. [factor] null: bent unevenly (RangeWind), only cut. [moved] itself when nothing is left.
     */
    fun cut(moved: List<List<DoubleArray>>, drawn: List<List<DoubleArray>>, center: DoubleArray, factor: Double?, land: LandRaster,
            origin: DoubleArray = center): List<List<DoubleArray>> {
        val all = moved + drawn
        if (moved.isEmpty() || all.any { it.size < 4 }) return moved
        val k = cos(Math.toRadians(center[1]))
        // as far as the range carries on any bearing: land behind a bay may lie outside the stretched ring's box
        val reach = if (factor == null) 0.0 else moved.maxOf { r -> r.maxOf { hypot((it[0] - center[0]) * k, it[1] - center[1]) } }
        val west = minOf(all.minOf { r -> r.minOf { it[0] } }, center[0] - reach / k); val east = maxOf(all.maxOf { r -> r.maxOf { it[0] } }, center[0] + reach / k)
        val south = minOf(all.minOf { r -> r.minOf { it[1] } }, center[1] - reach); val north = maxOf(all.maxOf { r -> r.maxOf { it[1] } }, center[1] + reach)
        val g = Grid(floor(LandRaster.colOf(west)).toInt() - 4, floor(LandRaster.rowOf(north)).toInt() - 4,
            ceil(LandRaster.colOf(east)).toInt() + 4, ceil(LandRaster.rowOf(south)).toInt() + 4)
        if (g.nx.toLong() * g.ny > MAX_CELLS) return moved
        val inMoved = g.fill(moved); val inDrawn = g.fill(drawn)
        val shifted = !origin.contentEquals(center)
        val originalK = cos(Math.toRadians(origin[1]))
        val rim = if (factor != null && g.has(inDrawn, origin)) energyRim(drawn, origin, originalK, land) else null
        val keep = BooleanArray(inMoved.size)
        for (j in 0 until g.ny) for (i in 0 until g.nx) {
            val c = j * g.nx + i
            if (!land.land(g.col0 + i, g.row0 + j)) continue
            // less range than drawn: nothing beyond what was drawn; more: all of that stays in reach
            // After driving, the old outline is neither a lower nor an upper bound on the new one.
            if (!shifted && factor != null && factor < 1 && !inDrawn[c]) continue
            keep[c] = inMoved[c] || (!shifted && factor != null && factor >= 1 && inDrawn[c])
            if (keep[c] || factor == null || rim == null) continue
            // the area ended at the coast on this bearing, or the place lies on water when brought back to where IDmate drew
            // it: the water kept it out, not the energy
            val dx = LandRaster.lonOf(g.col0 + i + 0.5) - center[0]; val dy = LandRaster.latOf(g.row0 + j + 0.5) - center[1]
            val x = dx * k * KM_PER_DEG; val y = dy * KM_PER_DEG; val b = binOf(x, y)
            keep[c] = hypot(x, y) <= rim.km[b] * factor && (rim.coast[b] || !land.landAt(origin[0] + dx * k / originalK / factor, origin[1] + dy / factor))
        }
        g.connected(keep, inDrawn)
        g.closeNarrows(keep)
        g.fillHoles(keep)
        return g.outlines(keep).ifEmpty { moved }
    }

    private fun binOf(x: Double, y: Double) = floor((Math.toDegrees(atan2(x, y)) + 360.0) * 2).toInt() % BINS

    /** How far the energy carries on each bearing ([km]), and where the drawn area ends at the [coast] before that. */
    private class Rim(val km: DoubleArray, val coast: BooleanArray)

    /**
     * How far (km) the energy carries on each bearing: to the drawn area's edge where that lies on land; where it lies at
     * the coast, taken between the nearest bearings on which it does (at least to the coast).
     */
    private fun energyRim(drawn: List<List<DoubleArray>>, center: DoubleArray, k: Double, land: LandRaster): Rim {
        val far = DoubleArray(BINS)
        for (ring in drawn) for (n in 1 until ring.size) {
            val ax = (ring[n - 1][0] - center[0]) * k * KM_PER_DEG; val ay = (ring[n - 1][1] - center[1]) * KM_PER_DEG
            val bx = (ring[n][0] - center[0]) * k * KM_PER_DEG; val by = (ring[n][1] - center[1]) * KM_PER_DEG
            val steps = maxOf(1, ceil(hypot(bx - ax, by - ay) / 0.5).toInt())
            for (s in 0..steps) {
                val x = ax + (bx - ax) * s / steps; val y = ay + (by - ay) * s / steps; val b = binOf(x, y)
                far[b] = maxOf(far[b], hypot(x, y))
            }
        }
        val coast = BooleanArray(BINS) { b ->
            val a = Math.toRadians((b + 0.5) / 2)
            far[b] > 0 && BEYOND_KM.any { km ->
                !land.landAt(center[0] + (far[b] + km) * Math.sin(a) / (k * KM_PER_DEG), center[1] + (far[b] + km) * cos(a) / KM_PER_DEG) }
        }
        // an edge on land for a few bearings only, between two of coast, is a strait or a spit, not where the energy ends
        val short = (0 until BINS).filter { b ->
            var n = 0; while (n < SPIT && !coast[Math.floorMod(b - n - 1, BINS)]) n++
            var m = 0; while (m < SPIT && !coast[(b + m + 1) % BINS]) m++
            !coast[b] && n + m + 1 < SPIT
        }
        short.forEach { coast[it] = true }
        val inland = (0 until BINS).filter { !coast[it] && far[it] > 0 }
        return Rim(DoubleArray(BINS) { b ->
            if (!coast[b] || inland.isEmpty()) return@DoubleArray far[b]
            val before = inland.lastOrNull { it < b } ?: (inland.last() - BINS)
            val after = inland.firstOrNull { it > b } ?: (inland.first() + BINS)
            val a = far[Math.floorMod(before, BINS)]; val z = far[Math.floorMod(after, BINS)]
            maxOf(far[b], a + (z - a) * (b - before) / (after - before))
        }, coast)
    }

    /** A window of the land raster's cells, [col0]/[row0] its north-west cell. */
    private class Grid(val col0: Int, val row0: Int, col1: Int, row1: Int) {
        val nx = col1 - col0; val ny = row1 - row0

        fun has(cells: BooleanArray, p: DoubleArray): Boolean {
            val i = floor(LandRaster.colOf(p[0])).toInt() - col0; val j = floor(LandRaster.rowOf(p[1])).toInt() - row0
            return i in 0 until nx && j in 0 until ny && cells[j * nx + i]
        }

        /** The cells whose middle lies in one of [rings]. */
        fun fill(rings: List<List<DoubleArray>>): BooleanArray {
            val out = BooleanArray(nx * ny)
            for (ring in rings) {
                val cross = arrayOfNulls<ArrayList<Double>>(ny)
                for (n in ring.indices) {
                    val a = ring[n]; val b = ring[(n + 1) % ring.size]
                    val ax = LandRaster.colOf(a[0]) - col0; val ay = LandRaster.rowOf(a[1]) - row0
                    val bx = LandRaster.colOf(b[0]) - col0; val by = LandRaster.rowOf(b[1]) - row0
                    for (j in maxOf(0, ceil(minOf(ay, by) - 0.5).toInt()) until minOf(ny, ceil(maxOf(ay, by) - 0.5).toInt()))
                        (cross[j] ?: ArrayList<Double>().also { cross[j] = it }) += ax + (j + 0.5 - ay) * (bx - ax) / (by - ay)
                }
                for (j in 0 until ny) {
                    val c = cross[j]?.apply { sort() } ?: continue
                    for (n in 0 until c.size - 1 step 2)
                        for (i in maxOf(0, ceil(c[n] - 0.5).toInt()) until minOf(nx, ceil(c[n + 1] - 0.5).toInt())) out[j * nx + i] = true
                }
            }
            return out
        }

        /** Of [cells] only those joined over land with one of [from] stay; one cell of water between is a bridge. */
        fun connected(cells: BooleanArray, from: BooleanArray) {
            val seen = BooleanArray(cells.size); val queue = IntArray(cells.size); var head = 0; var tail = 0
            for (c in cells.indices) if (cells[c] && from[c]) { seen[c] = true; queue[tail++] = c }
            while (head < tail) {
                val c = queue[head++]; val i = c % nx; val j = c / nx
                for (b in maxOf(0, j - 2)..minOf(ny - 1, j + 2)) for (a in maxOf(0, i - 2)..minOf(nx - 1, i + 2)) {
                    val o = b * nx + a
                    if (cells[o] && !seen[o]) { seen[o] = true; queue[tail++] = o }
                }
            }
            seen.copyInto(cells)
        }

        /**
         * Water up to four cells wide between [cells] taken in: a river's mouth or a lagoon would have the line run along
         * both its shores (each cell within two of one grown, then what lies within two of the rest shrunk again).
         */
        fun closeNarrows(cells: BooleanArray) { spread(cells, true); spread(cells, false) }

        /** Every cell within two of one that is [value] becomes it; across, then along. */
        private fun spread(cells: BooleanArray, value: Boolean) {
            for (across in listOf(true, false)) {
                val from = cells.copyOf()
                for (j in 0 until ny) for (i in 0 until nx) if (from[j * nx + i] == value) for (o in -2..2) {
                    val a = if (across) i + o else i; val b = if (across) j else j + o
                    if (a in 0 until nx && b in 0 until ny) cells[b * nx + a] = value
                }
            }
        }

        /** Water and land closed in by [cells] taken in: only outer outlines (MapLibre cuts no nested holes). */
        fun fillHoles(cells: BooleanArray) {
            val open = BooleanArray(cells.size); val queue = IntArray(cells.size); var head = 0; var tail = 0
            fun push(c: Int) { if (!cells[c] && !open[c]) { open[c] = true; queue[tail++] = c } }
            for (i in 0 until nx) { push(i); push((ny - 1) * nx + i) }
            for (j in 0 until ny) { push(j * nx); push(j * nx + nx - 1) }
            while (head < tail) {
                val c = queue[head++]; val i = c % nx; val j = c / nx
                // not over corners: a pocket open only at one would be drawn as a knot in the line
                if (i > 0) push(c - 1)
                if (i < nx - 1) push(c + 1)
                if (j > 0) push(c - nx)
                if (j < ny - 1) push(c + nx)
            }
            for (c in cells.indices) cells[c] = !open[c]
        }

        /**
         * The closed outlines of [cells], smoothed: along the cells' edges with the inside on the left, through the edges'
         * middles (the staircase becomes a slope).
         */
        fun outlines(cells: BooleanArray): List<List<DoubleArray>> {
            fun on(i: Int, j: Int) = i in 0 until nx && j in 0 until ny && cells[j * nx + i]
            val w = nx + 1
            // from each corner the edges that leave it, a bit per direction: 0 east, 1 north, 2 west, 3 south
            val edges = ByteArray(w * (ny + 1))
            fun edge(i: Int, j: Int, d: Int) { edges[j * w + i] = (edges[j * w + i].toInt() or (1 shl d)).toByte() }
            for (j in 0 until ny) for (i in 0 until nx) if (cells[j * nx + i]) {
                if (!on(i, j + 1)) edge(i, j + 1, 0)
                if (!on(i + 1, j)) edge(i + 1, j + 1, 1)
                if (!on(i, j - 1)) edge(i + 1, j, 2)
                if (!on(i - 1, j)) edge(i, j, 3)
            }
            val out = ArrayList<List<DoubleArray>>()
            for (start in edges.indices) while (edges[start].toInt() != 0) {
                val loop = ArrayList<DoubleArray>()
                var at = start; var d = Integer.numberOfTrailingZeros(edges[at].toInt()); var first = true; var area = 0.0
                do {
                    // two cells that touch at a corner stay apart: left before straight on before right
                    if (!first) d = intArrayOf((d + 1) % 4, d, (d + 3) % 4).first { edges[at].toInt() shr it and 1 == 1 }
                    edges[at] = (edges[at].toInt() and (1 shl d).inv()).toByte()
                    val i = at % w; val j = at / w
                    val ni = i + DX[d]; val nj = j + DY[d]
                    area += (i * -nj - ni * -j) / 2.0
                    loop += doubleArrayOf((i + ni) / 2.0, (j + nj) / 2.0)
                    first = false; at = nj * w + ni
                } while (at != start)
                val midLat = LandRaster.latOf(row0 + loop.sumOf { it[1] } / loop.size)
                val cellKm2 = KM_PER_DEG / LandRaster.PER_LAT * KM_PER_DEG / LandRaster.PER_LON * cos(Math.toRadians(midLat))
                if (area * cellKm2 < MIN_LOOP_KM2) continue
                out += DashMapGeo.smoothRing(loop.map { doubleArrayOf(LandRaster.lonOf(col0 + it[0]), LandRaster.latOf(row0 + it[1])) }, 1)
            }
            return out
        }
    }

    private val DX = intArrayOf(1, 0, -1, 0)
    private val DY = intArrayOf(0, -1, 0, 1)
}
