// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate

// The split screen: its shares, the preview of a change and the bar to move it.

/** The navigation's shares of the split screen to choose from. */
internal val SHARES = listOf(0.25f, 1f / 3, 0.5f, 2f / 3, 0.75f)
private val SHARE_NAMES = listOf("¼", "⅓", "½", "⅔", "¾")
/**
 * The split as it would be while its bar is held (18.11.2026): both areas in teal with their app and share, as the
 * areas an app is laid into. Only drawn - the apps keep their size until the bar is let go.
 */
@Composable
internal fun SplitPreview(share: Float, naviRight: Boolean, navi: String, music: String, anim: Boolean) {
    val s by androidx.compose.animation.core.animateFloatAsState(share,
        if (anim) androidx.compose.animation.core.tween(140) else androidx.compose.animation.core.snap(), label = "preview")
    val i = SHARES.indices.minByOrNull { kotlin.math.abs(SHARES[it] - share) } ?: 2
    val naviZone = Triple(s, navi, SHARE_NAMES[i])
    val musicZone = Triple(1f - s, music, SHARE_NAMES[SHARES.size - 1 - i])
    Row(Modifier.fillMaxSize().background(Color(0xB3000000)).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        (if (naviRight) listOf(musicZone, naviZone) else listOf(naviZone, musicZone)).forEach { (w, app, part) ->
            Column(Modifier.weight(w.coerceIn(0.05f, 0.95f)).fillMaxHeight().clip(RoundedCornerShape(24.dp))
                .background(Teal.copy(alpha = 0.26f)).border(3.dp, Teal, RoundedCornerShape(24.dp)),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(part, color = Color.White, fontSize = Mate.title, fontWeight = FontWeight.Bold)
                Text(app, color = Color.White.copy(alpha = 0.85f), fontSize = Mate.heading, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp))
            }
        }
    }
}
/**
 * The bar between the two halves of the split screen. Held or drawn along, it is taken: [grab], then [move] with every
 * step of the finger, [letGo] at the end (true: the split takes the share shown). A quick flick along it to either side
 * swaps the halves, a double tap does too.
 */
internal val SplitGap = 8.dp
internal val SplitTouch = 28.dp
@Composable
internal fun SplitBar(modifier: Modifier, swap: () -> Unit, grab: () -> Unit, move: (Float) -> Unit, letGo: (Boolean) -> Unit) {
    // touched (pressed, swiped or held), the grip grows - only drawn, the panes stay where they are
    var touched by remember { mutableStateOf(false) }
    val gripW by androidx.compose.animation.core.animateDpAsState(if (touched) 12.dp else 4.dp, label = "grip")
    val gripH by androidx.compose.animation.core.animateDpAsState(if (touched) 112.dp else 72.dp, label = "grip")
    // the gestures below start once and live as long as the bar: they call what the split is now, not what it was when
    // the bar came up (with the first one kept, the sides could be swapped only once - 18.11.2026: "kann ich die linke
    // und rechte App nicht tauschen")
    val swapNow by androidx.compose.runtime.rememberUpdatedState(swap)
    val grabNow by androidx.compose.runtime.rememberUpdatedState(grab)
    val moveNow by androidx.compose.runtime.rememberUpdatedState(move)
    val letGoNow by androidx.compose.runtime.rememberUpdatedState(letGo)
    Box(
        modifier.fillMaxHeight().width(SplitTouch).testTag("split-bar")
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        touched = e.changes.any { it.pressed }
                    }
                }
            }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { swapNow() }) }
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
                    // a quick flick swaps the sides as before; anything slower set the share
                    val flick = last - since < 300 && kotlin.math.abs(moved) > 40.dp.toPx()
                    if (taken) letGoNow(!flick)
                    if (flick) swapNow()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(gripW).height(gripH).clip(RoundedCornerShape(gripW / 2)).background(if (touched) Teal else Mate.handle))
    }
}
