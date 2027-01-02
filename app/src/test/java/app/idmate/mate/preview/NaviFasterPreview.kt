// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.idmate.mate.navi.charge.NaviCharge
import app.idmate.mate.navi.guide.NaviEta
import app.idmate.mate.navi.map.NaviPanel
import app.idmate.mate.navi.route.NaviPreview as NaviRoutePreview
import app.idmate.mate.navi.route.Preview
import app.idmate.mate.navi.traffic.FASTER_LINE
import app.idmate.mate.navi.traffic.NaviFasterCompare
import app.idmate.mate.navi.traffic.NaviFasterHint
import app.idmate.mate.theme.Mate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pictures of the faster route (Navi L-078, L-080: the message with its timer, the comparison of the two roads) and of
 * the level below what the driver wants at the destination (Navi L-079: the orange frame). The map behind the
 * comparison is a sketch here - the two lines and their signs stand where the map draws them. Written to
 * app/build/preview/. Not a check - run on purpose:
 *   scripts/build.sh :app:testDebugUnitTest --tests '*NaviFasterPreview*' -Ppreview
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class NaviFasterPreview {
    @Test fun smallScreenDecision() {
        if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("l078-schmal") {
            Row(Modifier.fillMaxSize().background(Color(0xFF1B2A33)).padding(top = 140.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                for (width in listOf(240, 300, 360, 420, 520)) {
                    Column(Modifier.size(width.dp, 960.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        NaviFasterHint(12, 27, 0.9f, Modifier, {}, {}, {})
                        NaviFasterCompare(12, 3400.0, 15, 4200.0, 27, 0.9f, Modifier, {}, {})
                    }
                }
            }
        }
    }

    @get:Rule val rule = createComposeRule()

    private fun shoot(name: String, content: @Composable () -> Unit) = rule.shootCar(name, content)

    /** The message top right: "Anzeigen" and "Übernehmen" with the seconds left, the bar that runs out. */
    @Test fun fasterHint() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("l078-schnellere-route-meldung") {
            CompositionLocalProvider(LocalDensity provides carDensity(1f)) {
                Box(Modifier.fillMaxSize()) {
                    Column(Modifier.align(Alignment.TopEnd).padding(top = 120.dp, end = 16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        NaviFasterHint(12, 27, 0.9f, Modifier, {}, {}, {})
                        // a narrow split: no room for the comparison - "Übernehmen" alone
                        NaviFasterHint(7, 9, 0.3f, Modifier, {}, null, {})
                    }
                }
            }
        }
    }

    /** Navi L-088: a closed road far ahead - told (no timer), offered with the timer, in a narrow split, and the comparison. */
    @Test fun farClosure() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        fun round(road: String, cause: String, more: Int) = app.idmate.mate.navi.guide.NaviFarClosure.Round(org.maplibre.spatialk.geojson.Position(12.0, 52.0), 84_000.0, road, cause, more, emptyList(), true)
        shoot("l088-sperrung-voraus") {
            CompositionLocalProvider(LocalDensity provides carDensity(1f)) {
                Box(Modifier.fillMaxSize().background(Color(0xFF1B2A33))) {
                    Column(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        NaviFasterHint(0, null, 0f, Modifier, {}, {}, {}, closed = app.idmate.mate.navi.traffic.closedRoad(round("A9", "", 12), 0.0))
                        NaviFasterHint(0, 27, 0.9f, Modifier, {}, {}, {}, closed = app.idmate.mate.navi.traffic.closedRoad(round("A9", "Unfall mit mehreren Fahrzeugen", 12), 0.0))
                        NaviFasterCompare(0, 25_400.0, 0, 41_000.0, 21, 0.7f, Modifier, {}, {}, closed = app.idmate.mate.navi.traffic.closedRoad(round("A9", "", 12), 0.0))
                    }
                    Column(Modifier.align(Alignment.TopStart).padding(top = 40.dp, start = 16.dp).size(300.dp, 900.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        NaviFasterHint(0, 9, 0.3f, Modifier, {}, null, {}, closed = app.idmate.mate.navi.traffic.closedRoad(round("", "", 1), 0.0))
                        NaviFasterCompare(0, 25_400.0, 0, 41_000.0, 21, 0.7f, Modifier, {}, {}, closed = app.idmate.mate.navi.traffic.closedRoad(round("A9", "", 12), 0.0))
                    }
                }
            }
        }
    }

    /** The comparison: the map zoomed to where the roads differ (sketched), the card of the two roads over its corner. */
    @Test fun fasterCompare() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        shoot("l078-schnellere-route-vergleich") {
            CompositionLocalProvider(LocalDensity provides carDensity(1f)) {
                Box(Modifier.fillMaxSize().background(Color(0xFF1B2A33))) {
                    val route = Mate.route; val edge = Mate.routeEdge
                    Canvas(Modifier.fillMaxSize()) {
                        fun road(color: Color, w: Float, pts: List<Offset>) {
                            val p = Path().apply { moveTo(pts[0].x, pts[0].y); for (k in 1 until pts.size) lineTo(pts[k].x, pts[k].y) }
                            drawPath(p, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                        val w = size.width; val h = size.height
                        fun at(x: Float, y: Float) = Offset(w * x, h * y)
                        val ours = listOf(at(0.42f, 0.98f), at(0.44f, 0.80f), at(0.36f, 0.62f), at(0.33f, 0.44f), at(0.40f, 0.28f), at(0.50f, 0.16f), at(0.52f, 0.04f))
                        val other = listOf(at(0.42f, 0.98f), at(0.44f, 0.80f), at(0.55f, 0.66f), at(0.62f, 0.48f), at(0.60f, 0.30f), at(0.50f, 0.16f), at(0.52f, 0.04f))
                        road(edge, 15.dp.toPx(), other); road(FASTER_LINE, 9.dp.toPx(), other)
                        road(edge, 15.dp.toPx(), ours); road(route, 11.dp.toPx(), ours)
                        // the jam on the road guided now
                        road(Color(0xFFD93025), 9.dp.toPx(), ours.subList(2, 5))
                    }
                    Sign("12 min schneller", Color(0xFF1E8E3E), Modifier.align(Alignment.TopStart).offset(945.dp, 431.dp))
                    Sign("Aktuelle Route", Color(0xFF4A5862), Modifier.align(Alignment.TopStart).offset(470.dp, 500.dp))
                    NaviFasterCompare(12, 3_400.0, 15, 4_200.0, 21, 0.7f, Modifier.align(Alignment.TopEnd).padding(top = 120.dp, end = 16.dp), {}, {})
                }
            }
        }
    }

    @Composable
    private fun Sign(text: String, fill: Color, modifier: Modifier) {
        Box(modifier.clip(RoundedCornerShape(18.dp)).background(fill).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(text, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    /**
     * Navi L-079: the level at the destination below what the driver wants there - framed in orange, no plus pole (no
     * charge is needed); beside it a level that is fine and one where a charge is needed. Right: the route's preview with
     * the framed level and the key that plans the stop when asked for.
     */
    @Test fun lowLevelFrame() { if (System.getProperty("preview") == null) return
        Mate.init(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val p = Preview("Musterstadt", 96.0, 68.0, 17.4, 24.0, false, low = true)
        shoot("l079-ladestand-rahmen") {
            CompositionLocalProvider(LocalDensity provides carDensity(1f)) {
                Row(Modifier.fillMaxSize().padding(start = 20.dp, top = 130.dp, bottom = 130.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        NaviEta(96_000.0, 4_080.0, Modifier, charge = NaviCharge.Arrival(46.0, false, spread = 2.0), planKey = true)
                        NaviEta(96_000.0, 4_080.0, Modifier, charge = NaviCharge.Arrival(24.0, false, spread = 2.0, low = true), planKey = true)
                        NaviEta(96_000.0, 4_080.0, Modifier, charge = NaviCharge.Arrival(6.0, true, spread = 3.0), planKey = true)
                    }
                    NaviPanel(Modifier.size(560.dp, 700.dp)) {
                        NaviRoutePreview(p, null, "Musterstadt", emptyList(), 0, 0, onPick = {}, onStart = {}, onBack = {}, onClose = {}, canPlan = true,
                            arriveAsk = 30 to {})
                    }
                }
            }
        }
    }
}
