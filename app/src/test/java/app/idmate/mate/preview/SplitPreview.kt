// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.idmate.mate.shell.IdmateShell
import app.idmate.mate.theme.Mate
import java.io.File
import net.prototux.aare.ui.theme.CarTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The split view in every share and on both sides, with Mate Navi and with a template app, and the bar between the two
 * (moved out of CarScreenPreview, System I-184). Pictures in app/build/preview/split/. Not a check - run on purpose:
 *   scripts/build.sh :app:testDebugUnitTest --tests '*SplitPreview*' -Ppreview
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class SplitPreview {
    @get:Rule val rule = createComposeRule()

    // ── Split view matrix (18.11.2026: "Teste die geteilten Ansichten mit Mock-Daten, in allen Lagen und Apps") ──

    /** One split: [share] of the width for the navigation, on the right or left, [mate] Mate Navi or a template app. */
    private fun splitCase(share: Float, right: Boolean, mate: Boolean, picture: String? = null, then: (() -> Unit)? = null) {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Mate.init(ctx)
        ctx.getSharedPreferences("mate_split", android.content.Context.MODE_PRIVATE).edit()
            .putFloat("navi_share", share).putBoolean("navi_right", right).commit()
        val naviEntry = if (mate) mateNavi else previewMaps
        val state = net.prototux.aare.ui.car.CarUiState().apply {
            apps.add(naviEntry); apps.add(previewSpotify)
            nowPlaying = net.prototux.aare.ui.car.NowPlaying("music", "Should I Stay or Should I Go", "The Clash", null, true, 60_000, 190_000, 0)
            activeMediaAppId = "music"; activeNavAppId = naviEntry.id
            screen = net.prototux.aare.ui.car.CarScreen.App(naviEntry.id)
        }
        val source = FakeSource()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)
        val hub = net.prototux.aare.media.DefaultMediaHub(ctx, scope)
        val template = navTemplate()
        val host = fakeHost()
        rule.setContent {
            CarTheme(night = Mate.night) {
                Box(Modifier.size(1920.dp, 1080.dp).background(if (Mate.night) Color(0xFF101418) else Color(0xFFDDE6DA))) {
                    CompositionLocalProvider(LocalDensity provides carDensity(1.3f)) {
                        Box(Modifier.fillMaxSize().padding(top = 122.dp / (183f / 160f * 1.3f), bottom = 121.dp / (183f / 160f * 1.3f))) {
                            IdmateShell(state, previewNoActions,
                                appContent = { app, m -> PreviewPane(m) {
                                    when (app.kind) {
                                        net.prototux.aare.ui.car.CarAppKind.NAVIGATION -> net.prototux.aare.host.templates.RenderTemplate(template, host, Modifier.fillMaxSize())
                                        net.prototux.aare.ui.car.CarAppKind.MATE_NAVI -> MateNaviStandIn(Modifier.fillMaxSize())
                                        else -> PreviewPlayer(hub, source)
                                    }
                                } },
                                overlay = {})
                        }
                    }
                    Box(Modifier.fillMaxWidth().size(1920.dp, 122.dp).background(Color(0x99606870)).align(Alignment.TopStart))
                    Box(Modifier.fillMaxWidth().size(1920.dp, 121.dp).background(Color(0x99606870)).align(Alignment.BottomStart))
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription(splitSign()).performTouchInput { longClick() }
        rule.waitForIdle(); rule.mainClock.advanceTimeBy(2_000)
        then?.invoke()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/preview/split").apply { mkdirs() }
        val name = picture ?: "${if (mate) "mate" else "vorlage"}-${listOf("14", "13", "12", "23", "34")[listOf(0.25f, 1f / 3, 0.5f, 2f / 3, 0.75f).indexOf(share)]}-navi-${if (right) "rechts" else "links"}"
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * 18.11.2026: the bar held and drawn along shows the split as it would be (picture), let go the split takes that
     * share; and the sides swap every time, not only the first ("kann ich die linke und rechte App nicht tauschen").
     */
    @Test fun split_bar_taken() { if (System.getProperty("preview") == null) return
        val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("mate_split", android.content.Context.MODE_PRIVATE)
        splitCase(0.5f, true, true, "balken-gegriffen") {
            rule.onNodeWithTag("split-bar").performTouchInput { down(center); advanceEventTime(700); moveBy(androidx.compose.ui.geometry.Offset(-430f, 0f)) }
            rule.waitForIdle(); rule.mainClock.advanceTimeBy(400)
        }
        org.junit.Assert.assertEquals("not taken before the bar is let go", 0.5f, prefs.getFloat("navi_share", 0f), 0.01f)
        rule.onNodeWithTag("split-bar").performTouchInput { up() }
        rule.waitForIdle(); rule.mainClock.advanceTimeBy(1_000)
        org.junit.Assert.assertEquals("three quarters for the navigation on the right", 0.75f, prefs.getFloat("navi_share", 0f), 0.01f)
        // System L-150: the key on the bar swaps the sides every time (no double tap, no flick any more)
        for (right in listOf(false, true, false)) {
            rule.onNodeWithTag("split-swap").performClick()
            rule.waitForIdle(); rule.mainClock.advanceTimeBy(1_000)
            org.junit.Assert.assertEquals("sides swapped", right, prefs.getBoolean("navi_right", true))
        }
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File("build/preview/balken-tauschen.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * 19.11.2026: "Im Bedienfeld steht Apps, aber er hat immer noch die geteilte Ansicht auf von Navi und Musik" - with the
     * split on, "Apps" in the switcher ends the split, so the overview (the phone and the other apps) comes.
     */
    @Test fun appsEndSplit() { if (System.getProperty("preview") == null) return
        splitCase(0.5f, true, true, "apps-aus-geteilt") {
            rule.onAllNodesWithTag("split-bar").assertCountEquals(1)
            rule.onAllNodes(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Mate Navi")))
                .onFirst().performClick()
            rule.waitForIdle(); rule.mainClock.advanceTimeBy(600)
            rule.onAllNodesWithText("Apps").onFirst().performClick()
            rule.waitForIdle(); rule.mainClock.advanceTimeBy(1_000)
            rule.onAllNodesWithTag("split-bar").assertCountEquals(0)
        }
    }

    @Test fun split_mate_14_r() { if (System.getProperty("preview") != null) splitCase(0.25f, true, true) }
    @Test fun split_mate_14_l() { if (System.getProperty("preview") != null) splitCase(0.25f, false, true) }
    @Test fun split_mate_13_r() { if (System.getProperty("preview") != null) splitCase(1f / 3, true, true) }
    @Test fun split_mate_13_l() { if (System.getProperty("preview") != null) splitCase(1f / 3, false, true) }
    @Test fun split_mate_12_r() { if (System.getProperty("preview") != null) splitCase(0.5f, true, true) }
    @Test fun split_mate_12_l() { if (System.getProperty("preview") != null) splitCase(0.5f, false, true) }
    @Test fun split_mate_23_r() { if (System.getProperty("preview") != null) splitCase(2f / 3, true, true) }
    @Test fun split_mate_23_l() { if (System.getProperty("preview") != null) splitCase(2f / 3, false, true) }
    @Test fun split_mate_34_r() { if (System.getProperty("preview") != null) splitCase(0.75f, true, true) }
    @Test fun split_mate_34_l() { if (System.getProperty("preview") != null) splitCase(0.75f, false, true) }
    @Test fun split_tpl_14_r() { if (System.getProperty("preview") != null) splitCase(0.25f, true, false) }
    @Test fun split_tpl_14_l() { if (System.getProperty("preview") != null) splitCase(0.25f, false, false) }
    @Test fun split_tpl_13_r() { if (System.getProperty("preview") != null) splitCase(1f / 3, true, false) }
    @Test fun split_tpl_13_l() { if (System.getProperty("preview") != null) splitCase(1f / 3, false, false) }
    @Test fun split_tpl_12_r() { if (System.getProperty("preview") != null) splitCase(0.5f, true, false) }
    @Test fun split_tpl_12_l() { if (System.getProperty("preview") != null) splitCase(0.5f, false, false) }
    @Test fun split_tpl_23_r() { if (System.getProperty("preview") != null) splitCase(2f / 3, true, false) }
    @Test fun split_tpl_23_l() { if (System.getProperty("preview") != null) splitCase(2f / 3, false, false) }
    @Test fun split_tpl_34_r() { if (System.getProperty("preview") != null) splitCase(0.75f, true, false) }
    @Test fun split_tpl_34_l() { if (System.getProperty("preview") != null) splitCase(0.75f, false, false) }
}
