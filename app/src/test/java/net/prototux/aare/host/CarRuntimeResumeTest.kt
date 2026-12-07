// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host

import android.os.Looper
import app.idmate.mate.navi.route.NaviResume
import app.idmate.mate.navi.search.Places
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import net.prototux.aare.Settings
import net.prototux.aare.media.MediaHub
import net.prototux.aare.ui.car.CarScreen
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * I-189 (random review, round 7): a trip lost with the connection brings Mate Navi to the front when the car comes back -
 * looked at once the apps are read (they are read off the main thread: looked at before, the list was empty, and the
 * dashboard stayed).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CarRuntimeResumeTest {
    private val ctx = RuntimeEnvironment.getApplication()

    private fun screenAfterStart(): CarScreen {
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val runtime = CarRuntime(ctx, scope, Settings(ctx), MediaHub(ctx, scope), primary = false)
        try {
            runtime.start()
            val until = System.currentTimeMillis() + 10_000
            while (runtime.ui.apps.isEmpty() && System.currentTimeMillis() < until) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
            shadowOf(Looper.getMainLooper()).idle()
            return runtime.ui.screen
        } finally {
            runtime.stop(); scope.cancel()
        }
    }

    @Test fun aTripLostWithTheConnectionBringsMateNaviToTheFront() {
        NaviResume.save(ctx, Places.Place("p", "", "Ziel", "", 51.0, 7.0), emptyList(), nowMillis = System.currentTimeMillis() - 20 * 60_000L)
        assertEquals(CarScreen.App(CarRuntime.MATE_NAVI_ID), screenAfterStart())
    }

    @Test fun withoutATripTheDashboardStays() {
        assertEquals(CarScreen.Dashboard, screenAfterStart())
    }
}
