// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import org.junit.Assert.*
import org.junit.Test
import org.maplibre.spatialk.geojson.Position
import java.io.IOException

class NaviFlowCoverageTest {
    private val line = listOf(Position(0.0, 0.0), Position(0.6, 0.0))

    @Test fun failedTileDoesNotMeanAnEmptyRoad() {
        assertTrue(NaviFlowTiles.flowLines({ null }, "", line).isEmpty())
        assertThrows(IOException::class.java) {
            NaviFlowTiles.flowLines({ null }, "", line, requireComplete = true)
        }
    }

    @Test fun validTilesWithoutSlowRoadsCanBeUsed() {
        assertTrue(NaviFlowTiles.flowLines({ byteArrayOf() }, "", line, requireComplete = true).isEmpty())
    }
}
