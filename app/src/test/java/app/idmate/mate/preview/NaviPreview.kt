// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.charge.ChargeChain
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.map.MenuTile
import app.idmate.mate.navi.map.NaviMenu
import app.idmate.mate.navi.map.NaviStep
import app.idmate.mate.navi.route.NaviRouteList
import app.idmate.mate.navi.route.NaviSession.Kind
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.NaviTripPlanPanel
import app.idmate.mate.navi.route.PlanHeader
import app.idmate.mate.navi.map.NaviPanel
import app.idmate.mate.navi.map.NaviPickPanel
import app.idmate.mate.navi.route.NaviPreview as NaviRoutePreview
import app.idmate.mate.navi.search.NaviSearchPanelPreview
import app.idmate.mate.navi.route.Preview
import app.idmate.mate.theme.Mate
import app.idmate.mate.ux.Taps
import app.idmate.mate.ux.navi.FakeNaviSteps
import app.idmate.mate.ux.navi.NaviUxScreen
import app.idmate.mate.ux.navi.naviReset
import java.io.File
import net.prototux.aare.ui.theme.CarTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pictures of Mate Navi's panels at the car's measure: the trip plan, the preview, the route options, the tile menus, the
 * search keyboard (from CarScreenPreview, which grew past 1200 lines), and the trip plan after the review of the operation
 * (System L-147 V2 / Navi I-111: the menu folded into the plan's header, two by two; V5: "Reiseplan ›" on
 * the tile of what is left; the route planned anew for options changed while guiding). Written to app/build/preview/.
 * Not a check - run on purpose:
 *   scripts/build.sh :app:testDebugUnitTest --tests '*NaviPreview*' -Ppreview
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class NaviPreview {
    @get:Rule val rule = createComposeRule()

    private fun car(factor: Float) = carDensity(factor)

    private fun shoot(name: String, content: @Composable () -> Unit) = rule.shootCar(name, content)

    /** System L-089, L-097: the trip plan while guiding - its header (System L-147 V2: a stop, another destination, the
     *  route options, the end), a stop tapped with its alternatives. */
    @Test fun tripPlan() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val now = 1_795_400_000_000L
        val tesla = Charger(org.maplibre.spatialk.geojson.Position(longitude = 10.0, latitude = 53.0), 250, 12, "Tesla")
        val ionity = Charger(org.maplibre.spatialk.geojson.Position(longitude = 10.5, latitude = 54.0), 350, 6, "EnBW")
        val K = NaviTripPlan.Kind.CHARGE
        val rows = listOf(
            NaviTripPlan.Row(K, NaviTripPlan.chargerName(tesla), now + 95 * 60_000L, 168_000.0, 12.0, 70.0, 22.0, tesla.network, tesla.at, tesla),
            NaviTripPlan.Row(K, NaviTripPlan.chargerName(ionity), now + 225 * 60_000L, 352_000.0, 14.0, 65.0, 19.0, ionity.network, ionity.at, ionity),
            NaviTripPlan.Row(NaviTripPlan.Kind.DESTINATION, "Ziel", now + 330 * 60_000L, 470_000.0, 21.0))
            .let { NaviTripPlan.legSpeeds(it, listOf(140, 120, 150)) }
        shoot("reiseplan") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Box(Modifier.fillMaxSize().background(Color(0xFF3A4A40))) {
                    NaviPanel(Modifier.padding(start = 16.dp, top = 140.dp, bottom = 140.dp).fillMaxWidth(0.4f)) {
                        val shell = Charger(org.maplibre.spatialk.geojson.Position(longitude = 10.01, latitude = 52.9), 300, 8, "IONITY")
                        val pickedAlt = NaviTripPlan.Option(shell, -18_000.0, 16.0)
                        NaviTripPlanPanel(rows, onBack = {}, onClose = {}, onDropCharge = {}, nowPercent = 51.0,
                            selected = tesla.at, onPick = {}, altFor = tesla, altCount = 7,
                            altPicked = pickedAlt, altList = listOf(pickedAlt,
                                NaviTripPlan.Option(Charger(org.maplibre.spatialk.geojson.Position(longitude = 10.02, latitude = 52.95), 150, 4, "Aral pulse"), 4_000.0, 10.0)),
                            onAlternatives = {}, onSwap = { _, _ -> }, header = PlanHeader({}, {}, {}, {}, {}))
                    }
                }
            }
        }
    }

    /** Navi L-035: the route as a list - left the preview right after the routes came (charging stops still being planned,
     *  startable), right the list once planned: two own stops and the destination (grip), a charging stop (X), one taken out. */
    @Test fun naviRouteList() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        fun at(lat: Double) = org.maplibre.spatialk.geojson.Position(longitude = 12.0, latitude = lat)
        val ionity = Charger(at(51.5), 350, 6, "IONITY")
        val enbw = Charger(at(52.0), 300, 8, "EnBW")
        val now = System.currentTimeMillis()
        val rows = listOf(
            NaviTripPlan.Row(NaviTripPlan.Kind.OWN, "Bäckerei Musterweg", now + 25 * 60_000L, 31_000.0, at = at(50.9)),
            NaviTripPlan.Row(NaviTripPlan.Kind.CHARGE, NaviTripPlan.chargerName(ionity), now + 95 * 60_000L, 158_000.0, 14.0, 62.0, 21.0, ionity.network, ionity.at, ionity),
            NaviTripPlan.Row(NaviTripPlan.Kind.OWN, "Freunde", now + 150 * 60_000L, 236_000.0, at = at(51.8)),
            NaviTripPlan.Row(NaviTripPlan.Kind.DESTINATION, "Musterstadt", now + 215 * 60_000L, 301_000.0, arrivePercent = 24.0, at = at(52.3)))
        val p = Preview("Musterstadt", 301.0, 215.0, 52.3, 24.0, false,
            plan = rows.filter { it.kind != NaviTripPlan.Kind.CHARGE }, pending = true,
            speed = run {
                fun res(min: Double) = ChargeChain.Result(emptyList(), 24.0, 0.0, 0.0, min, 0, 0L)
                ChargeSpeed.Advice(listOf(130, 140), listOf(158_000.0, 301_000.0), res(215.0),
                    listOf(ChargeSpeed.Option(130, res(216.0)), ChargeSpeed.Option(150, res(219.0))))
            },
            styles = mapOf(TravelSpeed.Style.EFFICIENT to (232.0 to 1),
                TravelSpeed.Style.OPTIMAL to (215.0 to 1), TravelSpeed.Style.FAST to (221.0 to 2)))
        shoot("navi-routenliste") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Row(Modifier.padding(start = 16.dp, top = 130.dp, bottom = 130.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    // the preview as the car shows it (scrolled to the top), and the list on its own as it scrolls into view
                    NaviPanel(Modifier.size(560.dp, 830.dp)) {
                        NaviRoutePreview(p, null, "Musterstadt", emptyList(), 0, 0, onPick = {}, onStart = {}, onBack = {}, onClose = {}, canPlan = true,
                            style = TravelSpeed.Style.OPTIMAL, onStyle = {})
                    }
                    NaviPanel(Modifier.size(560.dp, 830.dp)) {
                        NaviRouteList(rows, listOf(enbw), true, { emptyList() }, false, {}, { _, _ -> }, {}, {}, {}, {}, {})
                    }
                }
            }
        }
    }

    private fun sampleStops(): List<NaviTripPlan.Row> {
        fun at(lat: Double) = org.maplibre.spatialk.geojson.Position(longitude = 12.0, latitude = lat)
        val c = Charger(at(51.5), 350, 6, "IONITY")
        return listOf(
            NaviTripPlan.Row(NaviTripPlan.Kind.OWN, "Bäckerei", 0L, 31_000.0, at = at(50.9)),
            NaviTripPlan.Row(NaviTripPlan.Kind.CHARGE, NaviTripPlan.chargerName(c), 0L, 158_000.0, 14.0, 62.0, 21.0, c.network, charger = c),
            NaviTripPlan.Row(NaviTripPlan.Kind.DESTINATION, "Musterstadt", 0L, 301_000.0, arrivePercent = 24.0, at = at(52.3)))
    }

    @Test fun shortDisplays() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val plan = sampleStops()
        shoot("navi-stopps-niedrig") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Row(Modifier.padding(start = 16.dp, top = 120.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (width in listOf(404, 560)) {
                        NaviPanel(Modifier.size(width.dp, 360.dp)) {
                            NaviTripPlanPanel(plan, onBack = null, onClose = {}, nowPercent = 55.0,
                                header = PlanHeader({}, {}, {}, {}, {}), onEdit = {}, onDropCharge = {}, onDropOwn = {})
                        }
                    }
                    Box(Modifier.size(480.dp, 320.dp)) {
                        NaviPickPanel {
                            app.idmate.mate.navi.map.NaviMapPick("Ladepark", true, {}, {}, {}, plan[1].charger)
                        }
                    }
                }
            }
        }
    }

    @Test fun stopWidths() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val plan = sampleStops()
        shoot("navi-stopps-geteilt") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Row(Modifier.padding(start = 16.dp, top = 120.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (width in listOf(230, 320, 560)) {
                        NaviPanel(Modifier.size(width.dp, 700.dp)) {
                            NaviRouteList(plan, emptyList(), true, { emptyList() }, false, {}, { _, _ -> }, {}, {}, {}, {}, {}, onRemoveOwn = {})
                        }
                    }
                    NaviPanel(Modifier.size(420.dp, 700.dp)) {
                        app.idmate.mate.navi.route.ChargeLevelChips(62.0, null) {}
                    }
                }
            }
        }
    }

    /** Navi L-070: the card for a closed road the route goes round, and the note with the routes (L-069). */
    @Test fun naviClosure() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val p = Preview("Musterstadt", 301.0, 215.0, 52.3, 24.0, false)
        shoot("navi-sperrung") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Box(Modifier.fillMaxSize().padding(top = 130.dp, bottom = 130.dp)) {
                    NaviPanel(Modifier.padding(start = 16.dp).size(560.dp, 830.dp)) {
                        NaviRoutePreview(p, null, "Musterstadt", emptyList(), 0, 0, onPick = {}, onStart = {}, onBack = {}, onClose = {}, canPlan = true,
                            note = "Sperrung A9 (Unfall) · Route führt darum herum · etwa 38 min länger")
                    }
                    app.idmate.mate.navi.charge.NaviClosureCard("Achtung: Sperrung A9", "Unfall · Route führt darum herum · etwa 38 min länger",
                        Modifier.align(Alignment.TopEnd).padding(16.dp).widthIn(max = 620.dp)) {}
                }
            }
        }
    }

    /** First change just the style, then choose the other road. */
    @Test fun naviRoadAndStyle() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val main = Preview("Musterstadt", 30.0, 35.0, 4.7, 35.0, false,
            styles = TravelSpeed.Style.entries.associateWith { 34.0 to 0 })
        val delays = mapOf(Kind.FAST to 5, Kind.ALT to 0)
        shoot("navi-strecke-fahrstil") {
            CompositionLocalProvider(LocalDensity provides car(0.94f)) {
                Row(Modifier.fillMaxSize().padding(top = 130.dp, bottom = 130.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for ((style, chosen) in listOf(TravelSpeed.Style.OPTIMAL to 0, TravelSpeed.Style.EFFICIENT to 0,
                        TravelSpeed.Style.EFFICIENT to 1)) {
                        val other = if (style == TravelSpeed.Style.EFFICIENT) Preview("Musterstadt", 33.0, 37.0, 4.9, 35.0, false)
                            else Preview("Musterstadt", 33.0, 36.0, 5.2, 34.0, false)
                        val roads = listOf(Kind.FAST to main, Kind.ALT to other)
                        NaviPanel(Modifier.width(560.dp)) {
                            NaviRoutePreview(roads[chosen].second, null, "Musterstadt", roads, chosen, 0,
                                onPick = {}, onStart = {}, onBack = {}, onClose = {}, canPlan = true,
                                style = style, onStyle = {}, delays = delays)
                        }
                    }
                }
            }
        }
    }

    /** Navi L-081: the best, the fastest and the shortest - before the traffic, with a jam on the fastest, and only two. */
    @Test fun naviBestFastestShortest() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        fun road(km: Double, minutes: Double, kwh: Double, at: Double) = Preview("Musterstadt", km, minutes, kwh, at, false,
            styles = TravelSpeed.Style.entries.associateWith { minutes to 0 })
        val roads = listOf(Kind.BEST to road(82.4, 80.5, 14.1, 61.0), Kind.FAST to road(94.1, 77.9, 18.3, 55.0), Kind.SHORT to road(75.4, 85.6, 12.6, 63.0))
        shoot("navi-optimal-schnellste-kuerzeste") {
            CompositionLocalProvider(LocalDensity provides car(0.94f)) {
                Row(Modifier.fillMaxSize().padding(top = 130.dp, bottom = 130.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for ((shown, chosen, delays) in listOf(Triple(roads, 0, emptyMap<Kind, Int>()),
                        Triple(roads, 0, mapOf(Kind.BEST to 0, Kind.FAST to 12, Kind.SHORT to 0)),
                        Triple(listOf(roads[0], Kind.ALT to road(97.6, 89.0, 17.0, 57.0)), 0, emptyMap()))) {
                        NaviPanel(Modifier.width(560.dp)) {
                            NaviRoutePreview(shown[chosen].second, null, "Musterstadt", shown, chosen, 0,
                                onPick = {}, onStart = {}, onBack = {}, onClose = {}, canPlan = true,
                                style = TravelSpeed.Style.OPTIMAL, onStyle = {}, delays = delays)
                        }
                    }
                }
            }
        }
    }

    /** Navi L-068 (a), L-069 (b): the routes to choose with the traffic on each, and the choice at a closed road. */
    @Test fun naviRouteChoice() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val fast = Preview("Musterstadt", 301.0, 215.0, 52.3, 24.0, false)
        val eco = Preview("Musterstadt", 296.0, 228.0, 48.9, 29.0, false)
        val alt = Preview("Musterstadt", 322.0, 231.0, 55.0, 19.0, false)
        val opts = listOf(Kind.FAST to fast, Kind.SHORT to eco, Kind.ALT to alt)
        val delays = mapOf(Kind.FAST to 38, Kind.SHORT to 12, Kind.ALT to 0)
        shoot("navi-routenwahl") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Row(Modifier.padding(start = 16.dp, top = 130.dp, bottom = 130.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    NaviPanel(Modifier.size(560.dp, 830.dp)) {
                        NaviRoutePreview(fast, null, "Musterstadt", opts, 0, 0, onPick = {}, onStart = {}, onBack = {}, onClose = {}, canPlan = true,
                            note = "Sperrung A9 (Unfall) · Route führt darum herum · etwa 38 min länger", delays = delays,
                            noteAction = net.prototux.aare.R.string.detour_stay to {})
                    }
                    NaviPanel(Modifier.size(560.dp, 830.dp)) {
                        NaviRoutePreview(fast, null, "Musterstadt", opts.take(1), 0, 0, onPick = {}, onStart = {}, onBack = {}, onClose = {}, canPlan = true,
                            note = "Sperrung A9 (Unfall) · Route führt hindurch", delays = delays, noteAction = net.prototux.aare.R.string.detour_take_round to {})
                    }
                }
            }
        }
    }

    /** Same route preview in a quarter, a third, a low split with a closure and the full panel. */
    @Test fun splitRouteChoice() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val roads = listOf(Kind.BEST to Preview("Musterstadt", 82.4, 80.5, 14.0, 60.0, false),
            Kind.FAST to Preview("Musterstadt", 94.1, 77.9, 18.0, 55.0, false),
            Kind.SHORT to Preview("Musterstadt", 75.4, 85.6, 12.5, 62.0, false))
        shoot("navi-routenwahl-geteilt") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Row(Modifier.padding(start = 16.dp, top = 120.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (width in listOf(230, 320, 350, 560)) {
                        val low = width == 350
                        NaviPanel(Modifier.size(width.dp, if (low) 420.dp else 700.dp)) {
                            NaviRoutePreview(roads.first().second, null, "Musterstadt", roads, 0, 15, onPick = {}, onStart = {}, onBack = {}, onClose = {},
                                note = if (low) "Sperrung wegen Straßenbauarbeiten zwischen zwei Anschlussstellen · Route führt darum herum · etwa 38 min länger" else null,
                                noteAction = if (low) net.prototux.aare.R.string.detour_stay to {} else null,
                                style = TravelSpeed.Style.OPTIMAL, onStyle = {})
                        }
                    }
                }
            }
        }
    }

    /** Navi L-071: the route options as the car shows them; beside them those of a trip from IDmate (L-082), and its button. */
    @Test fun naviOptions() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("navi-routenoptionen") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Box(Modifier.fillMaxSize().padding(top = 130.dp, bottom = 130.dp)) {
                    NaviPanel(Modifier.padding(start = 16.dp).size(560.dp, 830.dp)) { app.idmate.mate.navi.route.NaviRouteOptions(onBack = {}, onClose = {}) }
                    NaviPanel(Modifier.padding(start = 600.dp).size(560.dp, 830.dp)) { app.idmate.mate.navi.route.NaviRouteOptions(onBack = {}, onClose = {},
                        trip = app.idmate.mate.navi.route.TripRules(app.idmate.mate.navi.search.Places.Place("x", "", "Musterstadt", "", 54.0, 13.0),
                            atDestination = 25.0, chargeUpTo = 80.0, preferred = setOf("ionity", "enbw"), only = true,
                            avoid = app.idmate.mate.navi.route.RouteOptions(avoidTolls = true))) }
                    app.idmate.mate.navi.map.NaviResumeButton("Musterstadt · 2 Ladestopps", Modifier.padding(start = 1180.dp), {}, {},
                        label = androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.mate_navi_idmate_plan_later, "02.01.27, 07:30"))
                }
            }
        }
    }

    /** Navi L-032: the tile menu with back, keyboard and microphone at the driver's side - left-hand drive, right-hand drive. */
    @Test fun naviHubDriverSide() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("navi-menue-fahrerseite") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Column(Modifier.fillMaxSize().padding(top = 130.dp, bottom = 130.dp, start = 16.dp, end = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    listOf(false, true).forEach { right ->
                        val tiles = listOf(MenuTile(Icons.Rounded.Search, "Zwischenziel hinzufügen") {},
                            MenuTile(Icons.Rounded.Search, "Ziel ändern") {})
                        NaviMenu("Musterstadt", tiles, Modifier.weight(1f), null, {}, {}, {}, right)
                    }
                }
            }
        }
    }

    /** I-191 round 4: the tile menu narrow (a third of the screen, in the split view) with a long title and many tiles. */
    @Test fun naviMenuNarrow() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("i191-navi-menue-schmal") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Row(Modifier.fillMaxSize().padding(top = 130.dp, bottom = 130.dp, start = 16.dp, end = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    val tiles = listOf("Zwischenziel hinzufügen", "Ziel ändern", "Ladestopp suchen", "Routenoptionen", "Strecke meiden",
                        "Führung beenden", "Rastplätze entlang der Route").map { MenuTile(Icons.Rounded.Search, it) {} }
                    NaviMenu("Hauptbahnhof Frankfurt am Main, Am Hauptbahnhof", tiles, Modifier.width(520.dp), null, {}, {}, {})
                    NaviMenu("Musterstadt", tiles.take(3), Modifier.width(420.dp), {}, {}, null, null, true)
                }
            }
        }
    }

    /** Navi I-033: the search keyboard while driving - typing (the count below), then resting (dimmed, the count). */
    @Test fun naviKeyboardRest() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CarTheme(night = Mate.night) {
                CompositionLocalProvider(LocalDensity provides car(1f)) {
                    Box(Modifier.size(1920.dp, 1080.dp).background(if (Mate.night) Color(0xFF101418) else Color(0xFFDDE6DA))) {
                        NaviPanel(Modifier.padding(16.dp).fillMaxHeight().fillMaxWidth(0.62f)) {
                            NaviSearchPanelPreview()
                        }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("q").performClick()
        fun save(name: String) {
            val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
            File(File("build/preview").apply { mkdirs() }, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        var open = false; var rest = false
        repeat(40) {
            rule.mainClock.advanceTimeBy(500)
            if (!open && rule.onAllNodesWithText("3 s").fetchSemanticsNodes().isNotEmpty()) { save("navi-tastatur-offen"); open = true }
            if (!rest && rule.onAllNodesWithText("Pause", substring = true).fetchSemanticsNodes().isNotEmpty()) {
                // a tap on the resting keyboard does nothing: the text stays "q"
                rule.onNodeWithText("w").performClick(); rule.mainClock.advanceTimeBy(100)
                save("navi-tastatur-pause"); rest = true
            }
        }
        rule.mainClock.autoAdvance = true
    }

    /** System L-147 V2: the trip plan's header - on the whole screen (560 dp) and in a quarter split (404 dp), two by two. */
    @Test fun planHeader() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val f = FakeNaviSteps(androidx.test.core.app.ApplicationProvider.getApplicationContext()).apply { guide() }
        shoot("l147-reiseplan-kopf") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Row(Modifier.padding(start = 16.dp, top = 130.dp, bottom = 130.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    listOf(560.dp, 404.dp).forEach { w ->
                        NaviPanel(Modifier.width(w).fillMaxHeight()) {
                            NaviTripPlanPanel(f.rows(), onBack = null, onClose = {}, nowPercent = 64.0, onDropCharge = {},
                                header = PlanHeader({}, {}, {}, {}, {}))
                        }
                    }
                }
            }
        }
    }

    /**
     * System L-147 V2 / V5 as the driver goes: the tile of what is left with "Reiseplan ›", the plan with its header, the
     * route options changed while guiding with "Route neu berechnet".
     */
    @Test fun planWhileGuiding() { if (System.getProperty("preview") == null) return
        val context = naviReset()
        val f = FakeNaviSteps(context).apply { guide(); controlsShown = true }
        rule.setContent { NaviUxScreen(f) }
        rule.savePicture("l147-navi-ankunft-reiseplan")
        Taps(rule).tap("Reiseplan")
        rule.savePicture("l147-navi-reiseplan")
        Taps(rule).apply { tap("Routenoptionen"); tap("Autobahnen meiden") }
        rule.mainClock.advanceTimeBy(app.idmate.mate.navi.map.OPTIONS_SETTLE_MS + 200)
        rule.savePicture("l147-navi-route-neu-berechnet")
        net.prototux.aare.Settings(context).avoidMotorways = false
    }

    /** System L-147 V2: the plan in a quarter split - its four keys two by two, the symbols above the words. */
    @Test fun planInAQuarterSplit() { if (System.getProperty("preview") == null) return
        val f = FakeNaviSteps(naviReset()).apply { guide(); panel = NaviStep.Plan }
        rule.setContent { NaviUxScreen(f, planWidth = 404.dp) }
        rule.savePicture("l147-navi-reiseplan-viertel")
    }

    /** System L-147 V2: a plan narrower than any of the car's splits - "Mehr", and the menu it opens. */
    @Test fun planTooNarrow() { if (System.getProperty("preview") == null) return
        val f = FakeNaviSteps(naviReset()).apply { guide(); panel = NaviStep.Plan }
        rule.setContent { NaviUxScreen(f, planWidth = 300.dp) }
        Taps(rule).tap("Mehr")
        rule.savePicture("l147-navi-mehr")
    }
}
