// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.carlink.ProjectedInput
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import app.idmate.mate.input.BurstKeyboard
import net.prototux.aare.media.KEYBOARD_SHARE
import net.prototux.aare.ui.car.CarKeyboard
import net.prototux.aare.ui.car.KeyboardMode
import net.prototux.aare.ui.car.keyboardSink

/** From this width on a keyboard takes the driver's part of the screen only, below it the whole width. */
private val KEYBOARD_PART_FROM = 900.dp

/**
 * The place of [ProjectedKeyboard] over the whole car screen, at the driver's side, above the controls. [shown]: the
 * projected app is on the screen, alone or in the [split] (System I-202: in the split every wish for it was turned down);
 * with the app gone, or between split and full screen (System I-167), it closes.
 */
@Composable
internal fun BoxWithConstraintsScope.ProjectedTyping(shown: Boolean, split: Boolean, driving: Boolean, driverOnRight: Boolean) {
    val asked = ProjectedInput.hint != null
    DisposableEffect(shown, split) { onDispose { if (shown) ProjectedInput.close() } }
    LaunchedEffect(shown, asked) { if (!shown && asked) ProjectedInput.close() }
    if (shown && asked) ProjectedKeyboard(driving, Modifier.align(if (driverOnRight) Alignment.TopEnd else Alignment.TopStart)
        .fillMaxWidth(if (maxWidth >= KEYBOARD_PART_FROM) KEYBOARD_SHARE else 1f)
        .height(minOf(maxHeight * 0.88f, maxHeight - ControlsHeight - ControlsMargin)))
}

/**
 * The keyboard for a projected app's text field (O97): Maps' search, typed here and handed to Maps as a search.
 * While driving it works in bursts like the music search - 5 s of typing from the first key, then 5 s of rest
 * ([app.idmate.mate.input.TypingBursts]).
 */
@Composable
internal fun ProjectedKeyboard(driving: Boolean, modifier: Modifier) {
    val input = ProjectedInput
    val bursts = app.idmate.mate.input.rememberTypingBursts(driving)
    // the size comes from the caller: the driver's part of the screen (test drive U1)
    Column(modifier.fillMaxHeight().padding(16.dp).clip(RoundedCornerShape(22.dp)).background(Ink).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(Mate.plate).clickable { input.close() }, contentAlignment = Alignment.Center) {
                Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.idmate_dictate_cancel), tint = Mate.text, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.width(16.dp))
            Text(input.text.ifEmpty { input.hint.orEmpty().ifEmpty { stringResource(R.string.media_action_search) } }, color = if (input.text.isEmpty()) TextDim else Mate.text, fontSize = Mate.display, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Mate.plate).padding(horizontal = 20.dp, vertical = 12.dp))
        }
        Spacer(Modifier.height(12.dp))
        // resting, the keyboard stays dimmed and takes the taps (System I-186: a text took its place and the taps went
        // through to the app behind it)
        BurstKeyboard(bursts, countColor = TextDim) { m ->
            // the car's one keyboard (System L-153)
            CarKeyboard(KeyboardMode.Text, keyboardSink(type = { input.text += it; bursts.key() }, backspace = { input.text = input.text.dropLast(1) },
                submit = { if (input.text.isNotBlank()) input.submit() }, clear = { input.text = "" }), Icons.Rounded.Search, m, keyHeight = null,
                digits = true, clearKey = true, submitLabel = stringResource(R.string.media_action_search), submitEnabled = input.text.isNotBlank())
        }
    }
}
