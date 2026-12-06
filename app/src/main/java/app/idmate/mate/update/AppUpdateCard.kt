// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.prototux.aare.R
import net.prototux.aare.ui.Section

/**
 * System L-147 V4 (B22: "App aktualisieren" was only in the car): the same as the car's row, on the tablet's page under
 * System - the installed version, looking for a newer one, downloading and installing it, in the tablet's look.
 */
@Composable
internal fun AppUpdateCard() {
    val context = LocalContext.current
    // a version found by the daily look shows at once
    LaunchedEffect(Unit) { AppUpdater.restore(context) }
    val state by AppUpdater.state.collectAsState()
    val s = state
    Section(stringResource(R.string.car_settings_update_title)) {
        Column(Modifier.fillMaxWidth().testTag("app-update-card"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.car_settings_update_installed, AppUpdater.installed), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val failed = s as? AppUpdater.State.Failed
            updateWords(s)?.let { words ->
                Text(words, style = MaterialTheme.typography.bodyLarge, color = if (failed != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
            if (s is AppUpdater.State.Downloading) LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
            val release = (s as? AppUpdater.State.Available)?.release ?: failed?.release
            val mayCheck = s is AppUpdater.State.Idle || s is AppUpdater.State.Current || s is AppUpdater.State.Available || s is AppUpdater.State.Confirm || failed != null
            if (mayCheck) Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (release != null) Button(onClick = { AppUpdater.install(context, release) }) { Text(stringResource(R.string.car_settings_update_install)) }
                OutlinedButton(onClick = { AppUpdater.check(context) }) { Text(stringResource(R.string.car_settings_update_check)) }
            }
        }
    }
}
