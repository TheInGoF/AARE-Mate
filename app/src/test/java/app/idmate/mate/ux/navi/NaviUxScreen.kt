// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux.navi

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.navi.charge.NaviCharge
import app.idmate.mate.navi.guide.NaviEta
import app.idmate.mate.navi.guide.NaviSpeed
import app.idmate.mate.navi.guide.SignFixCard
import app.idmate.mate.navi.map.NaviDebug
import app.idmate.mate.navi.map.NaviListsStep
import app.idmate.mate.navi.map.NaviMenuStep
import app.idmate.mate.navi.map.NaviOptionsStep
import app.idmate.mate.navi.map.NaviReplannedHint
import app.idmate.mate.navi.map.NaviStep
import app.idmate.mate.navi.map.OPTIONS_SETTLE_MS
import app.idmate.mate.navi.map.Purpose
import app.idmate.mate.navi.map.VoiceButton
import app.idmate.mate.navi.map.naviPickTitle
import app.idmate.mate.navi.map.planHeader
import app.idmate.mate.navi.route.NaviTripPlanPanel
import app.idmate.mate.navi.map.CancelButton
import app.idmate.mate.navi.map.NaviDestinationButton
import app.idmate.mate.navi.map.NaviPanel
import app.idmate.mate.navi.search.NaviPlaces
import app.idmate.mate.navi.route.NaviPreview
import app.idmate.mate.navi.search.NaviRecent
import app.idmate.mate.navi.map.NaviResumeButton
import app.idmate.mate.navi.search.NaviSearchPanel
import app.idmate.mate.navi.search.NaviSearchStart
import app.idmate.mate.navi.search.Places
import app.idmate.mate.theme.Mate
import app.idmate.mate.ux.CarFrame
import app.idmate.mate.ux.MAX_TAPS
import app.idmate.mate.ux.Taps
import app.idmate.mate.ux.said
import app.idmate.mate.ux.shownMap
import net.prototux.aare.R
import net.prototux.aare.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/*
 * System L-147: Mate Navi on the car screen for the click paths - the panel steps as the screen draws them (NaviPanels),
 * with the sample drive behind them (FakeNaviSteps) and a placeholder for the map (MapLibre and the route server do not
 * run in the JVM). A tap on the map shows the controls, as on the real one.
 */

/** The map's placeholder, as the car screen's tests name it. */
internal val NAVI_MAP = shownMap("Mate Navi")

/**
 * Mate Navi in the car's frame (1920 x 1080 px at 183 dpi, the car's bars kept free); [planWidth] is the panel's width -
 * 560 dp as on the whole screen, about 404 dp in a quarter split.
 */
@Composable
internal fun NaviUxScreen(f: FakeNaviSteps, planWidth: Dp = 560.dp) {
    CarFrame {
        // Mate Navi is drawn in the car's measure, the shell around it larger (Settings.SHELL_BASE)
        val shell = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(shell.density / Settings.SHELL_BASE, shell.fontScale)) {
            Box(Modifier.fillMaxSize()) { NaviUxPanels(f, planWidth) }
        }
    }
}

/** The panels over the placeholder map, above what the controls cover (nothing in [NaviUxScreen], the bar in the preview's matrix). */
@Composable
internal fun BoxScope.NaviUxPanels(f: FakeNaviSteps, planWidth: Dp) {
    Box(Modifier.fillMaxSize().background(Color(0xFF2B3A2E)).clickable { f.controlsShown = true }, contentAlignment = Alignment.Center) {
        Text(NAVI_MAP, color = Color.White)
    }
    val below = net.prototux.aare.host.templates.LocalCarBottomInset.current + 12.dp
    val panelMod = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 16.dp, bottom = below).width(planWidth)
    val hubMod = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = below + 4.dp)
    val title = naviPickTitle(f.purpose, replacing = false)
    if (f.signCard) SignFixCard(f.sign, 100, Modifier.align(Alignment.TopEnd).padding(16.dp).width(620.dp), onPick = { f.sign = it; f.signCard = false }, onClose = { f.signCard = false })
    when (val st = f.panel) {
        NaviStep.None -> Column(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = below), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!f.guiding) {
                f.resume?.let { r -> NaviResumeButton(r.name, Modifier, onGo = { f.purpose = Purpose.NEW; f.pickPlace(r) }, onForget = { f.resume = null }) }
                NaviDestinationButton(Modifier) { f.openLists(Purpose.NEW) }
            } else {
                // the controls after a tap on the map (NaviTripTiles), the tile of what is left with its key "Reiseplan ›" (V5)
                if (f.controlsShown) Row(verticalAlignment = Alignment.CenterVertically) {
                    CancelButton(Modifier.heightIn(min = 64.dp), label = R.string.mate_navi_menu_end) { f.end() }
                    Spacer(Modifier.width(12.dp))
                    VoiceButton(f.voice) { f.voice = f.voice.next() }
                }
                NaviSpeed(68.0, f.sign, Modifier, onSign = { f.signCard = true })
                NaviEta(182_000.0, 7_300.0, Modifier, charge = NaviCharge.Arrival(21.0, false), planKey = true) { f.panel = NaviStep.Plan }
            }
        }
        NaviStep.Lists -> NaviListsStep(f, title, hubMod, driverOnRight = false)
        NaviStep.Menu -> NaviMenuStep(f, hubMod, driverOnRight = false)
        NaviStep.Plan -> NaviPanel(panelMod) {
            NaviTripPlanPanel(f.rows(), onBack = null, onClose = { f.panel = NaviStep.None }, header = f.planHeader(), nowPercent = 64.0,
                selected = f.selected, onPick = { r -> f.selected = r.charger?.at ?: r.at },
                altFor = f.altFor, altCount = if (f.altFor != null) 1 else 0, altPicked = f.altPicked,
                altList = if (f.altFor != null) listOf(NaviSample.alternative) else emptyList(), onAltPick = { f.altPicked = it },
                onAlternatives = { f.altFor = it }, onAltClose = { f.altFor = null; f.altPicked = null }, onSwap = { old, c -> f.swap(old, c) },
                onDropCharge = { c -> f.panel = NaviStep.None; f.dropCharge(c) },
                onLevel = { ch, pct -> f.levels[ch] = pct; f.log += "level:${ch.operator}:${pct?.toInt()}" }, levelFor = { f.levels[it] })
        }
        NaviStep.Search -> NaviPanel(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 16.dp, bottom = below).fillMaxHeight()
            .fillMaxWidth(net.prototux.aare.media.KEYBOARD_SHARE)) {
            NaviSearchPanel(NaviSample.car, driving = false, categories = NaviSample::found, alongRoute = f.guiding, title = title,
                onPick = { h -> f.pickPlace(Places.Place("search", "", h.name, h.address, h.at.latitude, h.at.longitude)) },
                onBack = { f.panel = NaviStep.Lists }, onClose = { f.panel = NaviStep.None })
        }
        NaviStep.Recent -> NaviPanel(panelMod) {
            NaviRecent(NaviSample.pins(), onPick = { p -> f.pickPlace(Places.Place("recent", "", p.name, "", p.at.latitude, p.at.longitude)) },
                onBack = { f.panel = NaviStep.Lists }, onClose = { f.panel = NaviStep.None })
        }
        is NaviStep.List -> NaviPanel(panelMod) {
            NaviPlaces(f.book, st.category, NaviSample.car, onPlace = { f.pickPlace(it) }, onOrder = {},
                onBack = { f.panel = NaviStep.Lists }, onClose = { f.panel = NaviStep.None })
        }
        is NaviStep.Options -> NaviOptionsStep(f, st, panelMod)
        is NaviStep.Preview -> NaviPanel(panelMod) {
            NaviPreview(NaviSample.preview(st.place.name), null, st.place.name, emptyList(), 0, 0, onPick = {}, onStart = { f.start(st.place) },
                onBack = { f.panel = NaviStep.Lists }, onClose = { f.panel = NaviStep.None }, onOptions = { f.panel = NaviStep.Options(st) }, canPlan = true)
        }
        is NaviStep.Pick -> Unit
    }
    // System L-147 V2: the route planned anew for the options changed, top right
    if (f.replans > 0 && f.guiding) NaviReplannedHint(Modifier.align(Alignment.TopEnd).padding(16.dp).widthIn(max = 620.dp))
}

/**
 * Everything kept beside the screen starts afresh: nothing avoided, the sample's places saved (the search reads them), no
 * search begun, no animations.
 */
internal fun naviReset(): Context {
    val context = ApplicationProvider.getApplicationContext<Context>()
    Mate.init(context)
    Settings(context).apply { carAnimations = false; avoidMotorways = false; avoidTolls = false; avoidFerries = false; avoidBorders = false }
    Places.save(context, NaviSample.book())
    NaviSearchStart.kept = ""; NaviSearchStart.category = null; NaviSearchStart.tag = null; NaviSearchStart.voice = false
    NaviDebug.searchQuery = null
    return context
}

/** Mate Navi with the sample drive, changed by [setup] first. */
internal fun ComposeContentTestRule.showNavi(planWidth: Dp = 560.dp, setup: FakeNaviSteps.() -> Unit = {}): NaviUx {
    val f = FakeNaviSteps(ApplicationProvider.getApplicationContext()).apply(setup)
    setContent { NaviUxScreen(f, planWidth) }
    waitForIdle()
    return NaviUx(this, f)
}

/** Mate Navi under test: the stand-in behind its steps, and a new count of taps for each task. */
internal class NaviUx(val rule: ComposeContentTestRule, val f: FakeNaviSteps) {
    fun task() = Taps(rule)

    fun shows(text: String) = assertTrue("not on the screen: $text", rule.onAllNodes(said(text)).fetchSemanticsNodes().isNotEmpty())

    fun lacks(text: String) = assertTrue("still on the screen: $text", rule.onAllNodes(said(text)).fetchSemanticsNodes().isEmpty())

    /** Waits for a text found off the main thread (the categories, the own places in the search). */
    fun waitFor(text: String, substring: Boolean = false) =
        rule.waitUntil(5_000) { rule.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty() }

    /** The time after the last switch of the route options in which they take effect, passed. */
    fun settle() { rule.mainClock.advanceTimeBy(OPTIONS_SETTLE_MS + 200); rule.waitForIdle() }
}

/** Task [id] of Mate Navi done: its taps (with [notRun] a JVM test cannot play) are the catalog's, at most its limit and five. */
internal fun Taps.naviDone(id: String, notRun: Int = 0) {
    val t = NaviUxTasks.of(id)
    val total = count + notRun
    assertTrue("$id ${t.name} (${t.way}): $total Taps, Grenze ${t.limit}", total <= t.limit && total <= MAX_TAPS)
    assertEquals("$id ${t.name} (${t.way})", t.after, total)
}
