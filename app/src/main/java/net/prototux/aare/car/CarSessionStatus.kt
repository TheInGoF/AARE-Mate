// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.car

import aap_protobuf.service.control.message.NavFocusTypeOuterClass.NavFocusType
import aap_protobuf.service.mediaplayback.message.MediaPlaybackMetadataOuterClass.MediaPlaybackMetadata
import aap_protobuf.service.mediaplayback.message.MediaPlaybackStatusOuterClass.MediaPlaybackStatus
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import com.google.protobuf.ByteString
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.prototux.aare.aap.AapSession

/** A hosted app's trip or a phone app's guidance started, changed or ended. */
internal fun CarSession.guidanceChanged(hosted: Boolean, guiding: Boolean) {
    synchronized(navLock) {
        val was = hostedGuiding || phoneGuiding
        if (hosted) hostedGuiding = guiding else phoneGuiding = guiding
        val now = hostedGuiding || phoneGuiding
        if (now && !was) navFocusPending = true
        else if (!now) navFocusPending = false
    }
    requestNavFocus()
}

internal fun CarSession.requestNavFocus() {
    synchronized(navLock) {
        if (!navFocusPending || aap.state != AapSession.State.RUNNING) return
        navFocusPending = false
    }
    aap.requestNavFocus(NavFocusType.NAV_FOCUS_PROJECTED)
}

internal fun CarSession.turnImage(m: androidx.car.app.navigation.model.Maneuver, w: Int, h: Int): ByteArray? {
    val icon = m.icon ?: return null
    val img = runtime.icons.load(icon, maxOf(w, h), runtime.ui.tripPackage) ?: return null
    val bmp = Bitmap.createScaledBitmap(img.asAndroidBitmap(), w, h, true)
    return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

internal fun CarSession.png(bmp: Bitmap, w: Int, h: Int): ByteArray? = runCatching {
    val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
    ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}.getOrNull()

/**
 * Remembers whether the music plays, for the next connection ([Settings.mediaWasPlaying]). A pause counts
 * only when it lasts and is the driver's: not the gap between two tracks, not the car taking the audio,
 * not a call or a message cutting in - and not the one the end of the connection brings (the scope ends first).
 */
internal fun CarSession.startPlayingMemory() {
    scope.launch {
        // no session (the app let it go) is no news: it must not break off the 3 s a pause waits (I-188: the driver
        // paused, the app let its session go at once, and the music started by itself at the next connection)
        media.playback.map { it?.playing }.filterNotNull().distinctUntilChanged().collectLatest { playing ->
            if (playing) {
                carTookAudio = false
                settings.mediaWasPlaying = true
            } else {
                kotlinx.coroutines.delay(3_000)
                if (!carTookAudio && !media.cutInHeld) settings.mediaWasPlaying = false
            }
        }
    }
}

internal fun CarSession.startPlaybackStatus() {
    startPlayingMemory()
    val ch = playback ?: return
    scope.launch {
        var lastTrack: List<Any?>? = null
        var lastArt: Bitmap? = null
        media.playback.collectLatest { p ->
            // the music app gone (ended for memory, or let its session go): the car is told once that nothing plays -
            // it showed the last track as playing (I-188)
            if (p == null) {
                if (lastTrack != null) {
                    lastTrack = null
                    lastArt = null
                    ch.status(MediaPlaybackStatus.newBuilder().setState(MediaPlaybackStatus.State.STOPPED).build())
                }
                return@collectLatest
            }
            // Not just the title: the art (often loaded after the rest), the artist or the
            // duration can come in a later update of the same track. The art compares by
            // content: a platform session hands out a new Bitmap on every update, and the
            // JPEG must be made once per cover, not on every play, pause or seek.
            val track = listOf(p.title, p.artist, p.album, p.durationMs)
            if (track != lastTrack || !sameArt(lastArt, p.art)) {
                lastTrack = track
                lastArt = p.art
                val meta = MediaPlaybackMetadata.newBuilder().setSong(p.title).setArtist(p.artist).setAlbum(p.album)
                    .setDurationSeconds((p.durationMs / 1000).toInt().coerceAtLeast(0))
                p.art?.let { art ->
                    val small = Bitmap.createScaledBitmap(art, 256, 256 * art.height / maxOf(1, art.width), true)
                    meta.setAlbumArt(ByteString.copyFrom(ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()))
                }
                ch.metadata(meta.build())
            }
            ch.status(MediaPlaybackStatus.newBuilder()
                .setState(if (p.playing) MediaPlaybackStatus.State.PLAYING else MediaPlaybackStatus.State.PAUSED)
                .setMediaSource(runtime.ui.app(runtime.ui.activeMediaAppId)?.label ?: p.packageName)
                .setPlaybackSeconds((p.positionMs / 1000).toInt().coerceAtLeast(0))
                .build())
        }
    }
}

internal fun CarSession.sameArt(a: Bitmap?, b: Bitmap?): Boolean = a === b ||
    (a != null && b != null && a.width == b.width && a.height == b.height && runCatching { a.sameAs(b) }.getOrDefault(false))
