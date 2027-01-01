// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeTargetCard
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.NaviCharge
import app.idmate.mate.navi.charge.NaviChargeHint
import app.idmate.mate.navi.charge.NaviChargeWatch
import app.idmate.mate.navi.charge.NaviPreheatHint
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.NaviLimits
import app.idmate.mate.navi.guide.NaviSpeed
import app.idmate.mate.navi.guide.NaviSpeedSource
import app.idmate.mate.navi.guide.NaviTravelSpeedCard
import app.idmate.mate.navi.map.NaviReplannedHint
import app.idmate.mate.navi.traffic.NaviTrafficSigns
import app.idmate.mate.navi.traffic.TrafficSign
import app.idmate.mate.navi.vehicle.NaviPreheat
import app.idmate.mate.theme.Mate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pictures of what Mate Navi shows while guiding, at the car's measure: the turn card, the speed, the tile of what is left,
 * the hints top right, the charge target, the traffic signs and the manoeuvres' arrows (from CarScreenPreview, which grew
 * past 1200 lines), and after the review of the operation (System L-147 V5: "Reiseplan ›" on the tile of what is left;
 * V2: "Route neu berechnet"). Written to app/build/preview/. Not a check - run on purpose:
 *   scripts/build.sh :app:testDebugUnitTest --tests '*NaviGuidePreview*' -Ppreview
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class NaviGuidePreview {
    @get:Rule val rule = createComposeRule()

    private fun car(factor: Float) = carDensity(factor)

    private fun shoot(name: String, content: @Composable () -> Unit) = rule.shootCar(name, content)

    private val icon = androidx.car.app.model.CarIcon.ALERT

    /** Navi L-056: the speed tile - by GPS, by the car, without a limit, with the speed recommended. */
    @Test fun speedTile() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("tempofeld") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Column(Modifier.fillMaxSize().background(Color(0xFF3A4A40)).padding(top = 160.dp, start = 60.dp), verticalArrangement = Arrangement.spacedBy(30.dp)) {
                    NaviSpeed(118.0, 120, Modifier, NaviSpeedSource.From.GPS)
                    NaviSpeed(123.0, 120, Modifier, NaviSpeedSource.From.CAR)
                    NaviSpeed(48.0, 50, Modifier, null)
                    // Navi L-056: the speed recommended, where the road allows more
                    NaviSpeed(152.0, NaviLimits.UNLIMITED, Modifier, NaviSpeedSource.From.CAR, adviseKmh = 140)
                    NaviSpeed(128.0, 130, Modifier, NaviSpeedSource.From.CAR, adviseKmh = 110)
                }
            }
        }
    }

    /** Navi L-027: the signs to choose from, on the whole screen and beside another area. */
    @Test fun signFix() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("schild-korrektur") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Box(Modifier.fillMaxSize().background(Color(0xFF3A4A40))) {
                    app.idmate.mate.navi.guide.SignFixCard(100, 100, Modifier.align(Alignment.TopEnd).padding(top = 60.dp, end = 40.dp).widthIn(max = 620.dp), {}, {})
                    app.idmate.mate.navi.guide.SignFixCard(NaviLimits.UNLIMITED, 0, Modifier.align(Alignment.TopStart).padding(top = 60.dp, start = 40.dp).widthIn(max = 400.dp), {}, {})
                    NaviSpeed(68.0, 100, Modifier.align(Alignment.BottomStart).padding(40.dp), NaviSpeedSource.From.GPS, onSign = {})
                }
            }
        }
    }

    /** Navi L-062: the charge target at a charging stop. */
    @Test fun chargeTarget() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val ionity = Charger(org.maplibre.spatialk.geojson.Position(longitude = 10.5, latitude = 54.0), 350, 6, "IONITY")
        val stop = ChargePlanner.Stop(ionity, 100_000.0, 12.0, 70.0, 22.0)
        val k = NaviKeep
        shoot("ladeziel") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Column(Modifier.fillMaxSize().background(Color(0xFF3A4A40)).padding(top = 160.dp, start = 60.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    ChargeTargetCard(k.targetFrom(41.0, 70.0, 5.0, 80.0, true, "EnBW · 300 kW", 120) { 14.0 }, stop, Modifier.size(640.dp, 110.dp)) {}
                    ChargeTargetCard(k.targetFrom(78.0, 70.0, 5.0, 80.0, false, "Musterstadt", 130) { 0.0 }, null, Modifier.size(640.dp, 110.dp))
                }
            }
        }
    }

    /** Navi L-058: the travel speed for today. */
    @Test fun travelSpeed() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("reisetempo") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Box(Modifier.fillMaxSize().background(Color(0xFF3A4A40))) {
                    NaviTravelSpeedCard(null, Modifier.align(Alignment.TopEnd).padding(top = 110.dp, end = 40.dp).then(Modifier.size(560.dp, 640.dp)), {}, {},
                        style = TravelSpeed.Style.EFFICIENT)
                }
            }
        }
    }

    /** Navi P-041: the incidents as signs - road works now with the worker and his heap (Zeichen 123), large and small;
     *  a lane closed as Zeichen 120 (narrows), only a closed road with the red ring. */
    @Test fun trafficSigns() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("verkehrszeichen") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Column(Modifier.fillMaxSize().padding(top = 160.dp, start = 60.dp), verticalArrangement = Arrangement.spacedBy(40.dp)) {
                    listOf(220.dp, 64.dp, 28.dp).forEach { sz ->
                        Row(horizontalArrangement = Arrangement.spacedBy(30.dp)) {
                            listOf(9, 6, 1, 14, 7, 0, 8).forEach { k -> TrafficSign(k, sz) }
                        }
                    }
                    // the map's bitmaps: road works on the route (40 px) beside a closure's X (30 px), at their size and enlarged
                    Row(horizontalArrangement = Arrangement.spacedBy(30.dp), verticalAlignment = Alignment.CenterVertically) {
                        val works = NaviTrafficSigns.rememberSignImage(9, 40)
                        val closed = androidx.compose.runtime.remember { NaviTrafficSigns.closedImage(30, false) }
                        androidx.compose.foundation.Image(works, null)
                        androidx.compose.foundation.Image(closed, null)
                        androidx.compose.foundation.Image(works, null, Modifier.size(160.dp))
                    }
                }
            }
        }
    }

    /** 19.11.2026: every manoeuvre's arrow with its meaning, to check them for their sense. */
    @Test fun maneuverArrows() { if (System.getProperty("preview") == null) return
        val M = androidx.car.app.navigation.model.Maneuver::class.java
        val types = M.fields.filter { it.name.startsWith("TYPE_") }.map { it.name.removePrefix("TYPE_") to it.getInt(null) }.sortedBy { it.second }
        shoot("pfeile") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxSize().padding(start = 20.dp, top = 130.dp, end = 20.dp)) {
                    types.forEach { (name, t) ->
                        Column(Modifier.size(150.dp, 100.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            net.prototux.aare.host.templates.TurnGlyph(t, 0, 48.dp, Color.White)
                            Text(name.lowercase(), color = Color.White, fontSize = androidx.compose.ui.unit.TextUnit(10f, androidx.compose.ui.unit.TextUnitType.Sp), maxLines = 2)
                        }
                    }
                }
            }
        }
    }

    /** Navi L-029 step F: the hints of the rolling planning top right - a stop moved (no "Neu planen"), the level too low. */
    @Test fun chargeHints() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("ladestopp-hinweise") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Box(Modifier.fillMaxSize()) {
                    Column(Modifier.align(Alignment.TopEnd).padding(top = 120.dp, end = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        val w = Modifier.size(620.dp, 76.dp)
                        NaviChargeHint(NaviChargeWatch.Result(
                            NaviChargeWatch.Verdict.MOVED, 12.0, "Ladestopp verlegt: IONITY · 300 kW, in 84 km"), w, {}, {})
                        NaviChargeHint(NaviChargeWatch.Result(
                            NaviChargeWatch.Verdict.MOVED, 15.0, "Kein weiterer Ladestopp nötig"), w, {}, {})
                        NaviChargeHint(NaviChargeWatch.Result(
                            NaviChargeWatch.Verdict.TOO_LOW, 6.0), w, {}, {})
                    }
                }
            }
        }
    }

    /** Navi N-019 step 1: the hint to warm the battery before a fast charger, top right. */
    @Test fun preheatHint() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("batterie-vorheizen") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Box(Modifier.fillMaxSize()) {
                    NaviPreheatHint(NaviPreheat.Advice(48.0, 4.0, 8.0, 20.0),
                        Modifier.align(Alignment.TopEnd).padding(top = 120.dp, end = 16.dp).widthIn(max = 620.dp)) {}
                    // Navi L-053: the heating seen - the same place, a statement now
                    NaviPreheatHint(null, Modifier.align(Alignment.TopEnd).padding(top = 220.dp, end = 16.dp).widthIn(max = 620.dp),
                        NaviPreheat.HeatingNow(9.0, 21.0, 64.0, 4.0)) {}
                }
            }
        }
    }

    /** Navi L-074: the turn card with the distance above the arrow in a pillar that bulges below the card. */
    @Test fun turnCard() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        fun step(name: String, type: Int) = androidx.car.app.navigation.model.Step.Builder(name)
            .setManeuver(androidx.car.app.navigation.model.Maneuver.Builder(type).setIcon(icon).build()).setRoad(name).build()
        fun info(m: Double, unit: Int, a: androidx.car.app.navigation.model.Step, b: androidx.car.app.navigation.model.Step?) =
            androidx.car.app.navigation.model.RoutingInfo.Builder().setCurrentStep(a, androidx.car.app.model.Distance.create(m, unit)).apply { b?.let { setNextStep(it) } }.build()
        val left = androidx.car.app.navigation.model.Maneuver.TYPE_TURN_NORMAL_LEFT
        val right = androidx.car.app.navigation.model.Maneuver.TYPE_TURN_NORMAL_RIGHT
        shoot("abbiegefeld") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Row(Modifier.fillMaxSize().padding(top = 140.dp, start = 20.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    app.idmate.mate.navi.guide.NaviTurnCard(info(350.0, androidx.car.app.model.Distance.UNIT_METERS, step("Dr.-Friedrichs-Ring", left), null), null, Modifier.widthIn(min = 560.dp, max = 560.dp))
                    app.idmate.mate.navi.guide.NaviTurnCard(info(12.4, androidx.car.app.model.Distance.UNIT_KILOMETERS, step("A 9 Richtung Berlin, Leipzig", right),
                        step("Musterstraße", left)), androidx.car.app.model.Distance.create(800.0, androidx.car.app.model.Distance.UNIT_METERS), Modifier.widthIn(min = 560.dp, max = 560.dp), exit = "14")
                }
            }
        }
    }

    /** Navi I-102: the turn card with a picked red, blue and yellow - what stands on the dark step has to read. */
    @Test fun turnCardRed() = turnCardIn("rot", "hue:0")
    @Test fun turnCardBlue() = turnCardIn("blau", "hue:240")
    @Test fun turnCardYellow() = turnCardIn("gelb", "hue:60")

    private fun turnCardIn(name: String, key: String) { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        fun step(name: String, type: Int) = androidx.car.app.navigation.model.Step.Builder(name)
            .setManeuver(androidx.car.app.navigation.model.Maneuver.Builder(type).setIcon(icon).build()).setRoad(name).build()
        val right = androidx.car.app.navigation.model.Maneuver.TYPE_TURN_NORMAL_RIGHT
        val info = androidx.car.app.navigation.model.RoutingInfo.Builder().setCurrentStep(step("A 9 Richtung Berlin, Leipzig", right),
            androidx.car.app.model.Distance.create(12.4, androidx.car.app.model.Distance.UNIT_KILOMETERS)).setNextStep(step("Musterstraße", right)).build()
        try {
            Mate.pick(key)
            shoot("abbiegefeld-$name") {
                CompositionLocalProvider(LocalDensity provides car(1f)) {
                    Row(Modifier.fillMaxSize().padding(top = 140.dp, start = 20.dp)) {
                        app.idmate.mate.navi.guide.NaviTurnCard(info, androidx.car.app.model.Distance.create(800.0, androidx.car.app.model.Distance.UNIT_METERS),
                            Modifier.widthIn(min = 560.dp, max = 560.dp), exit = "14")
                    }
                }
            }
        } finally { Mate.pick(null) }
    }

    /** Navi N-019 step 1: the tile above the speed with how sure it is ("11 % ± 2"), at a charger and at the destination. */
    @Test fun arrivalSpread() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("ankunft-spanne") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Box(Modifier.fillMaxSize()) {
                    Row(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 40.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        // Navi L-073: the level in the tile of what is left - at the destination, at the next charger, short of it
                        val stop = app.idmate.mate.navi.route.NaviStops.Ahead(app.idmate.mate.navi.route.NaviStops.Mark(org.maplibre.spatialk.geojson.Position(longitude = 12.9, latitude = 50.8), 41_000.0, 1_560.0), 41_000.0, 1_560.0)
                        app.idmate.mate.navi.guide.NaviEta(182_000.0, 7_300.0, Modifier, charge = NaviCharge.Arrival(11.0, false, spread = 2.3))
                        app.idmate.mate.navi.guide.NaviEta(182_000.0, 7_300.0, Modifier, stop, true, charge = NaviCharge.Arrival(29.0, false, atCharger = true, spread = 2.0))
                        app.idmate.mate.navi.guide.NaviEta(182_000.0, 7_300.0, Modifier, charge = NaviCharge.Arrival(4.0, true, spread = 3.4))
                    }
                }
            }
        }
    }

    /**
     * System L-147 V5 / V2: the tile of what is left with its key "Reiseplan ›" (a tap anywhere on it opens the plan), and
     * the hint after the route options were changed while guiding.
     */
    @Test fun planKeyAndReplanned() { if (System.getProperty("preview") == null) return
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Mate.init(context)
        val s = net.prototux.aare.Settings(context)
        try {
            s.avoidMotorways = true; s.avoidTolls = true
            shoot("l147-ankunft-reiseplan") {
                CompositionLocalProvider(LocalDensity provides car(1f)) {
                    Box(Modifier.fillMaxSize()) {
                        NaviReplannedHint(Modifier.align(Alignment.TopEnd).padding(top = 120.dp, end = 16.dp).widthIn(max = 620.dp))
                        Column(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                            app.idmate.mate.navi.guide.NaviEta(182_000.0, 7_300.0, Modifier, charge = NaviCharge.Arrival(21.0, false), planKey = true)
                            app.idmate.mate.navi.guide.NaviEta(182_000.0, 7_300.0, Modifier, charge = NaviCharge.Arrival(4.0, true, spread = 3.4), planKey = true)
                        }
                    }
                }
            }
        } finally { s.avoidMotorways = false; s.avoidTolls = false }
    }

    /**
     * Navi L-077 (System I-186, random review 07.12.2026): the charge question in the middle of the navigation - the stop
     * not reached, with the proposal; and a better chain that saves time.
     */
    @Test fun chargeAskCards() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val move = app.idmate.mate.navi.charge.ChargeRolling.Decision(app.idmate.mate.navi.charge.ChargeRolling.Kind.MOVE, emptyList(), null, "")
        val short = app.idmate.mate.navi.charge.NaviChargeAsk.Question(app.idmate.mate.navi.charge.NaviChargeAskRules.Problem(app.idmate.mate.navi.charge.NaviChargeAskRules.Kind.NOT_REACHED, "a"), "Ionity Hilden", true, 4.0, 10.0, 38.0,
            1.14, 196.0, 142.0, 0.0, move, emptyList(), 0L, spread = 3.2, proposedName = "EnBW Langenfeld", proposedKm = 96.0)
        val better = app.idmate.mate.navi.charge.NaviChargeAsk.Question(app.idmate.mate.navi.charge.NaviChargeAskRules.Problem(app.idmate.mate.navi.charge.NaviChargeAskRules.Kind.BETTER, "b"), "Kassel", false, 22.0, 10.0, 61.0,
            0.92, null, 210.0, 12.4, move, emptyList(), 0L, proposedName = "Tesla Kirchheim", proposedKm = 120.0)
        shoot("i186-ladefrage") {
            CompositionLocalProvider(LocalDensity provides car(1f)) {
                Box(Modifier.fillMaxSize()) {
                    Column(Modifier.align(Alignment.Center), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        app.idmate.mate.navi.charge.NaviChargeAskCard(short, Modifier, {}, {}, {})
                        app.idmate.mate.navi.charge.NaviChargeAskCard(better, Modifier, {}, {}, {})
                    }
                }
            }
        }
    }
}
