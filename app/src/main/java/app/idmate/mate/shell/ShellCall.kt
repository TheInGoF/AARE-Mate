// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.speech.Dictation
import app.idmate.mate.theme.Mate
import kotlinx.coroutines.delay
import net.prototux.aare.R
import net.prototux.aare.ui.car.CarActions
import net.prototux.aare.ui.car.CarUiState
import net.prototux.aare.ui.car.WaitingCard

// Calls on the car screen: the card while it rings or runs, its buttons.

internal val CallGreen get() = Mate.call
private val CallRed get() = Mate.callEnd
/**
 * Calls, kept out of the map's way. Ringing: a small card right above the controls with the name and
 * the two answers. On a call: nothing but the green sign in the controls; this card (name, time, hang up)
 * comes only when that sign is tapped ([open]).
 */
@Composable
internal fun CallCorner(state: CarUiState, actions: CarActions, open: Boolean, modifier: Modifier, close: () -> Unit) {
    val call = state.call ?: return
    // a second call coming in: its answers, whatever was open (it was not shown at all before, 19.11.2026)
    if (call.waiting != null) { WaitingCard(call, actions, modifier); return }
    if (!call.ringing && !open) return
    Row(
        modifier.widthIn(max = 460.dp).height(76.dp).clip(RoundedCornerShape(18.dp)).background(Mate.cardSolid)
            .clickable(enabled = !call.ringing, onClick = close).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(if (call.ringing) PanelHigh else CallGreen), contentAlignment = Alignment.Center) {
            Text(call.name.take(1).uppercase(), color = Color.White, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.weight(1f)) {
            if (call.ringing) Text(stringResource(R.string.phone_incoming_call), color = TextDim, fontSize = Mate.caption, maxLines = 1)
            else {
                val elapsed by androidx.compose.runtime.produceState(0L, call.sinceMs) {
                    while (true) { value = (System.currentTimeMillis() - call.sinceMs) / 1000; kotlinx.coroutines.delay(1_000) }
                }
                Text("%d:%02d".format(elapsed / 60, elapsed % 60), color = CallGreen, fontSize = Mate.caption, maxLines = 1)
            }
            Text(call.name, color = Color.White, fontSize = Mate.heading, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (net.prototux.aare.car.Calls.canEnd) CallButton(Icons.Rounded.CallEnd, stringResource(if (call.ringing) R.string.phone_action_decline else R.string.idmate_call_end), CallRed) { actions.endCall() }
        if (call.ringing) CallButton(Icons.Rounded.Call, stringResource(R.string.phone_action_answer), CallGreen) { actions.answerCall() }
    }
}
@Composable
private fun CallButton(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).clip(CircleShape).background(color).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(28.dp))
    }
}
/**
 * The dots that say the phone's microphone (orange) or a camera (green) is in use right now, by any app.
 * Nothing is drawn while neither is.
 */
@Composable
internal fun InUseDots() {
    val context = LocalContext.current
    var mic by remember { mutableStateOf(false) }
    var cameras by remember { mutableStateOf(setOf<String>()) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        val camera = context.getSystemService(android.hardware.camera2.CameraManager::class.java)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val recording = object : android.media.AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<android.media.AudioRecordingConfiguration>?) {
                mic = !configs.isNullOrEmpty()
            }
        }
        val availability = object : android.hardware.camera2.CameraManager.AvailabilityCallback() {
            override fun onCameraAvailable(id: String) { cameras = cameras - id }
            override fun onCameraUnavailable(id: String) { cameras = cameras + id }
        }
        mic = audio?.activeRecordingConfigurations?.isNotEmpty() == true
        audio?.registerAudioRecordingCallback(recording, handler)
        camera?.registerAvailabilityCallback(availability, handler)
        onDispose {
            audio?.unregisterAudioRecordingCallback(recording)
            camera?.unregisterAvailabilityCallback(availability)
        }
    }
    // Mate's own listening shows at once, without waiting for the system's recording report
    val micOn = mic || Dictation.listening
    if (!micOn && cameras.isEmpty()) return
    Row(Modifier.padding(end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        // an orange microphone while anything records (Mate's own listening too), a green camera while one is in use (O108)
        if (micOn) Icon(Icons.Rounded.Mic, stringResource(R.string.idmate_mic_in_use), tint = Mate.mic, modifier = Modifier.size(20.dp))
        if (cameras.isNotEmpty()) Icon(Icons.Rounded.Videocam, null, tint = Mate.camera, modifier = Modifier.size(20.dp))
    }
}
