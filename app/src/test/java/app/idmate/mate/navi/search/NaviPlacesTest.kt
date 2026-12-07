// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.search

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.spatialk.geojson.Position
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** I-188: a list's places by distance keep their order while the car moves; a broken places file leaves no addresses in the log. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class NaviPlacesTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Context = RuntimeEnvironment.getApplication()

    @Before fun mate() { Mate.init(ctx) }

    @Test fun byDistanceTheRowsStayWhileDriving() {
        val cat = Places.Category("c", "Urlaub", "beach", Places.Order.DISTANCE)
        val book = Places.Book(listOf(cat), listOf(
            Places.Place("a", "c", "Nordhof", "", 52.0, 10.0), Places.Place("b", "c", "Südhof", "", 50.0, 10.0)))
        var here by mutableStateOf<Position?>(Position(longitude = 10.0, latitude = 51.9))
        rule.setContent { Column(Modifier.width(560.dp).height(900.dp)) { NaviPlaces(book, cat, here, {}, {}, {}, {}) } }
        fun top(name: String) = rule.onNodeWithText(name).getUnclippedBoundsInRoot().top
        assertTrue(top("Nordhof") < top("Südhof"))
        // the car has driven south, now nearer the other: the rows stay put under the finger
        here = Position(longitude = 10.0, latitude = 50.1)
        rule.waitForIdle()
        assertTrue(top("Nordhof") < top("Südhof"))
    }

    @Test fun aBrokenFileLeavesNoAddressInTheLog() {
        val f = File(ctx.filesDir, "places.json")
        f.writeText("{\"places\": [{\"name\": \"Oma\", \"address\": \"Musterweg 7\", \"lat\": 52.1")
        try {
            Places.load(ctx)
            val last = net.prototux.aare.DiagLog.lines.value.last()
            assertTrue(last, last.contains("places.json not readable"))
            assertFalse("the file's text went into the log", last.contains("Musterweg"))
        } finally {
            f.delete(); File(ctx.filesDir, "places.json.bad").delete()
        }
    }
}
