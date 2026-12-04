// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.car

import aap_protobuf.service.control.message.AudioFocusNotificationOuterClass.AudioFocusNotification
import aap_protobuf.service.control.message.AudioFocusRequestTypeOuterClass.AudioFocusRequestType
import aap_protobuf.service.control.message.AudioFocusStateTypeOuterClass.AudioFocusStateType
import aap_protobuf.service.control.message.ServiceDiscoveryResponseOuterClass.ServiceDiscoveryResponse
import aap_protobuf.service.media.shared.message.MediaCodecTypeOuterClass.MediaCodecType
import aap_protobuf.service.media.sink.message.AudioStreamTypeOuterClass.AudioStreamType
import aap_protobuf.service.media.sink.message.VideoCodecResolutionTypeOuterClass.VideoCodecResolutionType
import aap_protobuf.service.media.sink.message.VideoConfigurationOuterClass.VideoConfiguration
import aap_protobuf.service.media.sink.message.VideoFrameRateTypeOuterClass.VideoFrameRateType
import android.content.Context
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import app.idmate.mate.carlink.CarPairing
import app.idmate.mate.carlink.InternetWatch
import app.idmate.mate.debug.CarRecorder
import app.idmate.mate.debug.SessionAapLog
import app.idmate.mate.music.MusicService
import app.idmate.mate.sound.AudioTrials
import app.idmate.mate.sound.MediaFade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import net.prototux.aare.DiagLog
import net.prototux.aare.PinnedHeadUnits
import net.prototux.aare.R
import net.prototux.aare.Settings
import net.prototux.aare.aap.AapSession
import net.prototux.aare.aap.PhoneDescription
import net.prototux.aare.aap.PhoneIdentity
import net.prototux.aare.aap.PinRefusal
import net.prototux.aare.aap.Priority
import net.prototux.aare.aap.ServiceChannel
import net.prototux.aare.aap.SessionOptions
import net.prototux.aare.aap.Transport
import net.prototux.aare.aap.channels.AudioChannel
import net.prototux.aare.aap.channels.MediaPlaybackChannel
import net.prototux.aare.aap.channels.MicrophoneChannel
import net.prototux.aare.aap.channels.NavigationStatusChannel
import net.prototux.aare.aap.channels.VideoChannel
import net.prototux.aare.audio.CaptureMethod
import net.prototux.aare.audio.CarAudioOut
import net.prototux.aare.audio.MicRouter
import net.prototux.aare.host.CarRuntime
import net.prototux.aare.host.resumeMedia
import net.prototux.aare.media.MediaHub
import net.prototux.aare.video.ProjectionDisplay
import net.prototux.aare.video.VideoCodecKind
import net.prototux.aare.video.VideoEncoder

/**
 * One connection to a head unit, on the phone: AAP on one side, the car runtime (UI, hosted
 * apps, media) on the other.
 */
class CarSession(
    internal val context: Context,
    internal val transport: Transport,
    private val identity: PhoneIdentity,
    internal val settings: Settings,
    internal val media: MediaHub,
    /** Screen-capture consent, if the user gave it: phone audio to the car, and the phone screen. */
    internal val projection: () -> MediaProjection?,
    internal val wireless: Boolean,
    /** Identifies the head unit among the trusted certificates: Bluetooth address, USB accessory, or "tcp". */
    peerKey: String,
    /** Trust the head unit's first certificate without asking (Bluetooth bonding already was the user's consent). */
    trustOnFirstUse: Boolean,
    internal val listener: Listener,
    /** Offer the phone screen to the car; false for the developer TCP server unless opted in, as its peer is unauthenticated. */
    mirror: Boolean = true,
) : AapSession.Callbacks {

    interface Listener {
        fun onStatus(session: CarSession, status: String)
        /**
         * [reason] for the log only (English); [failed] when the session broke off rather than ended normally.
         * [pinRefusal] is set when the phone refused the head unit's certificate.
         */
        fun onEnded(session: CarSession, reason: String, failed: Boolean, certificateRejected: Boolean, pinRefusal: PinRefusal?)
    }

    internal val main = Handler(Looper.getMainLooper())
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val runtime = CarRuntime(context, scope, settings, media, ownsMedia = false, phoneScreenAllowed = mirror)
    internal val aap = AapSession(transport, identity, PhoneDescription(
        deviceName = deviceName(), label = "Android", instanceId = settings.instanceId,
        smallIcon = icon(32), mediumIcon = icon(64), largeIcon = icon(128),
    ), this, SessionAapLog.also { it.verbose = settings.verboseProtocolLog }, SessionOptions(sendPings = wireless, pins = PinnedHeadUnits(context), peerKey = peerKey, trustOnFirstUse = trustOnFirstUse))

    internal var video: VideoChannel? = null
    internal var mic: MicrophoneChannel? = null
    internal var navStatus: NavigationStatusChannel? = null
    /** The instrument cluster's video, when the car has a cluster display. */
    internal var cluster: ClusterDisplay? = null
    internal var playback: MediaPlaybackChannel? = null
    internal var phoneStatus: net.prototux.aare.aap.channels.PhoneStatusChannel? = null
    @Volatile internal var lastPairingAnswer: Pair<Boolean, Boolean>? = null
    @Volatile internal var lastPairingAt = 0L
    /** Follows the Bluetooth pairing with the car and answers the car's code (I-005). */
    internal var carPairing: CarPairing? = null
    /** Calls, signal, battery and call availability to the car (from onRunning). */
    @Volatile internal var phoneBridge: PhoneStatusBridge? = null
    internal val audio = ArrayList<AudioChannel>()

    /**
     * The car channel a kind of audio goes to: the first one the car lists. Some cars offer two of
     * a kind (the Ford Mustang Mach-E has two media and two guidance channels, #74). Feeding both
     * made their captures stop each other (Shizuku records once for the whole phone, and an output
     * replaced by the second channel releases that recording), so the car only got silence.
     */
    internal fun isPrimary(channel: AudioChannel) = audio.firstOrNull { it.streamType == channel.streamType } === channel

    // @Volatile: written on main (startProjection), read on the AAP reader thread (input) and the
    // encoder callback thread; without it a restart can leave them seeing a stale display/mapper.
    @Volatile internal var encoder: VideoEncoder? = null
    @Volatile internal var display: ProjectionDisplay? = null
    @Volatile internal var touch: TouchMapper? = null
    /** Overrides for this specific head unit from vehicles.json (density, margins…), matched at discovery. */
    @Volatile internal var vehicleOverride: VehicleOverride? = null
    /** The video codec matched to this head unit (phone-hardware ∩ car-advertised), chosen at discovery. */
    @Volatile internal var videoCodec: VideoCodecKind = VideoCodecKind.H264
    internal val audioOuts = java.util.concurrent.ConcurrentHashMap<AudioStreamType, CarAudioOut>()
    internal val micRouter = MicRouter({ mic }, { active -> if (aap.state == AapSession.State.RUNNING) aap.voiceSession(active) })
    @Volatile internal var mediaFocus = false
    /** The car lets navigation voice play (but not music). */
    @Volatile internal var guidanceFocusState = false
    /**
     * The car answered our own guidance request. Some head units (Ford SYNC) answer the transient
     * may-duck request with a plain LOSS: the music lost focus so the prompt can play. Taken as
     * a grant for the guidance channel, or the prompt waits for a GAIN that never comes.
     */
    @Volatile internal var guidanceAnswered = false
    @Volatile var headUnitName: String = ""
        internal set
    @Volatile var videoDescription: String = ""
        internal set

    /** Everything the car sends, recorded for development (O167). */
    private val recorder = CarRecorder(context, transport.name).also { r -> aap.incomingTap = r::record }

    fun stop() = aap.stop()

    /**
     * Asks the head unit to show its own UI (radio, vehicle settings), like Android Auto's "Exit".
     * Focus isn't dropped here: the head unit answers with a native VIDEO_FOCUS_NOTIFICATION (or
     * refuses, and projection carries on), and its projection icon gives the screen back later.
     * Any thread: sends only queue.
     */
    fun exitToCar() {
        val ch = video ?: return
        if (aap.state != AapSession.State.RUNNING || !ch.opened) return
        Log.i(TAG, "asking the car for its own screen")
        ch.requestNativeFocus()
    }

    // ------------------------------------------------------------------ AAP callbacks (reader thread)

    override fun onServiceDiscovery(session: AapSession, response: ServiceDiscoveryResponse): List<ServiceChannel> = discoverServices(response)

    override fun onRunning(session: AapSession) {
        main.post {
            if (closed) return@post
            listener.onStatus(this, context.getString(R.string.notif_status_projecting_to, shownName(headUnitName)))
            navStatus?.let {
                navBridge = NavStatusBridge(it, { m, w, h -> turnImage(m, w, h) }, ::png, HudWords.of(context))
                // whether the car draws its own symbols or takes pictures from Mate (18.11.2026: "Ich weiß nicht, ob eigene
                // Grafiken möglich wären")
                DiagLog.add("head-up display: the car " + if (it.wantsImages) "takes pictures from Mate (${it.imageOptions.width}x${it.imageOptions.height}, ${it.imageOptions.colourDepthBits} bit)"
                    else "draws its own symbols from the turn's type (no pictures)" + ", at most every ${it.minIntervalMs} ms")
            }
            navBridge?.updatePhone(runtime.ui.phoneGuidance)
            // A route that started before the session was running still gets the focus.
            requestNavFocus()
            main.removeCallbacks(duckWatch); main.postDelayed(duckWatch, DUCK_WATCH_MS)
            drivingMode.start()
            net.prototux.aare.notify.CarNotificationListener.sink = { m ->
                drivingMode.onMessage(m.key, m.group)
                if (!m.group || settings.groupMessages) {
                    runtime.remember(m.title, m.text, m.icon, m.actions, m.reply)
                    if (settings.messageBanners) runtime.notice(
                        m.title, if (settings.messagePreview) m.text else context.getString(R.string.msg_banner_no_preview),
                        m.icon, settings.messageBannerSeconds * 1_000L, m.actions, message = true,
                    )
                    if (settings.readMessagesAloud) m.readAloud()
                }
            }
            // What is unread on the phone already: into the message area, without banner or voice.
            net.prototux.aare.notify.CarNotificationListener.waitingSink = { m ->
                if (!m.group || settings.groupMessages) runtime.remember(m.title, m.text, m.icon, m.actions, m.reply)
            }
            net.prototux.aare.notify.CarNotificationListener.catchUp()
            // A message read aloud: music ducks by the audio focus the voice asks for; an audio book or podcast
            // pauses and goes on three seconds earlier.
            net.prototux.aare.notify.CarNotificationListener.onSpeech = { on ->
                MusicService.voice(on, settings.voiceDuckPercent)
                if (on) runtime.media.cutIn() else runtime.media.cutOut(3_000)
            }
            if (settings.resumeMedia) runtime.resumeMedia()
            startPlaybackStatus()
            phoneBridge = PhoneStatusBridge(context, aap, phoneStatus).also { it.start() }
            internetWatch = InternetWatch(context).also { it.start() }
        }
    }

    override fun onAudioFocus(session: AapSession, notification: AudioFocusNotification) {
        // Any word from the car on focus, an answer or its own decision (radio, a call), ends the
        // asking. Before mediaFocus changes, which a check reads.
        val state = notification.focusState
        // After a prompt the music's focus was asked back (test drive B13: the music sometimes stayed
        // low). A late answer to the prompt's own request is no answer to that: keep asking.
        val back = musicBackPending && !guidancePlaying
        carFocus = state
        // the music back after a prompt: faded in over half a second instead of jumping up (17.11.2026: "dass die immer
        // direkt an-aus hochgeht ... so eine halbe Sekunde blenden")
        val given = state == AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN || state == AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN_MEDIA_ONLY
        // (not for the answer to the second asking below: the music is up already)
        if (!guidancePlaying && given && SystemClock.elapsedRealtime() - guidanceEndedAt < FADE_AFTER_PROMPT_MS &&
            SystemClock.elapsedRealtime() > noFadeUntil) MediaFade.start()
        // The car said the music has its focus back - and now and then keeps it low all the same, until something else
        // interrupts (18.11.2026: "eine weitere Unterbrechung hat ihn dann quasi wieder resettet"). A trial: the
        // music's focus is asked for once more a little later, as a second word to the car.
        if (back && given) {
            main.removeCallbacks(askMusicAgain); main.postDelayed(askMusicAgain, ASK_AGAIN_MS)
        }
        val stale = back && state == AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN_TRANSIENT_GUIDANCE_ONLY
        if (back) {
            DiagLog.add("music after a prompt: car answered ${state.name.removePrefix("AUDIO_FOCUS_STATE_")}" + if (stale) ", asking again" else "")
            if (!stale) musicBackPending = false
        }
        val asked = if (stale) null else synchronized(focusLock) { mediaFocusRetry.onAnswered().also { scheduleFocusCheck() } }
        if (asked != null) DiagLog.add("audio focus: the car answered after $asked asks")
        if (!notification.unsolicited && guidancePlaying) {
            // A call or the car's own source taking over arrives as LOSS_TRANSIENT: not a grant.
            guidanceAnswered = state != AudioFocusStateType.AUDIO_FOCUS_STATE_LOSS_TRANSIENT
            DiagLog.add("guidance focus: car answered ${state.name.removePrefix("AUDIO_FOCUS_STATE_")}")
        }
        // Ducking keeps the music going: the head unit lowers it itself.
        mediaFocus = state == AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN || state == AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN_MEDIA_ONLY ||
            state == AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN_TRANSIENT || state == AudioFocusStateType.AUDIO_FOCUS_STATE_LOSS_TRANSIENT_CAN_DUCK
        guidanceFocusState = state == AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN_TRANSIENT_GUIDANCE_ONLY ||
            state == AudioFocusStateType.AUDIO_FOCUS_STATE_LOSS_TRANSIENT_CAN_DUCK
        when {
            // The car took the audio (radio, a call...): pause the phone's media like Android Auto
            // does, and play again when a transient loss ends.
            notification.unsolicited && (state == AudioFocusStateType.AUDIO_FOCUS_STATE_LOSS || state == AudioFocusStateType.AUDIO_FOCUS_STATE_LOSS_TRANSIENT) -> main.post {
                pausedByCar = state == AudioFocusStateType.AUDIO_FOCUS_STATE_LOSS_TRANSIENT && media.playback.value?.playing == true
                carTookAudio = true
                media.pause()
            }
            // Only the car handing focus back resumes: a gain answering our own request means
            // something else is playing now, and the old music must stay paused.
            state == AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN || state == AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN_MEDIA_ONLY -> main.post {
                if (pausedByCar) {
                    pausedByCar = false
                    if (notification.unsolicited && media.playback.value?.playing != true) media.playPause()
                }
            }
        }
    }

    /** Media paused by an unsolicited transient focus loss, to resume on the next gain (main thread). */
    private var pausedByCar = false

    override fun onClosed(session: AapSession, reason: String, error: Throwable?) {
        recorder.close()
        val rejected = session.certificateRejected
        val refusal = session.pinRefusal
        main.post {
            teardown()
            listener.onEnded(this, reason, error != null, rejected, refusal)
        }
    }

    // ------------------------------------------------------------------ video

    /** The configuration the projection runs with (main thread), for UI config updates. */
    internal var videoConfig: VideoConfiguration? = null

    /** An encoder that fails again and again ends the session rather than restart forever. */
    internal val encoderRestarts = RestartLimiter(MAX_RESTARTS, RESTART_WINDOW_MS)

    // ------------------------------------------------------------------ input

    @Volatile internal var touchSize: Pair<Int, Int>? = null

    internal val inputListener = newInputListener()

    /** HOME goes to the dashboard; held, it hands the screen back to the car. */
    internal val homeKey = LongPressKey(onPress = { runtime.actions.goHome() }, onLongPress = ::exitToCar)

    // ------------------------------------------------------------------ sensors

    /** Do Not Disturb and auto-reply while connected. */
    internal val drivingMode = DrivingMode(context, settings)

    /** The car's GPS as the phone's location, so apps don't mix two positions. */
    internal val locationFeed = PhoneLocationFeed(context)

    internal val sensorListener = newSensorListener()

    // ------------------------------------------------------------------ audio

    internal val audioListener = object : AudioChannel.Listener {
        override fun onAudioReady(channel: AudioChannel, config: aap_protobuf.service.media.shared.message.AudioConfigurationOuterClass.AudioConfiguration) {
            if (!settings.carAudio) return
            if (channel.streamType != AudioStreamType.AUDIO_STREAM_MEDIA && channel.streamType != AudioStreamType.AUDIO_STREAM_GUIDANCE) return
            if (!isPrimary(channel)) return
            main.post { startAudio(channel) }
        }
        override fun onUnderflow(channel: AudioChannel) { if (isPrimary(channel)) audioOuts[channel.streamType]?.onUnderflow() }
    }

    /** Capture methods that failed in this session: the next best one is used instead. */
    internal val failedCapture = HashSet<CaptureMethod>()
    @Volatile internal var mediaPlaying = false
    @Volatile internal var guidancePlaying = false
    internal var internetWatch: InternetWatch? = null
    /** A prompt ended while music played and the car hasn't said yet that the music has its focus back. */
    @Volatile internal var musicBackPending = false
    /** The car's last word on focus, and when the last prompt ended (elapsedRealtime). */
    @Volatile private var carFocus: AudioFocusStateType? = null
    @Volatile internal var guidanceEndedAt = 0L

    /**
     * The music left low after a prompt (17.11.2026, again after a speed warning: "dass dort die Musik nicht wieder
     * hochgegangen ist"): every 2 s - a comparison, no work of its own - no prompt playing, music playing, and the car
     * still holding it lowered for the prompt more than [STUCK_MS] after the prompt ended: the music's focus is asked
     * for again (every few seconds until the car gives it), whatever the earlier asking gave up on.
     */
    internal val duckWatch = object : Runnable {
        override fun run() {
            if (closed) return
            val lowered = carFocus == AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN_TRANSIENT_GUIDANCE_ONLY ||
                carFocus == AudioFocusStateType.AUDIO_FOCUS_STATE_LOSS_TRANSIENT_CAN_DUCK
            val now = SystemClock.elapsedRealtime()
            if (lowered && !guidancePlaying && mediaPlaying && guidanceEndedAt > 0 && now - guidanceEndedAt > STUCK_MS && now - duckAskedAt > STUCK_MS) {
                duckAskedAt = now
                DiagLog.add("music still lowered ${(now - guidanceEndedAt) / 1000} s after a prompt: asking the car for it again")
                musicBackPending = true
                runCatching { aap.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_GAIN, Priority.AUDIO) }
            }
            main.postDelayed(this, DUCK_WATCH_MS)
        }
    }
    private var duckAskedAt = 0L
    @Volatile private var noFadeUntil = 0L
    private val askMusicAgain = Runnable {
        if (closed || guidancePlaying || !mediaPlaying) return@Runnable
        noFadeUntil = SystemClock.elapsedRealtime() + 3_000L
        runCatching { aap.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_GAIN, Priority.AUDIO) }
    }

    internal val mediaFocusRequests = newMediaFocusRequests()

    /**
     * Without an answer, ask again: once the same way, like Android Auto (which asks again after
     * 500 ms, up to 3 times), then releasing first. Some head units (a Jancar one) drop the answer
     * to a request made before their session is ready, and never answer a request that doesn't
     * change their state.
     */
    internal val mediaFocusRetry = FocusRetry()
    // Guards mediaFocusRetry: requests come from the capture thread, answers from the AAP reader, checks on main.
    internal val focusLock = Any()
    internal val focusCheck = Runnable { checkMediaFocus() }

    internal val guidanceFocus = newGuidanceFocus()

    // ------------------------------------------------------------------ microphone

    internal val micListener = object : MicrophoneChannel.Listener {
        override fun onMicData(data: ByteArray, offset: Int, length: Int, timestampUs: Long) = micRouter.onCarMic(data, offset, length)
        override fun onMicOpened(ok: Boolean) = micRouter.onCarMicOpened(ok)
    }

    // ------------------------------------------------------------------ status to the head unit

    internal var navBridge: NavStatusBridge? = null
    // Guarded by navLock: trips, phone guidance and onRunning come from different threads.
    internal val navLock = Any()
    internal var hostedGuiding = false
    internal var phoneGuiding = false
    /**
     * A route started and the car wasn't asked for projected nav focus yet. Once per route: a
     * driver who switched to the car's own navigation mid-route isn't overridden at every update,
     * but the next route asks again.
     */
    internal var navFocusPending = false

    // The car took the audio (its radio, switching off): the pause that follows is not the driver's.
    internal var carTookAudio = false

    // ------------------------------------------------------------------ teardown

    /** The session ended (main thread): work posted before that and run after must not start anything. */
    internal var closed = false

    companion object {
        /** [AudioTrials.MusicBack]: the music's focus this long after the prompt's was given up, or asked again. */
        internal const val RELEASE_FIRST_MS = 300L
        internal const val GAIN_TWICE_MS = 1_500L
        private const val DUCK_WATCH_MS = 2_000L
        private const val STUCK_MS = 4_000L
        private const val FADE_AFTER_PROMPT_MS = 10_000L
        private const val ASK_AGAIN_MS = 2_500L

        internal const val TAG = "AareSession"
        const val KEYCODE_MEDIA = 65537
        const val KEYCODE_NAVIGATION = 65538
        const val KEYCODE_RADIO = 65539
        const val KEYCODE_TEL = 65540
        const val KEYCODE_TURN_CARD = 65544
        /** Encoder restarts allowed in [RESTART_WINDOW_MS], for this display and the cluster's. */
        internal const val MAX_RESTARTS = 3
        internal const val RESTART_WINDOW_MS = 10_000L

        fun resolution(r: VideoCodecResolutionType): Pair<Int, Int> = when (r) {
            VideoCodecResolutionType.VIDEO_800x480 -> 800 to 480
            VideoCodecResolutionType.VIDEO_1280x720 -> 1280 to 720
            VideoCodecResolutionType.VIDEO_1920x1080 -> 1920 to 1080
            VideoCodecResolutionType.VIDEO_2560x1440 -> 2560 to 1440
            VideoCodecResolutionType.VIDEO_3840x2160 -> 3840 to 2160
            VideoCodecResolutionType.VIDEO_720x1280 -> 720 to 1280
            VideoCodecResolutionType.VIDEO_1080x1920 -> 1080 to 1920
            VideoCodecResolutionType.VIDEO_1440x2560 -> 1440 to 2560
            VideoCodecResolutionType.VIDEO_2160x3840 -> 2160 to 3840
        }

        /**
         * Head units should always send a density; when one doesn't, keep the UI readable. By the
         * short side, so a 1080x1920 portrait screen gets the same density as a 1920x1080 one.
         */
        fun defaultDensity(shortSide: Int) = when {
            shortSide >= 1440 -> 320
            shortSide >= 1080 -> 240
            shortSide >= 720 -> 160
            else -> 140
        }

        /**
         * Picks the best configuration the phone can encode comfortably: the largest one within
         * [maxHeight] (short side), preferring 60 fps when asked, among the head unit's preferred
         * indices when it gave any.
         */
        fun chooseVideo(configs: List<VideoConfiguration>, preferred: List<Int>, maxHeight: Int, prefer60: Boolean, codec: MediaCodecType): Int {
            fun portrait(i: Int) = resolution(configs[i].codecResolution).let { it.second > it.first }
            // A screen has one shape: when a head unit offers both, the shape of its first preferred
            // configuration is the screen's (the other one would be letterboxed or squeezed).
            val candidates = videoCandidates(configs, preferred, codec, TAG).let { all ->
                val shape = portrait(preferred.firstOrNull { it in all } ?: all.firstOrNull() ?: return 0)
                all.filter { portrait(it) == shape }
            }
            fun shortSide(i: Int) = resolution(configs[i].codecResolution).let { minOf(it.first, it.second) }
            fun score(i: Int): Int {
                val c = configs[i]
                val s = shortSide(i)
                val fits = s <= maxHeight
                val fps60 = c.frameRate == VideoFrameRateType.VIDEO_FPS_60
                return (if (fits) 1_000_000 else 0) + (if (fits) s else -s) * 10 + (if (fps60 == prefer60) 1 else 0)
            }
            return candidates.maxByOrNull(::score) ?: 0
        }

        /**
         * The configurations worth choosing from: the head unit's preferred ones, and only those in
         * the matched [codec] (a config with no codec given means H.264). With none in that codec at
         * all, the old choice anyway: better a try than no video.
         */
        fun videoCandidates(configs: List<VideoConfiguration>, preferred: List<Int>, codec: MediaCodecType, tag: String): List<Int> {
            fun matches(i: Int) = configCodec(configs[i]) == codec
            val all = configs.indices.filter { preferred.isEmpty() || it in preferred }.ifEmpty { configs.indices.toList() }
            all.filter(::matches).ifEmpty { configs.indices.filter(::matches) }.let { if (it.isNotEmpty()) return it }
            Log.w(tag, "no ${codec.name.removePrefix("MEDIA_CODEC_VIDEO_")} video configuration offered (${configs.map { it.videoCodecType }}), trying one anyway")
            return all
        }

        /** A configuration with no codec set means H.264 (proto default / older head units). */
        fun configCodec(c: VideoConfiguration): MediaCodecType =
            if (c.hasVideoCodecType()) c.videoCodecType else MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP

        /** The head unit's codec type for one of the kinds the phone can hardware-encode. */
        fun videoType(k: VideoCodecKind): MediaCodecType = when (k) {
            VideoCodecKind.H264 -> MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP
            VideoCodecKind.H265 -> MediaCodecType.MEDIA_CODEC_VIDEO_H265
            VideoCodecKind.VP9 -> MediaCodecType.MEDIA_CODEC_VIDEO_VP9
            VideoCodecKind.AV1 -> MediaCodecType.MEDIA_CODEC_VIDEO_AV1
        }

        /**
         * The best codec both sides can do: the most efficient one the head unit advertises and the
         * phone can hardware-encode. Falls back to H.264 (universal). [forceH264] pins H.264 for head
         * units that advertise a newer codec but decode it poorly. [hwEncodes] is the phone's side.
         */
        fun matchVideoCodec(advertised: Set<MediaCodecType>, forceH264: Boolean, hwEncodes: (VideoCodecKind) -> Boolean): VideoCodecKind {
            if (forceH264) return VideoCodecKind.H264
            // Best -> worst by compression efficiency; the first both sides support wins.
            for (kind in listOf(VideoCodecKind.AV1, VideoCodecKind.H265, VideoCodecKind.VP9, VideoCodecKind.H264)) {
                if (videoType(kind) in advertised && hwEncodes(kind)) return kind
            }
            return VideoCodecKind.H264
        }
    }
}

/** Frames per second of the video to the car (30 or 60, as it was agreed): Mate Navi draws its map at this rate. */
@Volatile
internal var projectionFps: Int = 30

/**
 * The car's name for the eye: a word said once (O211: "AARE Desktop AARE desktop head unit" - make, model and the head
 * unit's make repeat each other). The full name stays the key of the settings per car.
 */
private fun shownName(name: String): String {
    val seen = HashSet<String>()
    return name.split(' ').filter { it.isNotBlank() && seen.add(it.lowercase()) }.joinToString(" ")
}

/** Test builds: how long the next debug swipe holds still before it moves. */
@Volatile internal var debugSwipeHoldMs = 0L
