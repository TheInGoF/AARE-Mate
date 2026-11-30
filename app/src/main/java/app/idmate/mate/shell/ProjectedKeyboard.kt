// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.carlink.ProjectedInput
import app.idmate.mate.theme.Mate
import kotlinx.coroutines.delay
import net.prototux.aare.R

/**
 * The keyboard for a projected app's text field (O97): Maps' search, typed here and handed to Maps as a search.
 * While driving it works in bursts like the music search - 5 s of typing from the first key, then 5 s of rest.
 */
@Composable
internal fun ProjectedKeyboard(driving: Boolean, modifier: Modifier) {
    val input = ProjectedInput
    var typing by remember { mutableStateOf(false) }
    var rest by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(typing, driving) { if (typing && driving) { delay(5_000); typing = false; rest = 5 } }
    LaunchedEffect(rest > 0) { while (rest > 0) { delay(1_000); rest-- } }
    // the width comes from the caller: the driver's part of the screen (test drive U1)
    Column(modifier.fillMaxHeight(0.88f).padding(16.dp).clip(RoundedCornerShape(22.dp)).background(Ink).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(Mate.plate).clickable { input.close() }, contentAlignment = Alignment.Center) {
                Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.idmate_dictate_cancel), tint = Color.White, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.width(16.dp))
            Text(input.text.ifEmpty { input.hint.orEmpty() }, color = if (input.text.isEmpty()) TextDim else Color.White, fontSize = Mate.display, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Mate.plate).padding(horizontal = 20.dp, vertical = 12.dp))
        }
        Spacer(Modifier.height(12.dp))
        if (driving && rest > 0) Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.search_attention, rest), color = TextDim, fontSize = Mate.title)
        } else net.prototux.aare.media.CarKeyboard(
            onText = { input.text += it; if (driving) typing = true },
            onBackspace = { input.text = input.text.dropLast(1) },
            onClear = { input.text = "" },
            onSearch = { input.submit() },
            searchEnabled = input.text.isNotBlank(),
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
    }
}
