// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * L-047: the guiding veil lies in the style itself, right under the map's first label layer (21.11.2026: anchored from
 * Compose it brought Mate down at the start of every guidance).
 */
@RunWith(RobolectricTestRunner::class)
class NaviStyleTest {
    @Test fun veilInTheStyleUnderTheFirstLabelLayer() {
        val raw = java.io.File("src/main/assets/navi/map-style-v4.json").readText()
        val o = JSONObject(withVeil(raw, "#112233", 0.35f))
        assertTrue("the veil's source", o.getJSONObject("sources").has(VEIL_ID))
        val layers = (0 until o.getJSONArray("layers").length()).map { o.getJSONArray("layers").getJSONObject(it) }
        val veil = layers.indexOfFirst { it.getString("id") == VEIL_ID }
        val firstLabel = layers.indexOfFirst { it.optString("type") == "symbol" }
        assertEquals("right under the first label layer", firstLabel - 1, veil)
        assertEquals("every layer of the style kept", JSONObject(raw).getJSONArray("layers").length() + 1, layers.size)
    }

    @Test fun aBrokenStyleStaysAsItIs() {
        assertEquals("not json", withVeil("not json", "#112233", 0.35f))
    }

    /** Navi I-116: the day map in its full colours while guiding too - the veil (the dark land's colour) by night only. */
    @Test fun noVeilByDay() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        fun veil(night: Boolean): JSONObject {
            val layers = JSONObject(mapStyle(context, night)).getJSONArray("layers")
            return (0 until layers.length()).map { layers.getJSONObject(it) }.single { it.getString("id") == VEIL_ID }.getJSONObject("paint")
        }
        assertEquals(0.0, veil(night = false).getDouble("fill-opacity"), 0.0)
        assertEquals(0.35, veil(night = true).getDouble("fill-opacity"), 0.001)
    }
}
