// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.idmate.mate.navi.map.floatEdge
import net.prototux.aare.R
import net.prototux.aare.host.templates.CarFormat
import net.prototux.aare.host.templates.maneuverVector

/**
 * Mate Navi's turn card (step 4, N3): looks like the turn card of the template navigation apps
 * (host/templates/NavigationUi.kt) - this turn large with its distance, the one after it small and quiet below - but
 * with plain text, outside the template host.
 */
@Composable
internal fun NaviTurnCard(info: RoutingInfo, nextGap: androidx.car.app.model.Distance?, modifier: Modifier,
                           exit: String? = null, lanes: List<NaviManeuver.LaneHint> = emptyList()) {
    val scheme = MaterialTheme.colorScheme
    val bg = scheme.primaryContainer
    val fg = scheme.onPrimaryContainer
    val step = info.currentStep ?: return
    // Navi L-074: the distance above the arrow in a pillar at the left that reaches below the card - a bulge under
    // the arrow, not one more rectangle. The words, the lanes and the turn after it stand to its right.
    val shape = androidx.compose.runtime.remember { TurnShape(PILLAR, BULGE) }
    Row(modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min).floatEdge(shape).clip(shape).background(bg)) {
        Column(Modifier.width(PILLAR).fillMaxHeight().background(Color.Black.copy(alpha = 0.10f)).padding(top = 12.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
            info.currentDistance?.let { d ->
                Text(CarFormat.distance(d.displayDistance, d.displayUnit),
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 34.sp),
                    color = fg, maxLines = 1, softWrap = false)
            }
            Spacer(Modifier.size(6.dp))
            ManeuverArrow(step, 76.dp, fg)
        }
      Column(Modifier.weight(1f).fillMaxHeight().padding(bottom = BULGE)) {
        Row(Modifier.fillMaxWidth().weight(1f).heightIn(min = 96.dp).padding(start = 18.dp, end = 20.dp, top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            // the exit's number as on the sign at the motorway (F4), before the sign's text
            exit?.let { n ->
                Text(stringResource(R.string.mate_navi_exit, n), Modifier.border(2.dp, fg, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
                Spacer(Modifier.width(14.dp))
            }
            Text(text(step), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        // F4: the lanes, left to right as on the road; the ones to take bright, the others faint (as Google shows them)
        if (lanes.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.10f)).padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
                lanes.forEachIndexed { i, l ->
                    if (i > 0) Box(Modifier.padding(horizontal = 4.dp).size(2.dp, 36.dp).background(fg.copy(alpha = 0.25f)))
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        l.types.distinct().forEach { t ->
                            val on = l.take && (l.takeType == null || l.takeType == t)
                            Icon(maneuverVector(t), null, tint = if (on) fg else fg.copy(alpha = 0.3f), modifier = Modifier.size(34.dp))
                        }
                    }
                }
            }
        }
        // N3: the turn after this one, small and quiet below the first
        info.nextStep?.let { next ->
            Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.16f)).heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val then = stringResource(R.string.nav_next_step_then)
                val lead = nextGap?.let { stringResource(R.string.mate_navi_next_in, then, CarFormat.distance(it.displayDistance, it.displayUnit)) } ?: then
                Text(lead, style = MaterialTheme.typography.labelLarge, color = fg.copy(alpha = 0.8f))
                Spacer(Modifier.width(12.dp))
                ManeuverArrow(next, 32.dp, fg)
                Spacer(Modifier.width(12.dp))
                // a long name wraps to a second line rather than losing its end (bauplan step 7: "abgeschnittener Text der
                // zweiten Abbiegung")
                Text(text(next), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
      }
    }
}

/** The pillar with distance and arrow, and how far it reaches below the card. */
private val PILLAR = 136.dp
private val BULGE = 26.dp

/**
 * The turn card's outline (Navi L-074): a rounded card whose left [pillar] goes [bulge] further down, the step
 * between them rounded both ways.
 */
private class TurnShape(private val pillar: Dp, private val bulge: Dp) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                               density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Outline {
        val w = size.width; val h = size.height
        val r = with(density) { 24.dp.toPx() }; val b = with(density) { bulge.toPx() }; val pw = with(density) { pillar.toPx() }
        val inner = b * 0.45f                      // the hollow corner where the card meets the pillar
        val low = minOf(r, b - inner)              // the pillar's own lower right corner
        val p = androidx.compose.ui.graphics.Path().apply {
            moveTo(r, 0f)
            lineTo(w - r, 0f); quadraticTo(w, 0f, w, r)
            lineTo(w, h - b - r); quadraticTo(w, h - b, w - r, h - b)
            lineTo(pw + inner, h - b); quadraticTo(pw, h - b, pw, h - b + inner)
            lineTo(pw, h - low); quadraticTo(pw, h, pw - low, h)
            lineTo(r, h); quadraticTo(0f, h, 0f, h - r)
            lineTo(0f, r); quadraticTo(0f, 0f, r, 0f)
            close()
        }
        return androidx.compose.ui.graphics.Outline.Generic(p)
    }
}

private fun text(s: Step): String = s.cue?.toString()?.takeIf { it.isNotBlank() } ?: s.road?.toString().orEmpty()

@Composable
private fun ManeuverArrow(step: Step, size: Dp, fg: Color) {
    val m = step.maneuver
    Box(Modifier.size(size)) {
        if (!net.prototux.aare.host.templates.RoundaboutSign(m, size, fg))
            Icon(maneuverVector(m?.type ?: 0), null, tint = fg, modifier = Modifier.size(size))
        val exit = NaviManeuver.shownExit(m?.roundaboutExitNumber ?: 0)
        if (exit > 0 && size >= 48.dp) {
            Box(Modifier.align(Alignment.BottomEnd).size(size * 0.38f).clip(CircleShape).background(fg), contentAlignment = Alignment.Center) {
                Text(exit.toString(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primaryContainer)
            }
        }
    }
}
