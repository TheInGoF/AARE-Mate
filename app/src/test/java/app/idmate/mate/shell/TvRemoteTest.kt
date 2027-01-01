// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** System L-154: Mate as the remote of an app made for a television. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "de-mdpi")
class TvRemoteTest {
    @get:Rule val rule = createComposeRule()

    private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val left = KeyEvent.KEYCODE_DPAD_LEFT
    private val up = KeyEvent.KEYCODE_DPAD_UP
    private val down = KeyEvent.KEYCODE_DPAD_DOWN

    /** One key for each step of the way, in the direction of the finger. */
    @Test fun aSwipeIsArrowKeys() {
        val r = TvRemote(100f, Offset(500f, 500f))
        assertEquals(emptyList<Int>(), r.move(Offset(560f, 500f)))
        assertFalse(r.moved)
        assertEquals(listOf(right), r.move(Offset(610f, 505f)))
        assertTrue(r.moved)
        assertEquals(listOf(right, right), r.move(Offset(805f, 510f)))
        // back again: the way counts from the last key on
        assertEquals(listOf(left), r.move(Offset(690f, 510f)))
        assertEquals(listOf(down), TvRemote(100f, Offset.Zero).move(Offset(20f, 130f)))
        assertEquals(listOf(up), TvRemote(100f, Offset(0f, 300f)).move(Offset(20f, 180f)))
    }

    /** What a finger strays to the side on a long way makes no key across it. */
    @Test fun strayingMakesNoKeyAcross() {
        val r = TvRemote(100f, Offset.Zero)
        val keys = (1..50).flatMap { r.move(Offset(it * 20f, it * 6f)) }
        assertEquals(List(10) { right }, keys)
    }

    /** Between a tap and a whole step: let go there it is one key, never OK. */
    @Test fun aShortFlickIsOneKey() {
        val r = TvRemote(100f, Offset(500f, 500f))
        assertEquals(null, r.flick(Offset(530f, 510f))); assertFalse(r.drawn(Offset(530f, 510f)))
        assertTrue(r.drawn(Offset(545f, 500f)))
        assertEquals(right, r.flick(Offset(545f, 510f))); assertEquals(up, r.flick(Offset(490f, 440f)))
        // after a key the rest of the way is no further one
        r.move(Offset(610f, 500f))
        assertEquals(null, r.flick(Offset(660f, 500f)))
    }

    /** The finger's place on the app's own display, whatever size the picture is drawn in. */
    @Test fun theTouchOnTheAppsDisplay() {
        val p = TvPicture(1920, 900)
        assertEquals(Offset(0f, 0f), p.onDisplay(Offset(160f, 0f), 1600, 900))
        assertEquals(Offset(800f, 450f), p.onDisplay(Offset(960f, 450f), 1600, 900))
        // drawn at half the size the display was started with
        assertEquals(Offset(1600f, 900f), TvPicture(800, 450).onDisplay(Offset(800f, 450f), 1600, 900))
    }

    /** A touch on the black beside the picture is none of the app's. */
    @Test fun besideThePicture() {
        val p = TvPicture(1920, 900)
        assertFalse(p.has(Offset(159f, 400f))); assertTrue(p.has(Offset(160f, 0f)))
        assertTrue(p.has(Offset(1759f, 899f))); assertFalse(p.has(Offset(1760f, 400f)))
    }

    /** Started in the small field the app still gets a display it can be drawn large from. */
    @Test fun theDisplayIsNeverTooSmall() {
        assertEquals(1280 to 720, tvDisplaySize(310))
        assertEquals(1600 to 900, tvDisplaySize(900))
        assertEquals(213, tvDpi(720))
    }

    /** The picture is 16:9 in the middle; a television's density makes it 540 dp high. */
    @Test fun thePicture() {
        val wide = TvPicture(1920, 900)
        assertEquals(1600, wide.w); assertEquals(900, wide.h)
        assertEquals(160f, wide.left, 0.01f); assertEquals(0f, wide.top, 0.01f)
        val high = TvPicture(1600, 1000)
        assertEquals(1600, high.w); assertEquals(900, high.h)
        assertEquals(0f, high.left, 0.01f); assertEquals(50f, high.top, 0.01f)
        assertEquals(320, tvDpi(1080)); assertEquals(266, tvDpi(900)); assertEquals(120, tvDpi(200))
    }

    // ------------------------------------------------------------ the gestures

    private val said = ArrayList<String>()
    private fun show() = rule.setContent {
        Box(Modifier.size(400.dp, 300.dp).testTag("tv").pointerInput(Unit) {
            tvRemote(step = { 50f }, key = { said += if (it == left) "left" else "key $it" }) { d, at ->
                said += (if (d) "down" else "up") + " ${at.x.toInt()},${at.y.toInt()}" }
        })
    }

    @Test fun aTapPressesAndLetsGo() {
        show()
        rule.onNodeWithTag("tv").performTouchInput { down(Offset(120f, 80f)); advanceEventTime(60); up() }
        rule.waitForIdle()
        assertEquals(listOf("down 120,80", "up 120,80"), said)
    }

    @Test fun aSwipePressesNothing() {
        show()
        rule.onNodeWithTag("tv").performTouchInput { down(Offset(300f, 100f)); repeat(8) { moveBy(Offset(-15f, 1f)) }; up() }
        rule.waitForIdle()
        assertEquals(listOf("left", "left"), said)
    }

    @Test fun aFingerHeldPressesUntilItIsLifted() {
        show()
        rule.onNodeWithTag("tv").performTouchInput { down(Offset(50f, 50f)) }
        // longer than on the tablet: the car's screen is slower
        rule.mainClock.advanceTimeBy(600)
        assertEquals(emptyList<String>(), said)
        rule.mainClock.advanceTimeBy(900)
        assertEquals(listOf("down 50,50"), said)
        rule.onNodeWithTag("tv").performTouchInput { moveBy(Offset(120f, 0f)); up() }
        rule.waitForIdle()
        assertEquals(listOf("down 50,50", "up 50,50"), said)
    }

    /** Of a fast swipe the car may report only the start and the end: its whole way counts. */
    @Test fun aFastSwipeWithoutReportsBetween() {
        show()
        rule.onNodeWithTag("tv").performTouchInput { down(Offset(300f, 100f)); advanceEventTime(90); updatePointerTo(0, Offset(140f, 110f)); up() }
        rule.waitForIdle()
        assertEquals(listOf("left", "left", "left"), said)
    }

    @Test fun aShortFlickPressesNothing() {
        show()
        rule.onNodeWithTag("tv").performTouchInput { down(Offset(300f, 100f)); moveBy(Offset(-15f, 0f)); moveBy(Offset(-15f, 0f)); up() }
        rule.waitForIdle()
        assertEquals(listOf("left"), said)
    }

    /** A slow swipe, short of the first key for long: no long OK in between. */
    @Test fun aSlowSwipeIsNoHold() {
        show()
        rule.onNodeWithTag("tv").performTouchInput { down(Offset(300f, 100f)); moveBy(Offset(-30f, 0f)) }
        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithTag("tv").performTouchInput { moveBy(Offset(-30f, 0f)); up() }
        rule.waitForIdle()
        assertEquals(listOf("left"), said)
    }

    // ------------------------------------------------------------ which apps

    private val c: Context = ApplicationProvider.getApplicationContext()
    private fun install(pkg: String, name: String, vararg categories: String) {
        val pm = shadowOf(c.packageManager)
        pm.installPackage(PackageInfo().apply { packageName = pkg
            applicationInfo = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = name; flags = ApplicationInfo.FLAG_INSTALLED } })
        for ((i, cat) in categories.withIndex()) {
            val activity = ComponentName(pkg, "$pkg.Start$i")
            pm.addActivityIfNotPresent(activity)
            pm.addIntentFilterForActivity(activity, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(cat); addCategory(Intent.CATEGORY_DEFAULT) })
        }
    }

    @Test fun televisionApps() {
        install("com.google.android.youtube.tv", "YouTube", Intent.CATEGORY_LEANBACK_LAUNCHER)
        install("com.google.android.youtube", "YouTube", Intent.CATEGORY_LAUNCHER)
        install("both", "Both", Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)
        install("arte", "ARTE TV", Intent.CATEGORY_LEANBACK_LAUNCHER)
        install("service", "No icon")
        val pm = c.packageManager
        assertTrue(TvApps.isTv(pm, "com.google.android.youtube.tv"))
        // with an icon for the tablet it is operated by touch, as before
        assertFalse(TvApps.isTv(pm, "com.google.android.youtube")); assertFalse(TvApps.isTv(pm, "both")); assertFalse(TvApps.isTv(pm, "service"))
        val all = TvApps.launchable(pm)
        assertEquals(all.distinct(), all)
        assertTrue(all.containsAll(listOf("com.google.android.youtube.tv", "com.google.android.youtube", "both", "arte")))
        assertFalse("service" in all)
        fun label(pkg: String) = TvApps.label(c, pm.getApplicationInfo(pkg, 0))
        assertEquals("YouTube (TV)", label("com.google.android.youtube.tv")); assertEquals("YouTube", label("com.google.android.youtube"))
        assertEquals("ARTE TV", label("arte"))
        assertEquals(setOf("com.google.android.youtube.tv", "arte"), TvApps.tvOnly(pm))
    }

    /** What a tap means is kept for each app; OK at the start. */
    @Test fun theTapIsKept() {
        assertFalse(TvApps.touches(c, "a"))
        TvApps.setTouches(c, "a", true)
        assertTrue(TvApps.touches(c, "a")); assertFalse(TvApps.touches(c, "b"))
    }
}
