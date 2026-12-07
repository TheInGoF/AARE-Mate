// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/** I-187: one way to show a distance - metres under 1 km, one decimal below 9.95 km, whole km above. */
@RunWith(RobolectricTestRunner::class)
class DistancesTest {
    private val res = ApplicationProvider.getApplicationContext<android.content.Context>().resources
    private fun de(m: Double, step: Int = 10, rounded: Boolean = true) = Distances.text(res, m, step, rounded, Locale.GERMAN)

    @Test fun shortWaysInMetres() {
        assertEquals("40 m", de(37.0))            // before: "0,0 km" in the places list
        assertEquals("0 m", de(2.0))
        assertEquals("950 m", de(951.0))
        assertEquals("900 m", de(999.0, 100, rounded = false))
    }

    @Test fun neverAThousandMetres() {
        assertEquals("1,0 km", de(996.0))
        assertEquals("1,0 km", de(1000.0))
    }

    @Test fun oneDecimalBelowTenKilometres() {
        assertEquals("2,6 km", de(2620.0))
        assertEquals("2.6 km", Distances.text(res, 2620.0, locale = Locale.UK))
        assertEquals("9,9 km", de(9949.0))
    }

    @Test fun wholeKilometresFromNineNinetyFive() {
        assertEquals("10 km", de(9950.0))         // before: "10,0 km" in the places list
        assertEquals("10 km", de(9990.0))
        assertEquals("13 km", Distances.text(res, 12_600.0, locale = Locale.forLanguageTag("sv-SE")))
    }
}
