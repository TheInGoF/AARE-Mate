// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import app.idmate.mate.navi.map.trafficGrade
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

/**
 * Navi I-092 (02.12.2026: "sehr viel wird manchmal rot angezeigt über TomTom, wo theoretisch Ampelstaus sind, aber nicht
 * viel los ist"): a road is slow by its kind - a town road with its traffic lights only when clearly below its everyday
 * state - and the queue before a light is no jam on the route.
 */
class NaviFlowCalmTest {
    @Test fun theKindFromTheTilesWord() {
        assertEquals(NaviFlowTiles.FAST, NaviFlowTiles.kindOf("Motorway"))
        assertEquals(NaviFlowTiles.MAIN, NaviFlowTiles.kindOf("International road"))
        assertEquals(NaviFlowTiles.TOWN, NaviFlowTiles.kindOf("Major road"))
        assertEquals(NaviFlowTiles.TOWN, NaviFlowTiles.kindOf("Secondary road"))
        assertEquals(NaviFlowTiles.TOWN, NaviFlowTiles.kindOf("tertiary"))
        // a tile without the word (or with one not known): neither the motorway's steps nor the town's
        assertEquals(NaviFlowTiles.MAIN, NaviFlowTiles.kindOf(null))
        assertEquals(NaviFlowTiles.MAIN, NaviFlowTiles.kindOf("Ferry"))
    }

    @Test fun aTownRoadAtHalfItsFreeSpeedIsItsEverydayState() {
        assertEquals(-1, NaviFlowTiles.grade(0.50, NaviFlowTiles.TOWN))      // was red's edge before
        assertEquals(0, NaviFlowTiles.grade(0.40, NaviFlowTiles.TOWN))
        assertEquals(1, NaviFlowTiles.grade(0.20, NaviFlowTiles.TOWN))
        assertEquals(2, NaviFlowTiles.grade(0.10, NaviFlowTiles.TOWN))
        // the motorway as before
        assertEquals(-1, NaviFlowTiles.grade(0.80, NaviFlowTiles.FAST))
        assertEquals(0, NaviFlowTiles.grade(0.70, NaviFlowTiles.FAST))
        assertEquals(1, NaviFlowTiles.grade(0.40, NaviFlowTiles.FAST))
        assertEquals(2, NaviFlowTiles.grade(0.20, NaviFlowTiles.FAST))
        assertEquals(0, NaviFlowTiles.grade(0.50, NaviFlowTiles.MAIN))
    }

    // ── a flow tile made by hand (Mapbox vector tile: layer 3 { name 1, features 2, keys 3, values 4, extent 5 }) ──
    private fun varint(v: Long): ByteArray { val o = ByteArrayOutputStream(); var x = v; while (true) { val b = (x and 0x7f).toInt(); x = x ushr 7
        if (x == 0L) { o.write(b); break } else o.write(b or 0x80) }; return o.toByteArray() }
    private fun bytes(field: Int, payload: ByteArray) = varint(((field shl 3) or 2).toLong()) + varint(payload.size.toLong()) + payload
    private fun num(field: Int, v: Long) = varint((field shl 3).toLong()) + varint(v)
    private fun zig(v: Int) = ((v shl 1) xor (v shr 31)).toLong()
    private fun text(s: String) = bytes(1, s.toByteArray())
    private fun dbl(d: Double): ByteArray { val o = ByteArrayOutputStream(); o.write(varint(((3 shl 3) or 1).toLong())); val l = java.lang.Double.doubleToLongBits(d)
        for (n in 0 until 8) o.write(((l ushr (8 * n)) and 0xff).toInt()); return o.toByteArray() }
    /** A line from (x0, y) to (x1, y) in tile units with its tags (key index, value index). */
    private fun feature(tags: List<Int>, x0: Int, x1: Int, y: Int): ByteArray {
        val geom = listOf((1 shl 3 or 1).toLong(), zig(x0), zig(y), (1 shl 3 or 2).toLong(), zig(x1 - x0), zig(0))
        return bytes(2, tags.fold(ByteArray(0)) { a, t -> a + varint(t.toLong()) }) + num(3, 2) + bytes(4, geom.fold(ByteArray(0)) { a, g -> a + varint(g) })
    }
    private fun tile(typeKey: String?): ByteArray {
        val keys = listOfNotNull("traffic_level", typeKey)
        val values = listOf(bytes(4, dbl(0.5)), bytes(4, dbl(0.7)), bytes(4, text("Secondary road")), bytes(4, text("Motorway")), bytes(4, dbl(0.2)))
        fun tags(level: Int, type: Int) = if (typeKey == null) listOf(0, level) else listOf(0, level, 1, type)
        val layer = text("Traffic flow") +
            bytes(2, feature(tags(0, 2), 0, 1000, 100)) +      // a town road at 0.5: its everyday state
            bytes(2, feature(tags(1, 3), 0, 1000, 200)) +      // the motorway at 0.7: slow
            bytes(2, feature(tags(4, 2), 0, 1000, 300)) +      // a town road at 0.2: a jam
            keys.fold(ByteArray(0)) { a, k -> a + bytes(3, k.toByteArray()) } + values.fold(ByteArray(0)) { a, v -> a + v } + num(5, 4096)
        return bytes(3, layer)
    }

    @Test fun theTilesRoadsWithTheirKind() {
        val flows = NaviFlowTiles.decodeFlow(tile("road_type"), 2200, 1343)
        assertEquals(listOf("Motorway" to 0.7, "Secondary road" to 0.2), flows.map { it.type to it.level }.sortedBy { it.first })
        assertEquals(NaviFlowTiles.FAST, flows.first { it.type == "Motorway" }.kind)
        assertEquals(NaviFlowTiles.TOWN, flows.first { it.type == "Secondary road" }.kind)
        // newer tiles name the road in road_category
        assertEquals(2, NaviFlowTiles.decodeFlow(tile("road_category"), 2200, 1343).size)
        // a tile without the word: every road a main road - 0.5 is slow then, 0.7 not
        val plain = NaviFlowTiles.decodeFlow(tile(null), 2200, 1343)
        assertEquals(listOf(0.2, 0.5), plain.map { it.level }.sorted())
        assertTrue(plain.all { it.kind == NaviFlowTiles.MAIN && it.type == null })
    }

    // ── on the route: 3 km due east at 52.5 N; a road along it from [fromM] to [toM] ──
    private val lat = 52.5
    private fun at(m: Double) = Position(longitude = 13.0 + m / (111_320 * Math.cos(Math.toRadians(lat))), latitude = lat)
    private val route = listOf(at(0.0), at(3_000.0))
    private fun road(fromM: Double, toM: Double, level: Double, kind: Int) = NaviFlowTiles.Flow(listOf(at(fromM), at(toM)), level, kind)

    @Test fun theQueueBeforeALightIsNoJam() {
        // 120 m of a town road nearly standing: the queue of a traffic light
        assertTrue(NaviFlowTiles.levelsAlong(route, listOf(road(1_000.0, 1_120.0, 0.10, NaviFlowTiles.TOWN))).isEmpty())
        // 400 m of it: a jam
        val jam = NaviFlowTiles.levelsAlong(route, listOf(road(1_000.0, 1_400.0, 0.20, NaviFlowTiles.TOWN))).single()
        assertEquals(1, jam.grade); assertEquals(0.20, jam.level, 1e-9); assertEquals(NaviFlowTiles.TOWN, jam.kind)
        assertEquals(1_000.0, jam.fromM, 30.0); assertEquals(1_400.0, jam.toM, 30.0)
        // on the motorway 100 m count as before
        assertEquals(1, NaviFlowTiles.levelsAlong(route, listOf(road(1_000.0, 1_100.0, 0.30, NaviFlowTiles.FAST))).size)
    }

    @Test fun aRunOfSeveralGradesCountsAsOne() {
        // 100 m standing, then 150 m slow, on a town road: 250 m together - shown, each with its grade
        val found = NaviFlowTiles.levelsAlong(route, listOf(road(1_000.0, 1_100.0, 0.10, NaviFlowTiles.TOWN), road(1_100.0, 1_250.0, 0.40, NaviFlowTiles.TOWN)))
        assertEquals(listOf(2, 0), found.map { it.grade })
        // the same grades with free road between them: two queues, none shown
        assertTrue(NaviFlowTiles.levelsAlong(route, listOf(road(1_000.0, 1_100.0, 0.10, NaviFlowTiles.TOWN), road(1_600.0, 1_750.0, 0.40, NaviFlowTiles.TOWN))).isEmpty())
    }

    @Test fun theMapsLayerUsesTheSameSteps() {
        val e = trafficGrade()
        println("trafficGrade: $e")
        assertTrue(e.startsWith("""["case",["<",["to-number",["get","traffic_level"],1],["match",["match",["downcase",["to-string",["coalesce",["get","road_type"],["get","road_category"],""]]],["motorway"],0,"""))
        for (k in 0..2) for (steps in listOf(NaviFlowTiles.STANDING, NaviFlowTiles.JAM, NaviFlowTiles.SLOW)) assertTrue("${steps[k]} in the layer", e.contains(steps[k].toString()))
        assertTrue(e.contains("\"secondary road\"") && e.endsWith(",0,-1]"))
        assertEquals(e.count { it == '[' }, e.count { it == ']' })
        assertNull(NaviFlowTiles.TOWN_TYPES.firstOrNull { it != it.lowercase() || it in NaviFlowTiles.FAST_TYPES })
    }
}
