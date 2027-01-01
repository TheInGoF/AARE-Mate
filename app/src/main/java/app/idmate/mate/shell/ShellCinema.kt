// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.idmate.mate.speech.VoiceAssistant
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import net.prototux.aare.ui.car.CarActions
import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarUiState
import net.prototux.aare.ui.car.CinemaControls

// The cinema: the rail at the driver's side and its menu.

/** System L-125: the room the cinema's rail takes at the driver's side. */
internal val CinemaRailRoom = 72.dp + ControlsMargin * 2
/** The cinema's app keeps clear of its rail. */
internal fun Modifier.besideRail(driverOnRight: Boolean): Modifier =
    padding(start = if (driverOnRight) 0.dp else CinemaRailRoom, end = if (driverOnRight) CinemaRailRoom else 0.dp)
/**
 * System L-124, L-125: the cinema's controls as a rail at the driver's side - the microphone, the areas, the cinema's menu
 * and Android's keys for the app (back - held: the app closed -, home, recent apps); hidden while the app plays alone
 * ([CinemaControls]), back with any touch.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun CinemaRail(state: CarUiState, actions: CarActions, modifier: Modifier, toggleAreas: () -> Unit) {
    val ctx = LocalContext.current
    val keys = CinemaControls.keys.value
    androidx.compose.animation.AnimatedVisibility(keys == null || CinemaControls.shown.value, modifier,
        enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
        Column(Modifier.padding(ControlsMargin).width(72.dp).clip(RoundedCornerShape(22.dp)).background(Dim).padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val listening = state.listening || VoiceAssistant.phase != VoiceAssistant.Phase.IDLE
            Box(Modifier.size(56.dp).pointerInput(Unit) { detectTapGestures(
                onTap = { VoiceAssistant.tap(ctx, VoiceAssistant.Hint.NONE) },
                onLongPress = { actions.assistant() }) }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(if (listening) Teal else PanelHigh), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Mic, stringResource(R.string.idmate_voice), tint = if (listening) Ink else Mate.text, modifier = Modifier.size(22.dp))
                }
            }
            CinemaBarKey(Icons.Rounded.Apps, stringResource(R.string.idmate_areas)) { toggleAreas() }
            Box(Modifier.width(40.dp).height(1.dp).background(Mate.textSoft.copy(alpha = 0.3f)))
            if (keys != null) {
                // System L-147 V9: "Kino-Apps" with a sign of its own - "Apps" with the dashboard's sign read as the switcher's overview
                CinemaBarKey(Icons.Rounded.VideoLibrary, stringResource(R.string.cinema_apps)) { keys.apps() }
                CinemaBarKey(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_back), onLongClick = keys.backHeld) { keys.back() }
                val tv = keys.tv
                if (tv != null) {
                    // System L-154: a television app knows neither Android's home nor its recent apps - play and pause, and what a tap means
                    CinemaBarKey(Icons.Rounded.PlayArrow, stringResource(R.string.media_action_play_pause)) { tv.playPause() }
                    CinemaBarKey(if (tv.tapTouches()) Icons.Rounded.TouchApp else Icons.Rounded.Gamepad,
                        stringResource(if (tv.tapTouches()) R.string.cinema_tap_touch else R.string.cinema_tap_ok)) { tv.toggleTap() }
                } else {
                    CinemaBarKey(Icons.Rounded.RadioButtonUnchecked, stringResource(R.string.cinema_home)) { keys.home() }
                    CinemaBarKey(Icons.Rounded.CropSquare, stringResource(R.string.cinema_recents)) { keys.recents() }
                }
            }
        }
    }
}
/** System L-124: a key of the cinema, in the bar's look. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CinemaBarKey(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).clip(androidx.compose.foundation.shape.CircleShape)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = Mate.text, modifier = Modifier.size(28.dp))
    }
}
/**
 * The cinema's app menu (19.11.2026: "ob man die Apps direkt anzeigen kann über ein App-Starter-Menü im Bereich Kino"):
 * the apps chosen for the cinema first, then every app of the tablet with a start icon, those made for a television too (L-154); one opens on its own display at
 * the car's size.
 */
@Composable
internal fun CinemaMenu(chosen: List<CarAppEntry>, pick: (CarAppEntry) -> Unit) {
    val context = LocalContext.current
    var all by remember { mutableStateOf<List<CarAppEntry>>(emptyList()) }
    LaunchedEffect(Unit) {
        all = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val pm = context.packageManager
            val px = (64 * context.resources.displayMetrics.density).toInt().coerceAtLeast(48)
            val tv = TvApps.tvOnly(pm)
            TvApps.launchable(pm)
                .filter { it != context.packageName && it !in chosen.map { c -> c.packageName } }
                .mapNotNull { pkg -> runCatching {
                    val info = pm.getApplicationInfo(pkg, 0)
                    val icon = runCatching { pm.getApplicationIcon(info).let { d ->
                        android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
                            val c = android.graphics.Canvas(b); d.setBounds(0, 0, px, px); d.draw(c) } } }.getOrNull()
                    CarAppEntry("cinema:$pkg", pkg, TvApps.label(context, info, pkg in tv), icon, CarAppKind.STANDALONE)
                }.getOrNull() }
                .sortedBy { it.label.lowercase() }
        }
    }
    AppGrid(chosen + all, pick)
}
/** Parked, but no phone app can be shown in the cinema: why, and what to do ([why], in the car's words). */
@Composable
internal fun CinemaMissing(why: String?) {
    Box(Modifier.fillMaxSize().padding(bottom = ControlsHeight + ControlsMargin * 2), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 720.dp).clip(RoundedCornerShape(24.dp)).background(Mate.cardSolid).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.Movie, null, tint = Teal, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(16.dp))
            androidx.compose.material3.Text(stringResource(R.string.cinema_title), color = Mate.text, fontSize = Mate.title,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.Text(why ?: "", color = TextDim, fontSize = Mate.body, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
