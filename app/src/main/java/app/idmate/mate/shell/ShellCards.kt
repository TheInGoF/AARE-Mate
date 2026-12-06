// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.debug.FaultNote
import app.idmate.mate.speech.LongDictation
import app.idmate.mate.speech.VoiceAssistant
import app.idmate.mate.theme.Mate
import kotlinx.coroutines.delay
import net.prototux.aare.R

// The cards for a fault note and for dictating.

/**
 * What the fault just marked is, said to Mate (18.11.2026: "ein Textfeld, mit dem ich eingeben kann, was der Fehler ist.
 * Das muss ich dann wieder löschen können, wenn er es falsch verstanden hat, und neu eingeben können und dann irgendwann
 * auf Senden"): Mate listens at once (Whisper on the device) and shows what it heard; the microphone adds to it,
 * "Löschen" empties it and listens anew, "Senden" keeps it with the mark. The X leaves the mark without words.
 */
@Composable
internal fun FaultNoteCard(modifier: Modifier, send: (String) -> Unit, close: () -> Unit) =
    DictateCard(modifier, stringResource(R.string.fault_note_title), send, close, keepOnLeave = true)
/**
 * Words said to Mate, shown as they are worked out (the fault note's card, 18.11.2026): Mate listens at once until the
 * driver ends it, the text stands above ("Textvoransicht"), the microphone adds to it, "Löschen" listens anew, "Senden"
 * hands it to [send]; the X leaves without words. Also the answer to a message (System L-057).
 */
@Composable
internal fun DictateCard(modifier: Modifier, title: String, send: (String) -> Unit, close: () -> Unit,
                        /** The fault note: words already worked out are kept when the card goes without "Senden" (I-124). */
                        keepOnLeave: Boolean = false) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    // Mate listens until the driver ends it (18.11.2026: "ich möchte die Aufnahme manuell beenden und nicht, wenn er
    // denkt, dass ich genug gesprochen habe"); a pause only ends a piece, which is worked out beside the listening
    var listening by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(0) }       // pieces said and not yet worked out
    var failed by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val running = remember { arrayOfNulls<LongDictation>(1) }
    // all words worked out, also beside a card already gone (I-124)
    val words = remember { java.util.concurrent.atomic.AtomicReference("") }
    val left = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val dismissed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var sent by remember { mutableStateOf(false) }
    fun finish() { sent = true; send(text); close() }
    fun listen() {
        running[0]?.cancel()
        failed = false; waiting = 0; listening = true
        val d = LongDictation(ctx.applicationContext)
        running[0] = d
        d.run(
            onPiece = { piece ->
                words.updateAndGet { (it + " " + piece.trim()).trim() }
                main.post { if (running[0] === d) text = (text + " " + piece.trim()).trim() } },
            onWaiting = { n -> main.post { if (running[0] === d) waiting = n } },
            onEnd = { ok -> main.post {
                // the card went meanwhile (a fault note): what was said is saved all the same (I-124)
                if (left.get() && !sent) { sent = true; words.get().takeIf { it.isNotBlank() }?.let { FaultNote.save(it) }; return@post }
                if (running[0] !== d) return@post
                running[0] = null; listening = false; waiting = 0; failed = !ok
                if (sending) { if (text.isNotBlank()) finish() else sending = false }
            } })
    }
    // System I-124 (24.11.2026, 19:30: "ich habe die Fehlerbeschreibung aufgenommen und gesendet" - it never arrived): the
    // last words were still being worked out after "Senden" when the connection to the car broke at parking, and the card
    // went with them. A fault note keeps what was worked out by then.
    // went with them. A fault note keeps all of it: the pieces still in work are finished beside the gone card and saved.
    androidx.compose.runtime.DisposableEffect(Unit) { listen(); onDispose {
        val d = running[0]; running[0] = null
        // the X without "Senden" leaves without words; after "Senden", or when the card just goes (the car gone), they are kept
        if (!keepOnLeave || sent || dismissed.get()) { d?.cancel(); return@onDispose }
        left.set(true)
        if (d != null) d.stop()                   // its onEnd saves what came by then
        else if (words.get().isNotBlank()) { sent = true; FaultNote.save(words.get()) }
    } }
    // "Senden" while the last words are still worked out waits for them - not for ever
    LaunchedEffect(sending) { if (sending) { kotlinx.coroutines.delay(45_000); if (text.isNotBlank()) finish() else sending = false } }
    Column(modifier.widthIn(max = 760.dp).clip(RoundedCornerShape(18.dp)).background(Mate.cardSolid)
        .pointerInput(Unit) { detectTapGestures { } }.padding(16.dp)) {
        Text(title, color = TextDim, fontSize = Mate.body)
        if (text.isNotBlank()) Text(stringResource(R.string.quoted, text), color = Mate.text, fontSize = Mate.title, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        val now = when {
            sending -> stringResource(R.string.fault_note_sending)
            listening -> stringResource(if (waiting > 0) R.string.fault_note_listening_working else R.string.fault_note_listening)
            waiting > 0 -> stringResource(R.string.voice_thinking)
            failed -> stringResource(R.string.fault_note_failed)
            text.isBlank() -> stringResource(R.string.fault_note_empty)
            else -> stringResource(R.string.fault_note_more)
        }
        Text(now, color = if (listening || waiting > 0 || sending) Teal else TextDim, fontSize = if (text.isBlank()) Mate.title else Mate.body, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(72.dp).clip(CircleShape).background(Mate.plate).clickable { if (!sending) dismissed.set(true); close() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, stringResource(R.string.idmate_dictate_cancel), tint = Mate.text, modifier = Modifier.size(34.dp))
            }
            // the microphone: on while Mate listens - tapped, the listening ends (what was said is still worked out);
            // tapped again, it goes on and adds to the words
            Box(Modifier.size(72.dp).clip(CircleShape).background(if (listening) Teal else Mate.plate)
                .clickable(enabled = !sending) { if (listening) { listening = false; running[0]?.stop() } else listen() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Mic, stringResource(R.string.voice_listening), tint = if (listening) Ink else Teal, modifier = Modifier.size(34.dp))
            }
            val clearable = (text.isNotBlank() || waiting > 0) && !sending
            Box(Modifier.height(72.dp).clip(RoundedCornerShape(16.dp)).background(Mate.plate)
                .clickable(enabled = clearable) { text = ""; words.set(""); listen() }.padding(horizontal = 26.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.fault_note_clear), color = if (clearable) Mate.text else TextDim, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold)
            }
            // "Senden" ends the listening too and takes along what is still being worked out
            val sendable = (text.isNotBlank() || waiting > 0 || listening) && !sending
            Box(Modifier.height(72.dp).clip(RoundedCornerShape(16.dp)).background(if (sendable) Teal else Mate.plate)
                .clickable(enabled = sendable) {
                    if (running[0] == null) { if (text.isNotBlank()) finish() }
                    else { sending = true; listening = false; running[0]?.stop() }
                }.padding(horizontal = 30.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.fault_note_send), color = if (sendable) Ink else TextDim, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
/** What the voice heard and did, above the controls at the driver's side; a tap closes it (a call waiting: X and "Jetzt anrufen"). */
@Composable
internal fun VoiceCard(modifier: Modifier) {
    val vp = VoiceAssistant.phase
    if (vp != VoiceAssistant.Phase.IDLE) {
        val va = VoiceAssistant
        Column(modifier
            .widthIn(max = 620.dp).clip(RoundedCornerShape(18.dp)).background(Mate.cardSolid).clickable { va.cancel() }.padding(16.dp)) {
            val head = when (vp) {
                VoiceAssistant.Phase.LISTEN -> stringResource(R.string.voice_listening)
                VoiceAssistant.Phase.THINK -> stringResource(R.string.voice_thinking)
                VoiceAssistant.Phase.ASK -> va.answer
                else -> if (va.heard.isNotBlank()) stringResource(R.string.quoted, va.heard.trim()) else ""
            }
            if (vp == VoiceAssistant.Phase.CONFIRM) {
                // a call waits: the contact's own name, the seconds left, X and "Jetzt anrufen" (18.11.2026)
                Text(stringResource(R.string.voice_call_confirm, va.answer), color = Mate.text, fontSize = Mate.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (va.secondsLeft > 0) stringResource(R.string.voice_call_in, va.secondsLeft) else stringResource(R.string.voice_call_cancel_hint),
                    color = TextDim, fontSize = Mate.body, modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(72.dp).clip(CircleShape).background(Mate.callEnd).clickable { va.cancel() }, contentAlignment = Alignment.Center) {
                        Icon(androidx.compose.material.icons.Icons.Rounded.Close, stringResource(R.string.idmate_dictate_cancel), tint = Mate.text, modifier = Modifier.size(36.dp))
                    }
                    Box(Modifier.weight(1f).height(72.dp).clip(RoundedCornerShape(16.dp)).background(Teal).clickable { va.now() }, contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.voice_call_now), color = Ink, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else if (head.isNotBlank()) Text(head, color = Mate.text, fontSize = Mate.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if ((vp == VoiceAssistant.Phase.DONE || vp == VoiceAssistant.Phase.FAILED) && va.answer.isNotBlank())
                Text(va.answer, color = if (vp == VoiceAssistant.Phase.DONE) Teal else TextDim, fontSize = Mate.body, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
