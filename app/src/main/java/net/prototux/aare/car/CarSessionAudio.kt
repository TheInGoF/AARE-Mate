// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.car

import aap_protobuf.service.control.message.AudioFocusRequestTypeOuterClass.AudioFocusRequestType
import aap_protobuf.service.media.sink.message.AudioStreamTypeOuterClass.AudioStreamType
import android.os.SystemClock
import android.util.Log
import app.idmate.mate.navi.guide.NaviSpeaker
import app.idmate.mate.sound.AudioTrials
import net.prototux.aare.DiagLog
import net.prototux.aare.R
import net.prototux.aare.aap.Priority
import net.prototux.aare.aap.channels.AudioChannel
import net.prototux.aare.audio.AudioPolicySource
import net.prototux.aare.audio.CaptureMethod
import net.prototux.aare.audio.CaptureMethods
import net.prototux.aare.audio.CarAudioOut
import net.prototux.aare.audio.PcmSource
import net.prototux.aare.audio.PlaybackCaptureSource
import net.prototux.aare.audio.ShizukuPolicySource
import net.prototux.aare.audio.ShizukuSource
import net.prototux.aare.car.CarSession.Companion.GAIN_TWICE_MS
import net.prototux.aare.car.CarSession.Companion.RELEASE_FIRST_MS
import net.prototux.aare.car.CarSession.Companion.TAG

/**
 * Phone audio to one car channel, with the best capture method available. Android Auto's own
 * method (audio policy) feeds music and navigation voice to their own channels; the others
 * only have one mixed stream, which goes to the media channel.
 */
internal fun CarSession.startAudio(channel: AudioChannel) {
    if (closed) return
    val cfg = channel.config ?: return
    val guidance = channel.streamType == AudioStreamType.AUDIO_STREAM_GUIDANCE
    val p = projection()
    val method = CaptureMethods.best(context, p, failedCapture)
    val rate = cfg.samplingRate
    val ch = cfg.numberOfChannels
    // Mate Navi's announcements are made at this rate, not resampled by Android's mixer (17.11.2026: "knackt und knarzt")
    if (guidance) NaviSpeaker.carRate = rate
    val source: PcmSource = when (method) {
        CaptureMethod.AUDIO_POLICY, CaptureMethod.SHIZUKU_POLICY -> {
            // Without a guidance channel in the car, navigation voice goes with the music.
            val hasGuidance = audio.any { it.streamType == AudioStreamType.AUDIO_STREAM_GUIDANCE }
            val usages = when {
                guidance -> CaptureMethods.GUIDANCE_USAGES
                hasGuidance -> CaptureMethods.MEDIA_USAGES
                else -> CaptureMethods.MEDIA_USAGES + CaptureMethods.GUIDANCE_USAGES
            }
            if (method == CaptureMethod.AUDIO_POLICY) AudioPolicySource(context, usages, rate, ch)
            else ShizukuPolicySource(context, usages, rate, ch)
        }
        CaptureMethod.SHIZUKU -> if (guidance) return else ShizukuSource(context, rate, ch)
        CaptureMethod.PLAYBACK_CAPTURE -> if (guidance || p == null) return else PlaybackCaptureSource(p, rate, ch)
        null -> {
            if (!guidance) runtime.notice(context.getString(R.string.audio_settings_title), context.getString(R.string.audio_notice_setup_hint))
            return
        }
    }
    DiagLog.add((if (guidance) "car audio, navigation channel" else "car audio, music") +
        " (${rate} Hz, $ch ch, the car named ${channel.chosenIndices.ifEmpty { "no configuration" }}, window ${channel.maxUnacked}): ${method.label}")
    audioOuts.remove(channel.streamType)?.stop()
    lateinit var out: CarAudioOut
    out = CarAudioOut(source, channel, if (guidance) guidanceFocus else mediaFocusRequests, onFailed = {
        main.post {
            // Only if it's still this stream's output: a late failure (a slow Shizuku bind
            // giving up after teardown, or after a replacement) must not start a capture
            // nothing would ever stop.
            if (!audioOuts.remove(channel.streamType, out)) return@post
            DiagLog.add("car audio: ${method.label} failed, trying the next method")
            failedCapture += method
            startAudio(channel)
            // Split capture gone: the other channel goes to the next method too (the mixed
            // stream needs the media channel alone, or nav voice would play twice).
            if (method == CaptureMethod.SHIZUKU_POLICY) {
                audio.filter { it.streamType != channel.streamType && isPrimary(it) && audioOuts.containsKey(it.streamType) }.forEach { other ->
                    audioOuts.remove(other.streamType)?.stop()
                    startAudio(other)
                }
            }
        }
    })
    audioOuts[channel.streamType] = out.also { it.start() }
}

/** Music: full focus while it plays. */
internal fun CarSession.newMediaFocusRequests(): CarAudioOut.Focus = object : CarAudioOut.Focus {
    override fun request(playing: Boolean) {
        mediaPlaying = playing
        synchronized(focusLock) {
            if (playing) mediaFocusRetry.onRequested(SystemClock.uptimeMillis()) else mediaFocusRetry.onWithdrawn()
            scheduleFocusCheck()
            if (playing) aap.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_GAIN)
            // Comes right after the stream's STOP: keep it behind STOP and the last data.
            else if (!guidancePlaying) aap.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_RELEASE, Priority.AUDIO)
        }
    }
    override val granted: Boolean get() = mediaFocus
}

/** With focusLock held. Times are uptimeMillis, the handler's clock. */
internal fun CarSession.scheduleFocusCheck() {
    main.removeCallbacks(focusCheck)
    mediaFocusRetry.nextCheckAtMs()?.let { main.postAtTime(focusCheck, it) }
}

internal fun CarSession.checkMediaFocus() {
    if (closed) return
    val action = synchronized(focusLock) {
        val now = SystemClock.uptimeMillis()
        // Kept from before: the request changed nothing, so the car may not answer it.
        if (mediaFocus) mediaFocusRetry.onAnswered()
        // Not over a prompt: when it ends, guidance asks for the music's focus again itself.
        val step = if (guidancePlaying) {
            mediaFocusRetry.postpone(now)
            FocusRetry.Action.None
        } else mediaFocusRetry.due(now)
        // Gains at the release's priority: the send queue is ordered by priority, and one at the
        // default could overtake a release still queued.
        when (step) {
            FocusRetry.Action.Ask -> aap.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_GAIN, Priority.AUDIO)
            FocusRetry.Action.Rearm -> {
                aap.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_RELEASE, Priority.AUDIO)
                aap.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_GAIN, Priority.AUDIO)
            }
            else -> {}
        }
        scheduleFocusCheck()
        step
    }
    if (action is FocusRetry.Action.GiveUp) {
        val line = "audio focus: the car never answered (asked ${action.asked} times)"
        Log.w(TAG, line)
        DiagLog.add(line)
    }
}

/** Navigation voice: transient focus that ducks the car's other sound, then back to the music if it plays. */
internal fun CarSession.newGuidanceFocus(): CarAudioOut.Focus = object : CarAudioOut.Focus {
    override fun request(playing: Boolean) {
        guidanceAnswered = false
        guidancePlaying = playing
        // The prompt is over and music plays: its focus is asked back, and asked again when the
        // car doesn't answer, like any request for the music (B13).
        val back = !playing && mediaPlaying
        musicBackPending = back
        if (!playing) guidanceEndedAt = SystemClock.elapsedRealtime()
        // the way the music is asked back, chosen in the debug app (19.11.2026: "nach einer Navi-Ansage die Musik nicht
        // wieder laut wurde ... bei Apple CarPlay passiert das nicht"): as before, the prompt's focus given up first,
        // the music's stream opened anew, or asked twice
        val way = AudioTrials.musicBack
        if (back) DiagLog.add("music back after a prompt: ${way.name}", area = "AUDIO")
        synchronized(focusLock) {
            if (back) { mediaFocusRetry.onRequested(SystemClock.uptimeMillis()); scheduleFocusCheck() }
            if (back && way == AudioTrials.MusicBack.RELEASE_FIRST) {
                aap.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_RELEASE, Priority.AUDIO)
                main.postDelayed({ if (!closed && !guidancePlaying && mediaPlaying)
                    runCatching { aap.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_GAIN, Priority.AUDIO) } }, RELEASE_FIRST_MS)
            } else aap.requestAudioFocus(when {
                playing -> AudioFocusRequestType.AUDIO_FOCUS_GAIN_TRANSIENT_MAY_DUCK
                back -> AudioFocusRequestType.AUDIO_FOCUS_GAIN
                else -> AudioFocusRequestType.AUDIO_FOCUS_RELEASE
            }, if (playing) Priority.CONTROL else Priority.AUDIO)
        }
        if (back && way == AudioTrials.MusicBack.RESTART_MEDIA) AudioTrials.restartMedia = true
        if (back && way == AudioTrials.MusicBack.GAIN_TWICE)
            main.postDelayed({ if (!closed && !guidancePlaying && mediaPlaying)
                runCatching { aap.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_GAIN, Priority.AUDIO) } }, GAIN_TWICE_MS)
    }
    override val granted: Boolean get() = mediaFocus || guidanceFocusState || guidanceAnswered
}
