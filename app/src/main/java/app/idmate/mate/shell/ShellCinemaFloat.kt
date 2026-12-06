// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import net.prototux.aare.ui.car.LocalCinemaMini

/**
 * System L-141 (06.12.2026: "einen Developer-Modus … auch Kinomodus während der Fahrt … inklusive Navi. Wenn ich bei
 * YouTube ein Video anmache, dann soll das Mediafeld rechts in klein unten abgespielt werden … da wo der Beifahrer gucken
 * kann, wo es den Fahrer nicht stört … dieses Video quasi auf meine normale Oberfläche raufpacken"): the cinema's app in
 * one place for its whole life, over everything the shell shows. Full in the cinema; in every other area the same
 * picture made small in the bottom corner at the passenger's side - only drawn smaller, its display keeps its size, so
 * the app plays on. Small, a touch on it opens the cinema again, the cross ends the app.
 */
@Composable
internal fun CinemaFloat(mini: Boolean, passengerRight: Boolean, expand: () -> Unit, close: () -> Unit, content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gap = with(LocalDensity.current) { MiniGap.toPx() }
        val shape = RoundedCornerShape(MiniCorner / MINI_SCALE)
        CompositionLocalProvider(LocalCinemaMini provides mini) {
            Box(Modifier.fillMaxSize().then(if (!mini) Modifier else Modifier.graphicsLayer {
                scaleX = MINI_SCALE; scaleY = MINI_SCALE
                transformOrigin = TransformOrigin(if (passengerRight) 1f else 0f, 1f)
                translationX = if (passengerRight) -gap else gap
                translationY = -gap
                this.shape = shape; clip = true
            }).background(Color.Black)) {
                content(Modifier.fillMaxSize())
                // small: nothing in it is operated - one touch, the cinema
                if (mini) Box(Modifier.fillMaxSize().border(MiniEdge / MINI_SCALE, Mate.floatEdge, shape).clickable(onClick = expand))
            }
        }
        if (mini) {
            val w = maxWidth * MINI_SCALE
            val h = maxHeight * MINI_SCALE
            val x: Dp = if (passengerRight) maxWidth - MiniGap - w - 18.dp else MiniGap + w - 26.dp
            Box(Modifier.offset(x, maxHeight - MiniGap - h - 18.dp).size(44.dp).clip(CircleShape).background(Mate.cardSolid)
                .border(1.dp, Mate.floatEdge, CircleShape).clickable(onClick = close), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, stringResource(R.string.common_close), tint = Mate.text, modifier = Modifier.size(24.dp))
            }
        }
    }
}

/** The small picture: this share of the car's screen, 16:9 as the screen is. */
internal const val MINI_SCALE = 0.3f
private val MiniGap = 12.dp
private val MiniCorner = 14.dp
private val MiniEdge = 1.5.dp
