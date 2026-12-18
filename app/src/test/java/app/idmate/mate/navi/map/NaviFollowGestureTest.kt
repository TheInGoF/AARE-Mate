// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w800dp-h600dp-mdpi")
class NaviFollowGestureTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aSwipePausesFollowingButATapDoesNot() {
        val camera = NaviFollow()
        rule.setContent { Box(Modifier.size(400.dp).testTag("map").observeMapGestures(camera)) }
        val map = rule.onNodeWithTag("map")
        map.performTouchInput { click() }
        rule.runOnIdle { assertTrue(camera.following) }
        map.performTouchInput { swipeLeft() }
        rule.runOnIdle { assertFalse(camera.following) }
    }

    @Test fun zoomingWithTwoFingersPausesUntilSixSecondsAfterRelease() {
        val camera = NaviFollow()
        rule.setContent { Box(Modifier.size(400.dp).testTag("map").observeMapGestures(camera)) }
        val map = rule.onNodeWithTag("map")
        val beforeZoom = SystemClock.uptimeMillis()
        map.performTouchInput {
            down(0, center - Offset(30f, 0f))
            down(1, center + Offset(30f, 0f))
            moveTo(0, center - Offset(80f, 0f))
            moveTo(1, center + Offset(80f, 0f))
            up(1)
            up(0)
        }
        rule.runOnIdle {
            assertFalse(camera.following)
            assertFalse(camera.due(beforeZoom + RESUME_FOLLOW_MS - 1))
            assertTrue(camera.due(SystemClock.uptimeMillis() + RESUME_FOLLOW_MS))
        }
    }
}
