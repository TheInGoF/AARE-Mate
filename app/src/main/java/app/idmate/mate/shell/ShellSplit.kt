// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.offset
import net.prototux.aare.R
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate

// The split screen: its shares, the preview of a change and the bar to move it.

/** The navigation's shares of the split screen to choose from. */
internal val SHARES = listOf(0.25f, 1f / 3, 0.5f, 2f / 3, 0.75f)
private val SHARE_NAMES = listOf("¼", "⅓", "½", "⅔", "¾")
/**
 * System L-149 (07.12.2026: "ich ziehe es auf Vollbild auf und dann habe ich das Ding einfach im Vollbild … Nach links oder
 * nach rechts, beides möglich"): the bar drawn past the outer steps, closer to the edge than to them, ends the split - the
 * side drawn large stays, full. [FULL] for that side, [NONE] for the other.
 */
internal const val FULL = 1f
internal const val NONE = 0f
/** Where a share counts as the edge: halfway between the outer step (¾ resp. ¼) and the screen's edge. */
internal const val FULL_AT = 0.875f
/**
 * The share for the finger at [want] (the navigation's part of the width): [FULL] or [NONE] at the edges, else the nearest
 * of [shares] not below [min] - a navigation app that needs room keeps its least share in the split, but may still go full.
 */
internal fun shareOrEdge(want: Float, shares: List<Float>, min: Float = 0f, fallback: Float = 0.5f): Float = when {
    want >= FULL_AT -> FULL
    want <= 1f - FULL_AT -> NONE
    else -> shares.filter { it >= min - 0.01f }.minByOrNull { kotlin.math.abs(it - want) } ?: fallback
}
/**
 * The split as it would be while its bar is held (18.11.2026): both areas in teal with their app and share, as the
 * areas an app is laid into. Only drawn - the apps keep their size until the bar is let go.
 */
@Composable
internal fun SplitPreview(share: Float, naviRight: Boolean, navi: String, music: String, anim: Boolean) {
    val s by androidx.compose.animation.core.animateFloatAsState(share,
        if (anim) androidx.compose.animation.core.tween(140) else androidx.compose.animation.core.snap(), label = "preview")
    val i = SHARES.indices.minByOrNull { kotlin.math.abs(SHARES[it] - share) } ?: 2
    // L-149: at an edge one area, named "Vollbild" - the other one goes when the bar is let go
    val full = stringResource(R.string.cinema_full)
    val naviZone = Triple(s, navi, if (share >= FULL) full else SHARE_NAMES[i])
    val musicZone = Triple(1f - s, music, if (share <= NONE) full else SHARE_NAMES[SHARES.size - 1 - i])
    val zones = (if (naviRight) listOf(musicZone, naviZone) else listOf(naviZone, musicZone))
        .filter { (w, _, _) -> w > 0.02f || (share > NONE && share < FULL) }
    Row(Modifier.fillMaxSize().background(Color(0xB3000000)).padding(PreviewPad), horizontalArrangement = Arrangement.spacedBy(PreviewGap)) {
        zones.forEach { (w, app, part) ->
            Column(Modifier.weight(w.coerceIn(0.05f, 0.95f)).fillMaxHeight().testTag("split-zone").clip(RoundedCornerShape(24.dp))
                .background(Teal.copy(alpha = 0.26f)).border(3.dp, Teal, RoundedCornerShape(24.dp)),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(part, color = Color.White, fontSize = Mate.title, fontWeight = FontWeight.Bold)
                Text(app, color = Color.White.copy(alpha = 0.85f), fontSize = Mate.heading, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp))
            }
        }
    }
}
private val PreviewPad = 12.dp
private val PreviewGap = 12.dp
/**
 * System I-193 (08.12.2026: "dann wandert der Greifer und der Button nicht mit … Und dann vor allen Dingen mittig von den
 * beiden vorangezeigten Screens dargestellt wird"): where the bar's middle stands while it is taken - in the gap between the
 * two areas [SplitPreview] draws for [share] (the part of the area named navi there) on a screen [width] wide; at an edge,
 * where one area takes all, under the finger at [finger].
 */
internal fun previewBarX(share: Float, naviRight: Boolean, width: Dp, finger: Dp): Dp =
    if (share <= NONE || share >= FULL) finger.coerceIn(PreviewPad + PreviewGap / 2, width - PreviewPad - PreviewGap / 2)
    else PreviewPad + (width - PreviewPad * 2 - PreviewGap) * (if (naviRight) 1f - share else share) + PreviewGap / 2
/**
 * The bar's middle, [held] (from [previewBarX]) while it is taken, else [pinned] at the gap between the panes. Taken, it
 * glides with the preview from step to step; let go, it stands at the panes' gap at once (I-193).
 */
@Composable
internal fun splitBarX(held: Dp?, pinned: Dp, anim: Boolean): Dp {
    val glide by androidx.compose.animation.core.animateDpAsState(held ?: pinned,
        if (anim) androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMedium)
        else androidx.compose.animation.core.snap(), label = "bar")
    return if (held != null) glide else pinned
}
/**
 * The bar between the two halves of the split screen. Held or drawn along, it is taken: [grab], then [move] with every
 * step of the finger, [letGo] at the end (true: the split takes the share shown). Touched, it stays large for
 * [SPLIT_KEY_MS] with a key above its grip that swaps the halves ([swap], System L-150, I-185) - no flick or double tap.
 */
internal val SplitGap = 8.dp
internal val SplitTouch = 28.dp
/** System L-150 (07.12.2026: "dass der Mittelbalken erst nach 5 Sekunden wieder ausblendet"): how long the key stays. */
internal const val SPLIT_KEY_MS = 5_000L
private val SplitKey = 56.dp
private val SplitKeyRoom = 64.dp
/** The grip's height while it is large; the key stands this far above it (System I-185). */
private val GripBig = 112.dp
private val SplitKeyGap = 24.dp
@Composable
internal fun SplitBar(modifier: Modifier, swap: () -> Unit, grab: () -> Unit, move: (Float) -> Unit, letGo: (Boolean) -> Unit) {
    // touched (pressed, swiped or held), the grip grows - only drawn, the panes stay where they are
    var touched by remember { mutableStateOf(false) }
    // System L-150 (07.12.2026: "Das Hin und Her funktioniert mit dem Wischen und Werfen irgendwie nicht gut … auf den
    // Mittelbalken dann ein Knopf ist zum Wechseln der Ansichten … Pfeil links, Pfeil rechts, so ein Tauschsymbol"): a touch
    // shows the key to swap the sides; it goes [SPLIT_KEY_MS] after the last touch
    var shown by remember { mutableStateOf(false) }
    var lastTouch by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(lastTouch, touched) {
        if (!touched && shown) { kotlinx.coroutines.delay(SPLIT_KEY_MS); shown = false }
    }
    val big = touched || shown
    val gripW by androidx.compose.animation.core.animateDpAsState(if (big) 12.dp else 4.dp, label = "grip")
    val gripH by androidx.compose.animation.core.animateDpAsState(if (big) GripBig else 72.dp, label = "grip")
    // the key needs more room than the bar: the bar's box grows around its middle while the key is there
    val room = if (shown) SplitKeyRoom else SplitTouch
    // the gestures below start once and live as long as the bar: they call what the split is now, not what it was when
    // the bar came up (with the first one kept, the sides could be swapped only once - 18.11.2026: "kann ich die linke
    // und rechte App nicht tauschen")
    val grabNow by androidx.compose.runtime.rememberUpdatedState(grab)
    val moveNow by androidx.compose.runtime.rememberUpdatedState(move)
    val letGoNow by androidx.compose.runtime.rememberUpdatedState(letGo)
    Box(
        modifier.offset(x = -(room - SplitTouch) / 2).fillMaxHeight().width(room).testTag("split-bar")
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        val now = e.changes.any { it.pressed }
                        if (now) shown = true
                        if (touched && !now) lastTouch++
                        touched = now
                    }
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // times as the touches carry them
                    val since = down.uptimeMillis
                    var last = since
                    var moved = 0f
                    var taken = false
                    while (true) {
                        // resting on the bar for a moment takes it as well as drawing it does
                        val wait = viewConfiguration.longPressTimeoutMillis - (last - since)
                        val e = if (taken) awaitPointerEvent() else if (wait > 0) withTimeoutOrNull(wait) { awaitPointerEvent() } else null
                        if (e == null) { taken = true; grabNow(); continue }
                        val c = e.changes.firstOrNull { it.id == down.id } ?: break
                        last = c.uptimeMillis
                        if (!c.pressed) break
                        val dx = c.position.x - c.previousPosition.x
                        moved += dx
                        if (taken) moveNow(dx)
                        else if (kotlin.math.abs(moved) > viewConfiguration.touchSlop) { taken = true; grabNow(); moveNow(moved) }
                        if (taken) c.consume()
                    }
                    // let go: the share shown is taken (L-150: no flick any more - it swapped the sides by mistake)
                    if (taken) letGoNow(true)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(gripW).height(gripH).clip(RoundedCornerShape(gripW / 2)).background(if (big) Teal else Mate.handle))
        if (shown) {
            // System I-185 (07.12.2026: "Wenn man nur ziehen möchte, loslässt und nochmal ziehen möchte, dann ist der Button im
            // Weg. Also den Button da drüber und nicht auf dem Balken"): above the grip, with a gap - the grip stays free to draw
            val said = stringResource(R.string.idmate_split_swap)
            Box(Modifier.offset(y = -(GripBig / 2 + SplitKeyGap + SplitKey / 2)).size(SplitKey).testTag("split-swap").clip(CircleShape).background(Teal)
                .clickable { lastTouch++; swap() }.semantics { contentDescription = said }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.SwapHoriz, null, tint = Ink, modifier = Modifier.size(32.dp))
            }
        }
    }
}
