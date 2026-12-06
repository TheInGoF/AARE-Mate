// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.update

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import net.prototux.aare.media.Pill
import net.prototux.aare.ui.theme.LocalCarDimens

/**
 * "App aktualisieren" in the car's settings (System L-144): the installed version, a button that looks for a newer one,
 * then one that downloads and installs it - with the progress in percent and what went wrong in words. All of it from the
 * car's screen; the tablet lies aside.
 */
@Composable
internal fun AppUpdateRow() {
    val context = LocalContext.current
    val state by AppUpdater.state.collectAsState()
    val s = state
    Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().testTag("app-update")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.car_settings_update_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
            // System L-147 V4: the same dot as on the settings' tile while a new version waits
            if (s is AppUpdater.State.Available) {
                val said = stringResource(R.string.idmate_update_dot)
                Box(Modifier.size(12.dp).clip(CircleShape).background(Mate.accent).semantics { contentDescription = said })
            }
        }
        Text(stringResource(R.string.car_settings_update_installed, AppUpdater.installed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val failed = s as? AppUpdater.State.Failed
        val words = updateWords(s)
        if (words != null) Text(words, style = MaterialTheme.typography.bodyLarge, color = if (failed != null) Mate.danger else MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(top = 8.dp).testTag("app-update-state"))
        if (s is AppUpdater.State.Downloading) {
            Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Box(Modifier.fillMaxWidth(s.percent / 100f).fillMaxHeight().background(Mate.accent))
            }
        }
        // the release to install: a newer one that was found, or the one whose download or installation failed
        val release = (s as? AppUpdater.State.Available)?.release ?: failed?.release
        val mayCheck = s is AppUpdater.State.Idle || s is AppUpdater.State.Current || s is AppUpdater.State.Available || s is AppUpdater.State.Confirm || failed != null
        if (mayCheck) {
            Row(Modifier.padding(top = 10.dp).heightIn(min = LocalCarDimens.current.touchTarget), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (release != null) Pill(stringResource(R.string.car_settings_update_install), selected = true, onClick = { AppUpdater.install(context, release) })
                Pill(stringResource(R.string.car_settings_update_check), selected = false, onClick = { AppUpdater.check(context) })
            }
        }
    }
}

/** What the update's state says, in words (the car's row and the tablet's card); null while nothing was asked. */
@Composable
internal fun updateWords(s: AppUpdater.State): String? = when (s) {
    AppUpdater.State.Idle -> null
    AppUpdater.State.Checking -> stringResource(R.string.car_settings_update_checking)
    is AppUpdater.State.Current -> stringResource(R.string.car_settings_update_current)
    is AppUpdater.State.Available -> stringResource(R.string.car_settings_update_available, s.release.version)
    is AppUpdater.State.Downloading -> stringResource(R.string.car_settings_update_downloading, s.release.version, s.percent)
    is AppUpdater.State.Installing -> stringResource(R.string.car_settings_update_installing, s.release.version)
    is AppUpdater.State.Confirm -> stringResource(R.string.car_settings_update_confirm)
    is AppUpdater.State.Failed -> stringResource(when (s.step) {
        AppUpdater.Step.CHECK -> R.string.car_settings_update_error_check
        AppUpdater.Step.DOWNLOAD -> R.string.car_settings_update_error_download
        AppUpdater.Step.INSTALL -> R.string.car_settings_update_error_install
    }, s.detail)
}

/**
 * System L-147 V4: whether the update wants to be seen first - a new version waits, it is on its way, or its download or
 * installation failed and can be tried again. The car's settings then show its row at the top.
 */
internal val AppUpdater.State.first: Boolean
    get() = this is AppUpdater.State.Available || this is AppUpdater.State.Downloading || this is AppUpdater.State.Installing ||
        this is AppUpdater.State.Confirm || (this is AppUpdater.State.Failed && release != null)
