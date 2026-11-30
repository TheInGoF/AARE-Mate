// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.util.Log
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.guide.NaviArrival
import app.idmate.mate.navi.guide.NaviArrow
import app.idmate.mate.navi.guide.NaviManeuver
import app.idmate.mate.navi.guide.NaviTurnCard
import uniffi.ferrostar.TripState

/** The car's arrow on the map, the turn card at the top and the arrival card (from MateNaviScreen, System E-061). */
@Composable
internal fun BoxWithConstraintsScope.NaviTurnArea(st: NaviScreenState, here: uniffi.ferrostar.UserLocation?, trip: TripState.Navigating?) {
    with<NaviScreenState, Unit>(st) {
        // the turn card of every navigation app on Mate (host/templates): this turn large, the next small below (N3)
        // the turn card slides in from the top; a new turn pushes the old one up and out (Mate's 240-320 ms)
        // the car at the camera's focus (under the cards and panels: they cover it, it does not cover them) - the camera aims at its place on the line - turned by its own heading
        if (here != null || (!guiding && done == null)) {
            // placed in the layout phase from the projected position: no recomposition per frame
            NaviArrow(DRIVE_TILT, { arrowTurn }, Modifier.align(Alignment.TopStart).offset {
                val at = arrowAt ?: return@offset androidx.compose.ui.unit.IntOffset(-10_000, -10_000)
                androidx.compose.ui.unit.IntOffset((at.x - ARROW / 2).roundToPx(), (at.y - ARROW / 2).roundToPx())
            }.size(ARROW).graphicsLayer {
                // smaller as the map shows more (O178, 16.11.2026: at the start it covered whole streets): full at the
                // driving zoom, ~70 % at the start, half at most in the overview; read here only, no frames of its own
                val k = Math.pow(2.0, (camera.position.zoom - driveZoom[0]) / 3.0).coerceIn(0.5, 1.0).toFloat()
                scaleX = k; scaleY = k
            })
        }
        val card = trip?.let { NaviManeuver.card(it) }
        // for tests without a picture: when an exit number or lanes show, and which lanes are to be taken
        val laneLog = card?.let { c -> (c.exit?.let { "exit $it" } ?: "") + if (c.lanes.isEmpty()) "" else " lanes " + c.lanes.joinToString("") { if (it.take) "X" else "-" } }
        LaunchedEffect(laneLog) { if (!laneLog.isNullOrBlank()) Log.i(TAG, "turn card:$laneLog") }
        // under an open panel (the menu) the card would only shine through it - it gives way and comes back after
        androidx.compose.animation.AnimatedVisibility(
            visible = card != null && panel == NaviStep.None,
            modifier = Modifier.align(Alignment.TopStart).padding(16.dp).width(cardWidth(maxWidth)),
            enter = androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(320)) { -it } +
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240)),
            exit = androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(280)) { -it } +
                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(240)),
        ) {
            var shown by remember { mutableStateOf(card) }
            if (card != null) shown = card
            val c = shown ?: return@AnimatedVisibility
            androidx.compose.animation.AnimatedContent(
                targetState = c,
                contentKey = { it.info.currentStep?.cue?.toString() },
                transitionSpec = {
                    (androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(300)) { it / 3 } +
                        androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240))) togetherWith
                        (androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(260)) { -it / 3 } +
                            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)))
                },
                label = "turn",
            ) { now -> NaviTurnCard(now.info, now.nextGap, Modifier, now.exit, now.lanes) }
        }
        // a tap beside the card closes it, on the card nothing (18.11.2026: "Wenn man versucht, auf diesen Info-Button
        // raufzudrücken und trifft ihn nicht ganz, dann schließt das Fenster sofort. Das Fenster darf erst schließen, wenn man
        // aus dem Fenster rausklickt")
        if (done != null) Box(Modifier.matchParentSize().clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = null) { done = null })
        NaviArrival(done, onClose = { done = null }, Modifier.align(Alignment.Center))
    }
}
