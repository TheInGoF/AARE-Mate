// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** System I-200: the range area stretched to the range of now stays on land. */
@RunWith(RobolectricTestRunner::class)
class RangeCoastTest {
    private val land = LandRaster.read(java.io.File("src/main/assets/dash/land.bin").inputStream())!!
    /** In the middle of Mecklenburg, some 90 km from the coast. */
    private val car = doubleArrayOf(12.1, 53.4)

    /** An area as IDmate draws it: [km] on every bearing, less where the coast comes before. */
    private fun drawn(center: DoubleArray, km: Double): List<DoubleArray> = (0..720).map { b ->
        val a = Math.toRadians(b % 720 / 2.0)
        fun at(r: Double) = doubleArrayOf(center[0] + r * sin(a) / 111.2 / cos(Math.toRadians(center[1])), center[1] + r * cos(a) / 111.2)
        var r = 0.0
        while (r < km && at(r + 1).let { land.landAt(it[0], it[1]) }) r += 1
        at(r)
    }

    private fun List<List<DoubleArray>>.has(lat: Double, lon: Double) = any { r ->
        var inside = false
        for (n in 1 until r.size) {
            val a = r[n - 1]; val b = r[n]
            if ((a[1] > lat) != (b[1] > lat) && lon < a[0] + (lat - a[1]) * (b[0] - a[0]) / (b[1] - a[1])) inside = !inside
        }
        inside
    }

    /** The share of the outline's points further than some 3 km from any land. */
    private fun atSea(rings: List<List<DoubleArray>>): Double {
        val all = rings.flatten()
        return all.count { p -> (-3..3).none { j -> (-3..3).none { i -> land.landAt(p[0] + i / 60.0, p[1] + j / 120.0) }.not() } } / all.size.toDouble()
    }

    private fun cut(ring: List<DoubleArray>, factor: Double, center: DoubleArray = car) =
        RangeCoast.cut(listOf(DashMapGeo.stretch(ring, center, factor)), listOf(ring), center, factor, land)

    @Test fun theRasterKnowsTheCoast() {
        for ((name, lon, lat) in listOf(Triple("Schwerin", 11.41, 53.63), Triple("Hamburg", 10.0, 53.55), Triple("Kassel", 9.5, 51.3), Triple("Rügen", 13.45, 54.45)))
            assertTrue(name, land.landAt(lon, lat))
        for ((name, lon, lat) in listOf(Triple("Baltic", 12.0, 54.4), Triple("North Sea", 7.5, 54.3), Triple("Stettin lagoon", 14.2, 53.75)))
            assertFalse(name, land.landAt(lon, lat))
        // outside the frame nothing is cut
        assertTrue(land.landAt(100.0, 10.0))
    }

    @Test fun moreRangeStaysOnLand() {
        val ring = drawn(car, 150.0)
        val before = atSea(listOf(DashMapGeo.stretch(ring, car, 1.35))); val out = cut(ring, 1.35)
        assertTrue("stretched alone %.2f".format(before), before > 0.15)
        assertEquals(0.0, atSea(out), 0.0)
        // the coast in it, further inland than before, no sea and nothing across it
        assertTrue("Rostock", out.has(54.09, 12.10))
        assertTrue("Darß", out.has(54.42, 12.55))
        assertTrue("180 km south", out.has(53.4 - 180 / 111.2, 12.1))
        assertFalse("Baltic", out.has(54.45, 11.9))
        assertFalse("Falster", out.has(54.7, 11.95))
    }

    /** Behind the bay of Lübeck: held by the water on the straight line, reached by land around it. */
    @Test fun theShoreBehindABay() {
        val ring = drawn(car, 150.0)
        assertFalse(listOf(ring).has(54.2, 10.7))
        assertTrue(cut(ring, 1.35).has(54.2, 10.7))
    }

    @Test fun lessRangeKeepsTheCoast() {
        val ring = drawn(car, 150.0)
        assertFalse("stretched alone", listOf(DashMapGeo.stretch(ring, car, 0.8)).has(54.12, 11.9))
        val out = cut(ring, 0.8)
        assertTrue("the coast at Heiligendamm", out.has(54.12, 11.9))
        assertTrue("the coast at Greifswald", out.has(54.05, 13.35))
        assertTrue("115 km south", out.has(53.4 - 115 / 111.2, 12.1))
        assertFalse("125 km south", out.has(53.4 - 125 / 111.2, 12.1))
        assertEquals(0.0, atSea(out), 0.0)
    }

    /** The Elbe below Hamburg is no edge of the range: no line along its two shores. */
    @Test fun noLineAlongTheElbe() {
        val out = cut(drawn(car, 150.0), 1.35)
        assertTrue(out.has(53.70, 9.50))
        assertTrue(out.flatten().none { it[0] in 9.45..9.85 && it[1] in 53.5..53.75 })
    }

    /** Far from any coast the cut changes nothing but the raster's fineness. */
    @Test fun inlandAsStretched() {
        val kassel = doubleArrayOf(9.5, 51.3)
        for (f in listOf(0.7, 1.2)) {
            val ring = drawn(kassel, 120.0); val moved = DashMapGeo.stretch(ring, kassel, f); val out = cut(ring, f, kassel)
            assertEquals(1, out.size)
            val far = out[0].maxOf { it[1] } - kassel[1]; val want = moved.maxOf { it[1] } - kassel[1]
            assertTrue("%.3f for %.3f".format(far, want), abs(far - want) < 0.02)
            assertEquals(out[0].first()[0], out[0].last()[0], 0.0)
        }
    }

    @Test fun drivingMovesBothEdgesButNotTheCoast() {
        val origin = doubleArrayOf(9.5, 51.3)
        val now = doubleArrayOf(9.5, 51.5)
        val ring = drawn(origin, 100.0)
        for (f in listOf(0.9, 1.0, 1.1)) {
            val moved = DashMapGeo.stretch(ring, now, f, origin)
            val out = RangeCoast.cut(listOf(moved), listOf(ring), now, f, land, origin).flatten()
            assertEquals(now[1] + 100 * f / 111.2, out.maxOf { it[1] }, 0.02)
            assertEquals(now[1] - 100 * f / 111.2, out.minOf { it[1] }, 0.02)
        }
        val north = doubleArrayOf(car[0], car[1] + 0.18)
        val coastal = drawn(car, 150.0)
        val shifted = DashMapGeo.stretch(coastal, north, 0.9, car)
        val cut = RangeCoast.cut(listOf(shifted), listOf(coastal), north, 0.9, land, car)
        assertEquals(0.0, atSea(cut), 0.0)
        assertTrue(cut.has(54.12, 11.9))
    }

    /** IDmate's answer through the map's own way: the line and the shade are the cut ones. */
    @Test fun theMapDrawsItCut() {
        val ring = drawn(car, 150.0)
        val line = org.json.JSONArray().put(org.json.JSONArray().apply { ring.forEach { put(org.json.JSONArray().put(it[0]).put(it[1])) } })
        val raw = org.json.JSONObject().put("features", org.json.JSONArray().put(org.json.JSONObject().put("properties", org.json.JSONObject().put("kind", "line"))
            .put("geometry", org.json.JSONObject().put("type", "MultiLineString").put("coordinates", line))))
        val a = DashMapGeo.area(raw, scale = { DashMapGeo.stretch(it, car, 1.35) }, cut = { m, d -> RangeCoast.cut(m, d, car, 1.35, land) })
        assertNotNull(a)
        assertEquals(0.0, atSea(a!!.rings), 0.0)
        assertEquals(DashMapGeo.lineCollection(a.rings), a.outer)
        // not stretched: as IDmate drew it
        assertEquals(1, DashMapGeo.area(raw)!!.rings.size)
    }
}
