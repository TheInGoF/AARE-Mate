package net.prototux.aare.ui.car.navi

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Navi L-058 ("ich fahre doch lieber nur 120 heute"): the travel speed holds for the day it was chosen, then Automatik. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class TravelSpeedTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()

    @Test fun forTheDay() {
        val noon = java.time.LocalDate.of(2026, 11, 29).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        TravelSpeed.set(ctx, 120, noon)
        assertEquals(120, TravelSpeed.today(ctx, noon + 3 * 3600_000L))
        assertNull("the next day: Automatik", TravelSpeed.today(ctx, noon + 24 * 3600_000L))
        TravelSpeed.set(ctx, null, noon)
        assertNull(TravelSpeed.today(ctx, noon))
    }
}
