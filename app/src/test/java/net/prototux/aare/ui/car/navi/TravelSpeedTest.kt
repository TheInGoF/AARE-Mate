// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.ui.car.navi

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Navi L-058 ("ich fahre doch lieber nur 120 heute"), L-060 ("sehr oft über Mitternacht unterwegs … die Unterbrechung
 * der Fahrt sollte 6 Stunden gedauert haben"): the choice holds for the journey, across midnight, until six hours of rest.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class TravelSpeedTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()

    private val evening = java.time.LocalDate.of(2026, 11, 29).atTime(22, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val h = 3600_000L

    @Test fun acrossMidnightWhileDriving() {
        TravelSpeed.set(ctx, 120, evening)
        // guided on through the night: kept alive every minute or so
        for (m in 1..6 * 60) TravelSpeed.touch(ctx, evening + m * 60_000L)
        assertEquals("04:00, still on the way", 120, TravelSpeed.today(ctx, evening + 6 * h))
        assertEquals("a break of five hours", 120, TravelSpeed.today(ctx, evening + 11 * h))
        assertNull("six hours of rest: a new journey", TravelSpeed.today(ctx, evening + 12 * h + 60_000L))
        TravelSpeed.set(ctx, null, evening)
        assertNull(TravelSpeed.today(ctx, evening))
    }

    @Test fun aStyleForTheJourney() {
        TravelSpeed.setStyle(ctx, TravelSpeed.Style.EFFICIENT, evening)
        assertEquals(TravelSpeed.Style.EFFICIENT, TravelSpeed.style(ctx, evening + 3 * h))
        assertEquals("six hours on: optimal again", TravelSpeed.Style.OPTIMAL, TravelSpeed.style(ctx, evening + 7 * h))
        TravelSpeed.set(ctx, 130, evening)
        assertEquals(130, TravelSpeed.today(ctx, evening)); assertEquals(TravelSpeed.Style.OPTIMAL, TravelSpeed.style(ctx, evening))
        TravelSpeed.setStyle(ctx, TravelSpeed.Style.OPTIMAL, evening)
        assertNull(TravelSpeed.today(ctx, evening))
    }
}
