// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import net.prototux.aare.ui.car.CinemaControls
import net.prototux.aare.ui.car.LocalCinemaMini

/**
 * System L-141 (06.12.2026: "einen Developer-Modus … auch Kinomodus während der Fahrt … inklusive Navi"): the cinema's app
 * in one place for its whole life, over what the shell shows - its display is never taken down by a change of area.
 *
 * System L-142 (06.12.2026: "sollte aber in dem 1/3, 1/4, 1/2 Modus des Media Players angezeigt werden und nicht als
 * Bildschirm oben drüber, so dass man die Größe ändern kann und dass man eben auch die Bedienung beeinflussen kann. Und der
 * Übergang von der YouTube-App auf die Navi-App ist von der Bedienung her ein wenig unklar"): full in the cinema; beside
 * every other area ([pane]) a field of its own at the side [right] or left, [share] of the width - the shell keeps that
 * room free, the app's picture is drawn into it (L-143, below) and is operated there. The bar at its edge sets the share (held or
 * drawn, as the split's; to the edge: the picture full or the field closed, L-149) and swaps the side with its key (L-150);
 * the keys over it go back in the app, to the full picture, or end the app.
 * Full, the key "beside the map" leads back to the area with the picture in its field.
 */
@Composable
internal fun CinemaFloat(pane: Boolean, share: Float, right: Boolean, clear: Dp, area: String, label: String, anim: Boolean,
                         expand: () -> Unit, shrink: (() -> Unit)?, close: () -> Unit, setShare: (Float) -> Unit, swap: () -> Unit,
                         content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = if (pane) cinemaWidth(maxWidth, share) else maxWidth
        val x = if (pane && right) maxWidth - w else 0.dp
        // System L-143 (06.12.2026: "nicht … in Smartphone-Ansicht neben die Karte packen, sondern gleich Fullscreen … dass ich
        // wirklich nur das Video … vertikal zentriert … habe und nicht die ganzen YouTube-Einstellungen. Wenn ich das dann
        // größer ziehe, dann soll das Vollbild von YouTube dann quasi auch größer werden"): the app keeps its display at the
        // car's whole size - its full picture stays the full picture - and is only drawn smaller: as wide as the field, in
        // the middle of the height left above Mate's bar, black above and below. Touches land where they are seen.
        // System I-179 (06.12.2026: "kein gesponsert Bereich, kein Chat-Bereich, keine Kommentare, gar nichts. Nur das Video
        // ... im Vollbild in seiner eigenen 2/3 Ansicht", "links und rechts noch 2 schwarze Balken ... er soll einfach die
        // volle Breite nutzen"): on the car's wide display the app's full picture is the video with black at both sides, and
        // a wide display gets the app's side column. In the field the app's display has the video's own shape (16:9): the
        // full picture is the video alone, edge to edge, and that is drawn as wide as the field.
        val avail = (maxHeight - clear).coerceAtLeast(1.dp)
        val (picW, picH) = if (pane) cinemaPicture(maxWidth, maxHeight) else (maxWidth to maxHeight)
        val scale = if (pane) minOf(w / picW, avail / picH) else 1f
        val left = with(LocalDensity.current) { if (pane) (x + (w - picW * scale) / 2).toPx() else 0f }
        val top = with(LocalDensity.current) { if (pane) ((avail - picH * scale) / 2).coerceAtLeast(0.dp).toPx() else 0f }
        if (pane) Box(Modifier.offset(x = x).size(w, maxHeight).background(Color.Black))
        CompositionLocalProvider(LocalCinemaMini provides pane) {
            Box(Modifier.size(picW, picH).graphicsLayer {
                scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, 0f)
                translationX = left; translationY = top
            }.background(Color.Black)) { content(Modifier.fillMaxSize()) }
        }
        if (pane) {
            Row(Modifier.offset(x = x).size(w, PaneKey + 16.dp).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, if (right) Alignment.End else Alignment.Start)) {
                CinemaControls.pane.value?.let { back -> PaneKeyButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_back), back) }
                PaneKeyButton(Icons.Rounded.Fullscreen, stringResource(R.string.cinema_full), expand)
                PaneKeyButton(Icons.Rounded.Close, stringResource(R.string.common_close), close)
            }
            // the bar at the field's inner edge: the share at the step nearest to the finger, as the split's
            var grabAt by remember { mutableStateOf<Float?>(null) }
            val widthPx = constraints.maxWidth.toFloat()
            val edge = if (right) maxWidth - w - SplitGap / 2 else w + SplitGap / 2
            val edgePx = with(LocalDensity.current) { edge.toPx() }
            // System L-149: drawn to the edge, the picture alone (full) or the area alone (the field closed)
            fun shareAt(px: Float): Float {
                val left = (px / widthPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                return shareOrEdge(if (right) 1f - left else left, CINEMA_SHARES, fallback = CINEMA_SHARE)
            }
            Box(Modifier.offset(x = if (right) maxWidth - w - SplitGap else w).size(SplitGap, maxHeight).background(Ink))
            // the preview names the area's share: what is left beside the picture
            grabAt?.let { px -> SplitPreview(1f - shareAt(px), naviRight = !right, navi = area, music = label, anim = anim) }
            // I-193: taken, the bar stands between the two areas of the preview
            val held = grabAt?.let { px -> previewBarX(1f - shareAt(px), !right, maxWidth, with(LocalDensity.current) { px.toDp() }) }
            SplitBar(Modifier.offset(x = splitBarX(held, edge, anim) - SplitTouch / 2), swap = swap, grab = { grabAt = edgePx }, move = { dx -> grabAt = grabAt?.plus(dx) },
                letGo = { take -> val px = grabAt; grabAt = null
                    if (take && px != null) when (val v = shareAt(px)) { FULL -> expand(); NONE -> close(); else -> setShare(v) } })
        } else if (shrink != null && CinemaControls.shown.value) {
            Row(Modifier.align(if (right) Alignment.TopStart else Alignment.TopEnd).padding(12.dp).clip(RoundedCornerShape(22.dp)).background(Mate.cardSolid)
                .border(1.dp, Mate.floatEdge, RoundedCornerShape(22.dp)).clickable(onClick = shrink).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Map, null, tint = Mate.text, modifier = Modifier.size(24.dp))
                Text(stringResource(R.string.cinema_beside), color = Mate.text, fontSize = Mate.body, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun PaneKeyButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(PaneKey).clip(CircleShape).background(Mate.cardSolid).border(1.dp, Mate.floatEdge, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) { Icon(icon, label, tint = Mate.text, modifier = Modifier.size(24.dp)) }
}

/** The shares of the width the picture's field may take (L-142: "1/3, 1/4, 1/2"). */
internal val CINEMA_SHARES = listOf(0.25f, 1f / 3, 0.5f, 2f / 3)
internal const val CINEMA_SHARE = 1f / 3
/** The share to take for [want]: the nearest of [CINEMA_SHARES]. */
internal fun cinemaShare(want: Float): Float = CINEMA_SHARES.minByOrNull { kotlin.math.abs(it - want) } ?: CINEMA_SHARE
/** The field's width on a screen [full] wide; the gap to the area beside it comes on top ([cinemaRoom]). */
internal fun cinemaWidth(full: Dp, share: Float): Dp = (full - SplitGap) * cinemaShare(share)
/** The room the shell keeps free at the picture's side. */
internal fun cinemaRoom(full: Dp, share: Float): Dp = cinemaWidth(full, share) + SplitGap
/**
 * System I-179: the size of the app's display while its picture is in the field - the video's shape (16:9), as high as
 * the screen where that fits its width, else as wide as the screen.
 */
internal fun cinemaPicture(fullW: Dp, fullH: Dp): Pair<Dp, Dp> {
    val w = fullH * CINEMA_ASPECT
    return if (w <= fullW) w to fullH else fullW to fullW / CINEMA_ASPECT
}
internal const val CINEMA_ASPECT = 16f / 9f
private val PaneKey = 44.dp
