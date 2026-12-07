// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.input

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.prototux.aare.R

/**
 * Typing in bursts while driving (O79, a safety rule: fixed): [TYPE_S] seconds from the first key on, then the keyboard
 * rests [REST_S] seconds. One for the music's search, Mate Navi's search and the keyboard of a projected app (System
 * I-186: built three times, the last one put a text in the keyboard's place that let taps through, as Navi I-033 had).
 */
internal class TypingBursts {
    var typing by mutableStateOf(false)
    /** Seconds left of this burst. */
    var open by mutableIntStateOf(0)
    /** Seconds the keyboard still rests. */
    var rest by mutableIntStateOf(0)
    /** As the caller was composed last. */
    var driving = false
        internal set
    val resting get() = driving && rest > 0

    /** A key was typed: while driving, the burst starts with the first one. */
    fun key() { if (driving) typing = true }
}

@Composable
internal fun rememberTypingBursts(driving: Boolean): TypingBursts {
    val b = remember { TypingBursts() }
    b.driving = driving
    LaunchedEffect(b.typing, driving) {
        if (b.typing && driving) {
            b.open = TYPE_S
            while (b.open > 0) { delay(1_000); b.open-- }
            b.typing = false; b.rest = REST_S
        }
    }
    LaunchedEffect(b.rest > 0) { while (b.rest > 0) { delay(1_000); b.rest-- } }
    return b
}

/**
 * [keyboard] (given the modifier to fill its room with) in the bursts of [b]: resting it stays, dimmed, and takes taps
 * without doing anything - neither a key nor what lies behind it (Navi I-033: a tap on the text that took its place went
 * through and the typing was lost); below it, small, how long it is still open or still rests.
 */
@Composable
internal fun ColumnScope.BurstKeyboard(b: TypingBursts, weight: Float = 1f, countColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
                                       keyboard: @Composable (Modifier) -> Unit) {
    Box(Modifier.fillMaxWidth().weight(weight)) {
        keyboard(Modifier.matchParentSize().alpha(if (b.resting) 0.3f else 1f))
        if (b.resting) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { } })
    }
    if (b.driving && (b.resting || b.typing)) Text(if (b.resting) stringResource(R.string.keyboard_resting_for, b.rest) else stringResource(R.string.keyboard_open_for, b.open),
        Modifier.fillMaxWidth().padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = countColor, textAlign = TextAlign.Center)
}

private const val TYPE_S = 5
private const val REST_S = 5
