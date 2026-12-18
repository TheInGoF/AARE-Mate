// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NaviFollowTest {
    @Test fun sixSecondsAfterTheLastGesture() {
        val camera = NaviFollow()
        assertTrue(camera.following)
        camera.pause(100)
        camera.pause(5_900)
        assertFalse(camera.due(6_101))
        assertFalse(camera.due(11_899))
        assertTrue(camera.due(11_900))
    }

    @Test fun staleMapMovementReportsDoNotResetTheClock() {
        val camera = NaviFollow()
        camera.gestureStarted(50)
        for (now in 100L..6_100L step 50) camera.gestureStarted(now)
        assertTrue(camera.due(6_100))
    }

    @Test fun anotherSwipeCancelsTheReturnAndGetsItsOwnSixSeconds() = runBlocking {
        val camera = NaviFollow()
        camera.pause(100)
        camera.glide(this, 6_100) { awaitCancellation() }
        yield()
        assertTrue(camera.returning)
        camera.pause(6_500)
        yield()
        assertFalse(camera.following)
        assertFalse(camera.returning)
        assertFalse(camera.due(12_499))
        assertTrue(camera.due(12_500))
        camera.glide(this, 12_500) {}
        yield()
        assertTrue(camera.following)
        assertFalse(camera.returning)
    }

    @Test fun aHungAnimationCannotHoldTheCameraForever() = runBlocking {
        val camera = NaviFollow()
        camera.pause(500)
        camera.glide(this, 6_500) { awaitCancellation() }
        yield()
        assertFalse(camera.due(9_499))
        assertTrue(camera.returning)
        assertFalse(camera.due(9_500))
        assertTrue(camera.following)
        assertFalse(camera.returning)
    }

    @Test fun overviewHoldsTheMapThenReturnsAfterOneSecond() {
        val camera = NaviFollow()
        for (now in 100L..20_000L step 100) {
            camera.pause(now, 1_000L)
            assertFalse(camera.due(now))
        }
        assertFalse(camera.due(20_999))
        assertTrue(camera.due(21_000))
    }

    @Test fun theCentreButtonDoesNotWaitForUptimeOrAnotherGesture() {
        val camera = NaviFollow()
        camera.pause(400)
        camera.recenter()
        assertTrue(camera.due(401))
    }
}
