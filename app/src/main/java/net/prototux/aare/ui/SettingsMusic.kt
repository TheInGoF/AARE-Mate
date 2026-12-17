// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.ui

import androidx.compose.ui.platform.LocalResources
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import app.idmate.mate.core.Storage
import app.idmate.mate.core.StorageMove
import app.idmate.mate.core.appDetails
import app.idmate.mate.core.startSafely
import app.idmate.mate.music.MusicDownload
import app.idmate.mate.music.MusicSetupActivity
import app.idmate.mate.music.MusicSyncJob
import app.idmate.mate.music.Offline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.aare.R
import net.prototux.aare.Settings

// Tablet app: Mate Music (playlists on the device, its folder).

/**
 * Playlists kept on the device (18.11.2026: "Auch Playlisten abonnieren, dass die immer aktuell offline gehalten werden"):
 * a switch per list of the server, how far each is loaded, Wi-Fi only, sync now, the space used and emptying it.
 */
@Composable
internal fun MusicOfflineCard(refresh: Int) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var lists by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var subs by remember { mutableStateOf(Offline.lists(ctx)) }
    var wifi by remember { mutableStateOf(Offline.wifiOnly(ctx)) }
    var progress by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) {
        val r = withContext(Dispatchers.IO) { Offline.serverLists(ctx)?.map { it[0] to it[1] } }
        failed = r == null
        lists = r ?: emptyList()
    }
    // the numbers under each list and the space used, read again every few seconds while a sync runs (and once after it)
    LaunchedEffect(Unit) {
        var was = false
        while (true) {
            kotlinx.coroutines.delay(3000)
            val now = Offline.running()
            if (now || was) tick++
            // the loading runs in its service (System I-142): its progress, and what it left to say
            if (now) MusicDownload.progress?.let { progress = it }
            else if (was) progress = MusicDownload.lastResult
            was = now
        }
    }
    val states = produceState(emptyMap<String, IntArray>(), subs, tick, lists) {
        value = withContext(Dispatchers.IO) { subs.associateWith { Offline.state(ctx, it) } }
    }.value
    val bytes = produceState(0L, tick) { value = withContext(Dispatchers.IO) { Offline.bytes(ctx) } }.value
    fun sync() {
        progress = resources.getString(R.string.music_download_starting)
        MusicDownload.start(ctx, "by hand")
    }
    Section(stringResource(R.string.music_offline_title)) {
        Text(stringResource(R.string.music_offline_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when {
            lists == null -> Text(stringResource(R.string.music_offline_loading), style = MaterialTheme.typography.bodyMedium)
            failed && subs.isEmpty() -> Text(stringResource(R.string.music_offline_no_server), style = MaterialTheme.typography.bodyMedium)
        }
        // the server's lists; subscribed lists the server no longer answers for stay listed under their last name
        val shown = (lists ?: emptyList()).toMutableList()
        subs.filter { s -> shown.none { it.first == s } }.forEach { shown += it to stringResource(R.string.music_offline_unknown) }
        shown.forEach { (key, title) ->
            val st = states[key]
            val sub = when {
                key !in subs -> stringResource(R.string.music_offline_off)
                st == null || st[0] == 0 -> stringResource(R.string.music_offline_waiting)
                else -> stringResource(R.string.music_offline_state, st[1], st[0])
            }
            Toggle(title, sub, key in subs) { on ->
                Offline.subscribe(ctx, key, on)
                subs = Offline.lists(ctx)
                MusicSyncJob.schedule(ctx)
                // switched on: its titles are loaded; switched off: what no list holds any more is deleted now -
                // the last list switched off ended the regular sync too, and its files stayed on the device
                sync()
            }
        }
        Toggle(stringResource(R.string.music_offline_wifi), stringResource(R.string.music_offline_wifi_hint), wifi) {
            wifi = it; Offline.setWifiOnly(ctx, it); MusicSyncJob.schedule(ctx)
        }
        val last = Offline.lastSync(ctx)
        Text(
            progress ?: if (last == 0L) stringResource(R.string.music_offline_never)
            else stringResource(R.string.music_offline_last, android.text.format.DateUtils.getRelativeTimeSpanString(last).toString(),
                android.text.format.Formatter.formatShortFileSize(ctx, bytes)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.FilledTonalButton(onClick = { sync() }, enabled = subs.isNotEmpty() && (tick >= 0 && !Offline.running())) {
                Text(stringResource(R.string.music_offline_sync))
            }
            androidx.compose.material3.TextButton(onClick = {
                scope.launch(Dispatchers.IO) { Offline.clear(ctx); subs = emptySet(); MusicSyncJob.schedule(ctx); tick++ }
            }, enabled = bytes > 0 || subs.isNotEmpty()) { Text(stringResource(R.string.music_offline_clear)) }
        }
    }
}
/**
 * Where Mate Musik keeps its downloads (System L-100): Mate's own storage, or a folder the driver picks or makes with the
 * system's folder picker (e.g. "Mate Musik" on the memory card). A folder of one's own needs all-files access; the
 * downloads move there, checked before the old copies go.
 */
@Composable
internal fun MusicFolderCard() {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    // the move is held outside the card (StorageMove): scrolled away and back it is still shown
    val tick = StorageMove.finished.intValue
    val folder = remember(tick) { Storage.musicFolder(ctx) }
    val moving = StorageMove.progress.value
    val bytes = produceState(0L, tick, moving == null) { value = withContext(Dispatchers.IO) { Offline.bytes(ctx) } }.value
    var error by StorageMove.error
    var access by remember(tick) { mutableStateOf(allFiles()) }
    fun moveTo(to: java.io.File?) {
        StorageMove.start(bytes, { e -> StorageMove.describe(ctx, e) }) { p ->
            Storage.moveMusic(ctx, to, p)
        }
    }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        val f = uri?.let { runCatching { Storage.folderOf(android.provider.DocumentsContract.getTreeDocumentId(it)) }.getOrNull() }
        if (uri != null && f == null) error = resources.getString(R.string.music_folder_unknown)
        if (f != null) moveTo(f)
    }
    Section(stringResource(R.string.music_folder_title)) {
        Text(stringResource(R.string.music_folder_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val onCard = remember(tick) { Storage.chosen(ctx, Storage.MUSIC).isNotEmpty() }
        Text(if (folder != null) stringResource(R.string.music_folder_now, folder.path)
            else stringResource(if (onCard) R.string.music_folder_app_card else R.string.music_folder_app),
            style = MaterialTheme.typography.bodyLarge)
        Text(android.text.format.Formatter.formatShortFileSize(ctx, bytes), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!access) Text(stringResource(R.string.music_folder_access), style = MaterialTheme.typography.bodyMedium)
        moving?.let { (_, d, a) ->
            androidx.compose.material3.LinearProgressIndicator(progress = { if (a > 0) d.toFloat() / a else 0f }, Modifier.fillMaxWidth())
            Text(stringResource(R.string.storage_copying, android.text.format.Formatter.formatShortFileSize(ctx, d),
                android.text.format.Formatter.formatShortFileSize(ctx, a)), style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.FilledTonalButton(enabled = moving == null, onClick = {
                if (!allFiles()) {
                    ctx.startSafely(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:" + ctx.packageName)), Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } else pick.launch(null)
            }) { Text(stringResource(if (access) R.string.music_folder_pick else R.string.music_folder_allow)) }
            if (folder != null) androidx.compose.material3.TextButton(enabled = moving == null, onClick = { moveTo(null) }) {
                Text(stringResource(R.string.music_folder_back))
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
    // back from the settings page: the access is read again
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { access = allFiles(); onPauseOrDispose { } }
}
private fun allFiles() = android.os.Build.VERSION.SDK_INT < 30 || runCatching { android.os.Environment.isExternalStorageManager() }.getOrDefault(false)
/** The built-in music area: where its Plex server is connected. */
@Composable
internal fun MusicCard(refresh: Int) {
    val ctx = LocalContext.current
    // read again whenever the app comes back (after the setup page)
    val connected = remember(refresh) { MusicSetupActivity.isSetUp(ctx) }
    Section(stringResource(R.string.music_name)) {
        Check(stringResource(R.string.music_title), stringResource(if (connected) R.string.music_hint_connected else R.string.music_hint), connected,
            changeLabel = stringResource(R.string.music_change)) {
            ctx.startActivity(Intent(ctx, MusicSetupActivity::class.java))
        }
        // System I-110b: without the notification access Mate sees no other music app's playback - the way to it
        @Suppress("UNUSED_EXPRESSION") refresh
        val access = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        if (!access) Check(stringResource(R.string.setup_check_notification_access_title), stringResource(R.string.music_check_notification_access_subtitle), false) {
            ctx.startSafely(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS), appDetails(ctx))
        }
    }
}
