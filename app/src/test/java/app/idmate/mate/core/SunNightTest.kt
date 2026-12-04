// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.time.ZoneOffset

class SunNightTest {
    private fun utc(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
    // a place in the middle of Germany
    private val lat = 51.0
    private val lon = 10.0

    @Test
    fun theSunStandsWhereTheAlmanacPutsIt() {
        // noon at the equinox: 90 - latitude; noon at midsummer: 23.4 more; noon at midwinter: 23.4 less
        assertEquals(39.0, SunNight.elevation(lat, lon, utc(2026, 3, 20, 11, 27)), 1.0)
        assertEquals(62.4, SunNight.elevation(lat, lon, utc(2026, 6, 21, 11, 22)), 1.0)
        assertEquals(15.6, SunNight.elevation(lat, lon, utc(2026, 12, 21, 11, 18)), 1.0)
    }

    @Test
    fun aWinterDayIsDayAtNoonAndNightInTheEvening() {
        assertFalse(SunNight.isNight(lat, lon, utc(2026, 12, 4, 11)))      // 12:00 local
        assertFalse(SunNight.isNight(lat, lon, utc(2026, 12, 4, 14)))      // 15:00: the sun still up
        assertTrue(SunNight.isNight(lat, lon, utc(2026, 12, 4, 16)))       // 17:00: dark
        assertTrue(SunNight.isNight(lat, lon, utc(2026, 12, 4, 5)))        // 6:00: dark
    }

    @Test
    fun aSummerEveningIsStillDay() {
        assertFalse(SunNight.isNight(lat, lon, utc(2026, 6, 21, 18)))      // 20:00 local
        assertTrue(SunNight.isNight(lat, lon, utc(2026, 6, 21, 21)))       // 23:00 local
    }

    @Test
    fun withoutAPositionTheClockGivesTheRoughPlace() {
        assertFalse(SunNight.isNightByClock(utc(2026, 12, 4, 11), 3_600_000))
        assertTrue(SunNight.isNightByClock(utc(2026, 12, 4, 22), 3_600_000))
    }
}
