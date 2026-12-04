// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(UnstableApi::class)

package net.prototux.aare.media

import android.media.session.MediaController as FwController
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlin.coroutines.resume
import net.prototux.aare.media.MediaConnection.Companion.TAG

/**
 * Plays a browse item the way Android Auto does: we hand the app only the chosen item and it
 * builds the queue itself (rest of the album, playlist...). Passing our own list as the queue
 * would bypass the app's logic and make it resolve every item.
 *
 * Legacy apps get playFromMediaId, like from Android Auto (search results too): media3 would
 * turn an item with a media URI into playFromUri/prepareFromUri, which many apps ignore.
 * media3 apps resolve the item in onAddMediaItems/onSetMediaItems.
 */
/** Whether [item] is the track playing (or paused) right now: the same entry, or the same track of our own collection. */
internal fun MediaConnection.isCurrent(item: MediaItem): Boolean {
    val b = browser ?: return false
    val now = b.currentMediaItem ?: return false
    if (b.playbackState == Player.STATE_IDLE || b.playbackState == Player.STATE_ENDED) return false
    if (now.mediaId.isNotEmpty() && now.mediaId == item.mediaId) return true
    val key = now.mediaMetadata.extras?.getString("plex_key") ?: return false
    return key == item.mediaMetadata.extras?.getString("plex_key")
}

/** Goes on with what is there, from where it stands. */
internal fun MediaConnection.resume() {
    val b = browser ?: return
    if (!b.isPlaying) b.play()
}

/** Whether a track can be put behind what plays: our own music area resolves it; other apps build their queues themselves. */
internal val MediaConnection.canEnqueue: Boolean get() = app.packageName == context.packageName

/** Rates what plays: [halfStars] of five stars in halves, 0 takes the rating away. The app stores it. */
internal fun MediaConnection.rate(halfStars: Int) {
    val b = browser ?: return
    b.setRating(if (halfStars > 0) androidx.media3.common.StarRating(5, halfStars / 2f) else androidx.media3.common.StarRating(5))
}
/**
 * Puts [item] right behind what plays (behind the ones put in before it); starts it when nothing plays.
 * True when the track was handed over (I-118d: the list's tick shows only then); false without a connection (one is
 * made for the next time) or when the player refused it.
 */
internal fun MediaConnection.enqueue(item: MediaItem): Boolean {
    val b = browser ?: run { connect(); return false }
    if (b.mediaItemCount == 0) { play(item); return true }
    return try {
        val now = b.currentMediaItemIndex
        val follow = enqueuedAt in (now + 1) until b.mediaItemCount && b.getMediaItemAt(enqueuedAt).mediaId == enqueuedId
        val at = (if (follow) enqueuedAt + 1 else now + 1).coerceAtMost(b.mediaItemCount)
        b.addMediaItem(at, item)
        enqueuedAt = at
        enqueuedId = item.mediaId
        true
    } catch (e: RuntimeException) {
        Log.w(TAG, "enqueue ${item.mediaId} in ${app.packageName} failed: $e")
        false
    }
}

internal fun MediaConnection.play(item: MediaItem) {
    val b = browser ?: return connect()
    enqueuedAt = -1
    enqueuedId = null
    val legacy = legacyController()
    if (legacy != null) {
        // The app sees this command under Mate's own name (the system checks it), so one that lets only
        // Android Auto play drops it without a word - the ROM's matter (Podimo, O120).
        legacy.transportControls.playFromMediaId(item.mediaId, null)
        return
    }
    // Through the old interface media3 turns a media URI into playFromUri, and an empty one (Podimo's
    // episodes carry it) throws there: such an app gets the item by its id alone.
    val one = if (library) item else item.buildUpon().setRequestMetadata(MediaItem.RequestMetadata.EMPTY).build()
    try {
        b.setMediaItem(one)
        // playWhenReady before prepare, so the app starts as soon as it is ready
        b.play()
        b.prepare()
    } catch (e: RuntimeException) {
        // a foreign app's item must never take Mate down
        Log.w(TAG, "play ${item.mediaId} in ${app.packageName} failed: $e")
    }
}

/** A framework controller of the legacy app's session, from [legacyBrowser]'s token. */
internal fun MediaConnection.legacyController(): FwController? {
    if (library) return null
    val fw = legacyBrowser?.takeIf { it.isConnected } ?: return null
    legacyController?.let { return it }
    return try {
        FwController(context, fw.sessionToken).also { legacyController = it }
    } catch (e: RuntimeException) {
        Log.w(TAG, "no session controller for ${app.packageName}: $e")
        null
    }
}
