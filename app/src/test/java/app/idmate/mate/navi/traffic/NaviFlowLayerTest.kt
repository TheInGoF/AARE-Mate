// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import app.idmate.mate.navi.map.trafficGrade
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Navi I-092: the map's traffic layer and the route line must tell the same - the layer's style expression
 * ([trafficGrade]) worked out here for roads of every kind and level, against [NaviFlowTiles.grade].
 */
@RunWith(RobolectricTestRunner::class)
class NaviFlowLayerTest {
    private fun same(label: Any?, v: Any?) = if (label is Number && v is Number) label.toDouble() == v.toDouble() else label == v

    /** The few operators the expression uses, as the style specification defines them. */
    private fun eval(e: Any?, props: Map<String, Any?>): Any? {
        if (e !is JSONArray) return e
        fun arg(i: Int) = eval(e.get(i), props)
        return when (val op = e.getString(0)) {
            "get" -> props[e.getString(1)]
            "coalesce" -> (1 until e.length()).firstNotNullOfOrNull { arg(it) }
            "to-string" -> arg(1)?.toString() ?: ""
            "downcase" -> (arg(1) as String).lowercase()
            "to-number" -> (1 until e.length()).firstNotNullOfOrNull { (arg(it) as? Number)?.toDouble() } ?: error("no number")
            "<" -> (arg(1) as Number).toDouble() < (arg(2) as Number).toDouble()
            "case" -> {
                var i = 1
                while (i + 1 < e.length()) { if (arg(i) == true) return arg(i + 1); i += 2 }
                arg(e.length() - 1)
            }
            "match" -> {
                val v = arg(1); var i = 2
                while (i + 1 < e.length()) {
                    val label = e.get(i)
                    if (if (label is JSONArray) (0 until label.length()).any { same(label.get(it), v) } else same(label, v)) return arg(i + 1)
                    i += 2
                }
                arg(e.length() - 1)
            }
            else -> error("operator $op")
        }
    }

    @Test fun theLayersGradeIsTheRouteLines() {
        val e = JSONArray(trafficGrade())
        val types = listOf("Motorway", "International road", "Major road", "Secondary road", "Connecting road", "Major local road", "Local road",
            "Minor local road", "motorway", "trunk", "primary", "secondary", "tertiary", "street", "Something new", null)
        for (type in types) for (step in 0..100) {
            val level = step / 100.0
            val want = NaviFlowTiles.grade(level, NaviFlowTiles.kindOf(type))
            for (key in listOf("road_type", "road_category")) {
                val props = HashMap<String, Any?>().apply { put("traffic_level", level); if (type != null) put(key, type) }
                assertEquals("$key=$type at $level", want, (eval(e, props) as Number).toInt())
            }
        }
        // a road without a level in the tile runs free
        assertEquals(-1, (eval(e, mapOf("road_type" to "Motorway")) as Number).toInt())
    }
}
