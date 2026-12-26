// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.dash

import android.content.Context
import java.io.InputStream
import java.util.zip.InflaterInputStream
import kotlin.math.floor

/**
 * Where there is land in Europe, in cells of about 1 km (System I-200): the range line is cut with it at the coast. Made
 * from Natural Earth's land 1:10m (public domain) by scripts/land-raster.py, shipped as assets/dash/land.bin - one bit a
 * cell, rows from north to south, zlib. Lakes and rivers count as land. Outside the frame everything is land: nothing is cut there.
 */
internal class LandRaster(private val bits: ByteArray) {
    /** Is the cell ([col] from the west edge, [row] from the north edge of the frame) land? */
    fun land(col: Int, row: Int): Boolean =
        col !in 0 until COLS || row !in 0 until ROWS || (bits[row * ROW_BYTES + (col shr 3)].toInt() shr (7 - (col and 7))) and 1 == 1

    fun landAt(lon: Double, lat: Double): Boolean = land(floor(colOf(lon)).toInt(), floor(rowOf(lat)).toInt())

    companion object {
        private const val WEST = -12.0
        private const val NORTH = 72.0
        const val PER_LON = 60
        const val PER_LAT = 120
        const val COLS = 54 * PER_LON
        const val ROWS = 38 * PER_LAT
        private const val ROW_BYTES = COLS / 8

        /** Places in the frame's cells and back; a cell's middle lies at .5. */
        fun colOf(lon: Double) = (lon - WEST) * PER_LON
        fun rowOf(lat: Double) = (NORTH - lat) * PER_LAT
        fun lonOf(col: Double) = WEST + col / PER_LON
        fun latOf(row: Double) = NORTH - row / PER_LAT

        fun read(from: InputStream): LandRaster? =
            InflaterInputStream(from).use { it.readBytes() }.takeIf { it.size == ROW_BYTES * ROWS }?.let(::LandRaster)

        @Volatile private var loaded: LandRaster? = null
        /** The raster (1.8 MB), read once; null when it cannot be read - the line is then drawn uncut. */
        fun of(context: Context): LandRaster? = loaded
            ?: runCatching { read(context.assets.open("dash/land.bin")) }.getOrNull()?.also { loaded = it }
    }
}
