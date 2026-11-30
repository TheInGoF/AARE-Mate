// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import net.prototux.aare.ui.car.CarAppEntry

// An app dragged into a half of the split screen.

/**
 * An app in the hand: the two halves of the screen to lay it into (the one under the finger lit), and the app's card
 * under the finger - lifted with a small grow when animations are on. An app that cannot go into a split (neither a
 * navigation nor a music app) says so.
 */
@Composable
internal fun BoxWithConstraintsScope.DragLayer(app: CarAppEntry, at: Offset, fits: Boolean, splitOn: Boolean, anim: Boolean,
                                              layout: (Boolean?) -> DropLayout) {
    // the zones as the split will be (I-062): the side under the finger by the split's line, the widths of the result
    val right = at.x > layout(null).boundary * constraints.maxWidth
    val leftShare = layout(right).leftShare
    val lift = remember { androidx.compose.animation.core.Animatable(if (anim) 0.6f else 1f) }
    LaunchedEffect(app.id) { if (anim) lift.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 500f)) }
    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(false, true).forEach { r ->
            val on = fits && r == right
            val glow by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f,
                if (anim) androidx.compose.animation.core.tween(160) else androidx.compose.animation.core.snap(), label = "zone")
            Box(Modifier.weight(if (r) 1f - leftShare else leftShare).fillMaxHeight().clip(RoundedCornerShape(24.dp))
                .background(Teal.copy(alpha = 0.08f + 0.22f * glow))
                .border((2 + 2 * glow).dp, Teal.copy(alpha = 0.35f + 0.65f * glow), RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center) {
                Text(stringResource(when { !fits -> R.string.idmate_drop_no; splitOn -> R.string.idmate_drop_replace; else -> R.string.idmate_drop_split }),
                    color = Color.White.copy(alpha = 0.55f + 0.45f * glow), fontSize = Mate.heading, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val w = 220.dp; val h = 64.dp
    Row(Modifier.offset { androidx.compose.ui.unit.IntOffset((at.x - with(density) { w.toPx() } / 2).toInt(), (at.y - with(density) { h.toPx() }).toInt()) }
        .graphicsLayer { scaleX = lift.value; scaleY = lift.value; shadowElevation = 24f }
        .width(w).height(h).clip(RoundedCornerShape(18.dp)).background(PanelHigh).border(2.dp, Teal, RoundedCornerShape(18.dp)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val icon = app.icon
        if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)))
        else Icon(Icons.Rounded.Apps, null, tint = Teal, modifier = Modifier.size(36.dp))
        Spacer(Modifier.width(10.dp))
        Text(app.label, color = Color.White, fontSize = Mate.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
/** The least share of the width a navigation app that is not Mate's own gets in a split. */
internal const val FOREIGN_MIN_SHARE = 2f / 3
/** Where an app let go lands (System I-062): the line between the sides now, and the split it makes. */
internal data class DropLayout(val boundary: Float, val naviRight: Boolean, val naviShare: Float) {
    val leftShare: Float get() = if (naviRight) 1f - naviShare else naviShare
}
/**
 * The split an app let go makes. [right] the side it is let go on (null: only the line between the sides). An open split
 * keeps its widths - the app takes the width of the side it goes to; a new split is 50:50. A navigation app of another
 * maker ([foreign]) gets two thirds at least, as the split shows it ([FOREIGN_MIN_SHARE]).
 */
internal fun dropLayout(splitOn: Boolean, naviShare: Float, naviRight: Boolean, right: Boolean?, isNavi: Boolean,
                        foreign: Boolean, currentForeign: Boolean): DropLayout {
    val shown = naviShare.coerceIn(if (currentForeign) FOREIGN_MIN_SHARE else 0.2f, 0.8f)
    val curLeft = if (!splitOn) 0.5f else if (naviRight) 1f - shown else shown
    if (right == null) return DropLayout(curLeft, naviRight, shown)
    val sideNavi = if (isNavi) right else !right
    val width = if (sideNavi) 1f - curLeft else curLeft
    return DropLayout(curLeft, sideNavi, width.coerceIn(if (foreign) FOREIGN_MIN_SHARE else 0.2f, 0.8f))
}
