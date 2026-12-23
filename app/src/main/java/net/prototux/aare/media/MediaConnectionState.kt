// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(UnstableApi::class)

package net.prototux.aare.media

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import net.prototux.aare.media.MediaConnection.Companion.DEFAULT_SESSION_MESSAGE
import net.prototux.aare.media.MediaConnection.Companion.MAX_ACTIONS
import net.prototux.aare.media.MediaConnection.Companion.MAX_QUEUE
import net.prototux.aare.media.MediaConnection.Companion.QUEUE_BEFORE
import net.prototux.aare.media.MediaConnection.Companion.TRANSPORT_COMMANDS

internal fun MediaConnection.updateState() {
    val b = browser
    if (b == null || !b.isConnected) {
        _state.value = SourceState(error = notice)
        return
    }
    val md = b.mediaMetadata
    val hasMedia = b.currentMediaItem != null || md.title != null
    val info = if (!hasMedia) null else PlaybackInfo(
        packageName = packageName,
        title = (md.title ?: md.displayTitle ?: "").toString(),
        artist = (md.artist ?: md.albumArtist ?: md.subtitle ?: "").toString(),
        album = (md.albumTitle ?: "").toString(),
        art = artFor(md),
        playing = b.isPlaying,
        positionMs = b.currentPosition.coerceAtLeast(0),
        durationMs = b.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0,
        sampledAtMs = SystemClock.elapsedRealtime(),
    )
    val error = b.playerError?.let { e ->
        val (label, intent) = errorAction(e.extras)
        MediaError(e.message?.takeIf { it.isNotBlank() } ?: errorText(context, e.errorCode, app.label), label, intent)
    } ?: notice
    _state.value = SourceState(
        info = info,
        showPause = !Util.shouldShowPlayButton(b),
        canPrevious = b.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS),
        canNext = b.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT),
        canSeek = b.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) && b.isCurrentMediaItemSeekable,
        actions = actionsOf(b),
        queue = queueOf(b),
        error = error,
        currentId = b.currentMediaItem?.mediaId?.takeIf { it.isNotEmpty() && b.playbackState != Player.STATE_IDLE },
        currentKey = b.currentMediaItem?.mediaMetadata?.extras?.getString("plex_key")?.takeIf { b.playbackState != Player.STATE_IDLE },
        halfStars = (b.mediaMetadata.userRating as? androidx.media3.common.StarRating)?.takeIf { it.maxStars == 5 }
            ?.let { if (it.isRated) Math.round(it.starRating * 2) else 0 },
    )
    warmCovers(b)
}

/**
 * System I-199: the covers of the next and the previous title fetched while this one plays - at the change the new cover is
 * there at once, without the empty square before it. Once per place in the queue; each in the loader's small cache.
 */
internal fun MediaConnection.warmCovers(b: MediaBrowser) {
    if (!b.isCommandAvailable(Player.COMMAND_GET_TIMELINE)) return
    val near = listOf(b.nextMediaItemIndex, b.previousMediaItemIndex).filter { it in 0 until b.mediaItemCount }.distinct()
    val place = near.joinToString("|") { "$it:${b.getMediaItemAt(it).mediaId}" }
    if (place == warmedFor) return
    warmedFor = place
    val covers = near.map { b.getMediaItemAt(it).mediaMetadata }
    warmJob?.cancel()
    warmJob = scope.launch {
        artJob?.join()    // the one shown first
        for (md in covers) if (md.artworkUri != null || md.artworkData != null) art.art(md.artworkUri, md.artworkData, packageName)
    }
}

/** Current art, loading it in the background when the metadata points at new art. */
internal fun MediaConnection.artFor(md: MediaMetadata): Bitmap? {
    val key = ArtLoader.artKey(md.artworkUri, md.artworkData, packageName, MediaKeys.ART_SIZE_PX)
    if (key == artKey) return artBitmap
    artKey = key
    artBitmap = art.cached(key)
    artJob?.cancel()
    if (key != null && artBitmap == null) {
        val uri = md.artworkUri
        val data = md.artworkData
        artJob = scope.launch {
            val bmp = art.art(uri, data, packageName)
            if (artKey == key && bmp != null) {
                artBitmap = bmp
                updateState()
            }
        }
    }
    return artBitmap
}

/** App buttons beyond play/pause/previous/next (like, shuffle, speed...). */
internal fun MediaConnection.actionsOf(b: MediaBrowser): List<CustomAction> =
    b.mediaButtonPreferences
        .filter { it.isEnabled && (it.sessionCommand != null || it.playerCommand !in TRANSPORT_COMMANDS) }
        .take(MAX_ACTIONS)
        .mapIndexed { i, button ->
            val own = CommandButton.getIconResIdForIconConstant(button.icon)
            val icon = when {
                own != 0 -> IconRef(null, own)
                button.iconResId != 0 -> IconRef(packageName, button.iconResId)
                button.iconUri != null -> IconRef(packageName, 0, button.iconUri)
                else -> null
            }
            CustomAction(
                id = button.sessionCommand?.customAction ?: "player:${button.playerCommand}:$i",
                label = button.displayName.toString(),
                icon = icon,
                run = { browser?.let(button::executeAction) },
            )
        }

/** The play queue around the current item (huge playlists are cut). */
internal fun MediaConnection.queueOf(b: MediaBrowser): List<QueueEntry> {
    if (!b.isCommandAvailable(Player.COMMAND_GET_TIMELINE)) return emptyList()
    val timeline = b.currentTimeline
    if (timeline.isEmpty || timeline.windowCount < 2) return emptyList()
    val current = b.currentMediaItemIndex
    val start = (current - QUEUE_BEFORE).coerceAtLeast(0)
    val end = (start + MAX_QUEUE).coerceAtMost(timeline.windowCount)
    val window = Timeline.Window()
    return (start until end).map { i ->
        val item = timeline.getWindow(i, window).mediaItem
        QueueEntry(i.toLong(), item.titleText, item.subtitleText, i == current)
    }
}

internal fun MediaConnection.errorOf(result: LibraryResult<*>): MediaError {
    val se = result.sessionError
    val message = se?.message?.takeIf { it.isNotBlank() && it != DEFAULT_SESSION_MESSAGE } ?: errorText(context, result.resultCode, app.label)
    val (label, intent) = errorAction(se?.extras)
    return MediaError(message, label, intent)
}
