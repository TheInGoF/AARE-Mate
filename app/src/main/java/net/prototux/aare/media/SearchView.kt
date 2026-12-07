// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.ui.text.style.TextAlign
import app.idmate.mate.input.BurstKeyboard
import app.idmate.mate.input.rememberTypingBursts
import app.idmate.mate.speech.Dictation
import net.prototux.aare.R
import net.prototux.aare.ui.car.carFocusHighlight

/**
 * Search entry. The car screen is a virtual display where the phone's IME does not appear, so
 * we draw our own keyboard; like Android Auto, it is locked while driving.
 */
@Composable
internal fun SearchView(ui: MediaUi, driving: Boolean) {
    // A shell that hosts the media buttons (MediaControls) lets the driver type too, in short bursts: after a few
    // keys the keyboard rests for some seconds - eyes back on the road - and what was typed stays.
    val bursts = MediaControls.hosted
    // by voice (System L-056): opened by the microphone it listens at once; the words become the search (allowed while
    // driving, the typing pauses do not apply to it)
    val context = androidx.compose.ui.platform.LocalContext.current
    var hearing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }   // 0 idle, 1 listening, 2 recognizing
    // spoken, but no words came back
    var missed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val dictation = androidx.compose.runtime.remember { Dictation(context.applicationContext) }
    androidx.compose.runtime.DisposableEffect(dictation) { onDispose { dictation.cancel() } }
    androidx.compose.runtime.LaunchedEffect(ui.listenOnOpen) {
        if (!ui.listenOnOpen) return@LaunchedEffect
        ui.listenOnOpen = false
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        hearing = 1
        dictation.run(onThinking = { main.post { hearing = 2 } }, onHeard = { heard ->
            main.post {
                hearing = 0
                android.util.Log.i("MateMusic", "search by voice: " + if (heard.isNullOrBlank()) "nothing" else "\"$heard\"")
                if (!heard.isNullOrBlank()) { ui.query = heard.trim().trimEnd('.', '!', '?'); ui.search(ui.query) } else missed = true
            }
        })
    }
    if (hearing > 0) {
        Placeholder(stringResource(if (hearing == 1) R.string.media_search_listening else R.string.media_search_thinking), loading = hearing == 2,
            icon = Icons.Rounded.Search)
        return
    }
    // System I-186: nothing understood said nothing, and while driving without the shell's buttons the search showed only
    // "parked only" - though speaking is allowed - with no way to speak again but back and the microphone once more
    val speak = { missed = false; ui.listenOnOpen = true }
    if (missed) {
        SpeakAgain(stringResource(R.string.media_search_missed), speak, keys = if (driving && !bursts) null else ({ missed = false }))
        return
    }
    if (driving && !bursts) {
        SpeakAgain(stringResource(R.string.search_parked_only), speak, keys = null)
        return
    }
    // while driving in bursts: resting, the keyboard stays dimmed and takes the taps, a small count below
    val typing = rememberTypingBursts(driving)
    // compact, over the driver's part only (test drive U1): less reaching across, less looking away - on the right
    // with a right-hand drive (System I-186)
    val right = net.prototux.aare.ui.theme.LocalDriverOnRight.current
    Box(Modifier.fillMaxSize(), contentAlignment = if (right) Alignment.TopEnd else Alignment.TopStart) {
        Column(Modifier.fillMaxHeight().fillMaxWidth(KEYBOARD_SHARE).padding(horizontal = 16.dp, vertical = 8.dp)) {
            BurstKeyboard(typing) { m ->
                CarKeyboard(
                    onText = { ui.query += it; typing.key() },
                    onBackspace = { ui.query = ui.query.dropLast(1) },
                    onClear = { ui.query = "" },
                    onSearch = { ui.search(ui.query) },
                    searchEnabled = ui.query.isNotBlank(),
                    modifier = m,
                )
            }
        }
    }
}

/**
 * Instead of the keyboard (System I-186): [text] - nothing understood, or typing only parked - with a large key to speak
 * (allowed while driving) and, where typing is allowed, one back to the keyboard ([keys]).
 */
@Composable
private fun SpeakAgain(text: String, speak: () -> Unit, keys: (() -> Unit)?) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(20.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(28.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = speak, modifier = Modifier.height(72.dp)) {
                Icon(Icons.Rounded.Mic, null, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.media_action_search_voice), style = MaterialTheme.typography.titleMedium)
            }
            if (keys != null) FilledTonalButton(onClick = keys, modifier = Modifier.height(72.dp)) {
                Icon(Icons.Rounded.Keyboard, null, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.media_action_search), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** How much of the screen's width a keyboard takes, from the driver's side. */
internal const val KEYBOARD_SHARE = 0.62f


private val ROWS_QWERTY = listOf("1234567890", "qwertyuiop", "asdfghjkl'", "zxcvbnm-")
/** German: QWERTZ with the umlauts and ß, as names of bands and songs need them. */
private val ROWS_DE = listOf("1234567890", "qwertzuiopü", "asdfghjklöä", "yxcvbnmß-'")
private val ROWS get() = if (java.util.Locale.getDefault().language == "de") ROWS_DE else ROWS_QWERTY

/** A big-key QWERTY keyboard whose rows share the available height. */
@Composable
internal fun CarKeyboard(
    onText: (String) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onSearch: () -> Unit,
    searchEnabled: Boolean,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        ROWS.forEachIndexed { r, keys ->
            KeyRow(Modifier.weight(1f)) {
                // ß has no capital of its own on a key ("SS" would read as two letters)
                keys.forEach { c -> Key(if (c == 'ß') "ß" else c.uppercase(), Modifier.weight(1f)) { onText(c.toString()) } }
                if (r == ROWS.lastIndex) Key(null, Modifier.weight(2f), Icons.AutoMirrored.Rounded.Backspace, onClick = onBackspace)
            }
        }
        KeyRow(Modifier.weight(1f)) {
            Key(null, Modifier.weight(1.5f), Icons.Rounded.Clear, onClick = onClear)
            Key(null, Modifier.weight(5f), Icons.Rounded.SpaceBar) { onText(" ") }
            Key(stringResource(R.string.media_action_search), Modifier.weight(3f), Icons.Rounded.Search, primary = true, enabled = searchEnabled, onClick = onSearch)
        }
    }
}

@Composable
private fun KeyRow(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(max = 76.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun Key(
    label: String?,
    modifier: Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg = if (primary && enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (primary && enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier.fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(bg)
            .carFocusHighlight(RoundedCornerShape(16.dp)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, label, tint = fg, modifier = Modifier.size(30.dp))
            if (label != null) {
                if (icon != null) Box(Modifier.size(8.dp))
                Text(label, style = MaterialTheme.typography.titleMedium, color = fg)
            }
        }
    }
}
