// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.car

import aap_protobuf.service.ServiceOuterClass.Service
import aap_protobuf.service.control.message.AudioFocusNotificationOuterClass.AudioFocusNotification
import aap_protobuf.service.control.message.AudioFocusRequestTypeOuterClass.AudioFocusRequestType
import aap_protobuf.service.control.message.AudioFocusStateTypeOuterClass.AudioFocusStateType
import aap_protobuf.service.control.message.DriverPositionOuterClass.DriverPosition
import aap_protobuf.service.control.message.NavFocusTypeOuterClass.NavFocusType
import aap_protobuf.service.control.message.ServiceDiscoveryResponseOuterClass.ServiceDiscoveryResponse
import aap_protobuf.service.inputsource.message.InputReportOuterClass.InputReport
import aap_protobuf.service.media.shared.message.MediaCodecTypeOuterClass.MediaCodecType
import aap_protobuf.service.media.shared.message.UiConfigOuterClass.UiConfig
import aap_protobuf.service.media.sink.message.AudioStreamTypeOuterClass.AudioStreamType
import aap_protobuf.service.media.sink.message.VideoCodecResolutionTypeOuterClass.VideoCodecResolutionType
import aap_protobuf.service.media.sink.message.VideoConfigurationOuterClass.VideoConfiguration
import aap_protobuf.service.media.sink.message.VideoFrameRateTypeOuterClass.VideoFrameRateType
import aap_protobuf.service.mediaplayback.message.MediaPlaybackMetadataOuterClass.MediaPlaybackMetadata
import aap_protobuf.service.mediaplayback.message.MediaPlaybackStatusOuterClass.MediaPlaybackStatus
import aap_protobuf.service.sensorsource.message.SensorBatchOuterClass.SensorBatch
import android.content.Context
import android.graphics.Bitmap
import android.location.Location
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import app.idmate.mate.carlink.CarInternet
import app.idmate.mate.carlink.CarPairing
import app.idmate.mate.carlink.InternetWatch
import app.idmate.mate.carlink.OwnBluetooth
import app.idmate.mate.dash.DashTrail
import app.idmate.mate.debug.CarRecorder
import app.idmate.mate.debug.Recorder
import app.idmate.mate.debug.SessionAapLog
import app.idmate.mate.music.MusicService
import app.idmate.mate.navi.guide.CarFixes
import app.idmate.mate.navi.guide.NaviHeadUp
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.carBack
import app.idmate.mate.navi.guide.carGone
import app.idmate.mate.navi.guide.NaviSpeaker
import app.idmate.mate.sound.AudioTrials
import app.idmate.mate.sound.MediaFade
import app.idmate.mate.sound.SpokenPause
import app.idmate.mate.speech.Dictation
import com.google.protobuf.ByteString
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.prototux.aare.DiagLog
import net.prototux.aare.PinnedHeadUnits
import net.prototux.aare.R
import net.prototux.aare.Settings
import net.prototux.aare.aap.AapLog
import net.prototux.aare.aap.AapSession
import net.prototux.aare.aap.PhoneDescription
import net.prototux.aare.aap.PhoneIdentity
import net.prototux.aare.aap.PinRefusal
import net.prototux.aare.aap.Priority
import net.prototux.aare.aap.ServiceChannel
import net.prototux.aare.aap.SessionOptions
import net.prototux.aare.aap.Transport
import net.prototux.aare.aap.channels.AudioChannel
import net.prototux.aare.aap.channels.BluetoothChannel
import net.prototux.aare.aap.channels.InputChannel
import net.prototux.aare.aap.channels.MediaPlaybackChannel
import net.prototux.aare.aap.channels.MicrophoneChannel
import net.prototux.aare.aap.channels.NavigationStatusChannel
import net.prototux.aare.aap.channels.SensorChannel
import net.prototux.aare.aap.channels.VideoChannel
import net.prototux.aare.audio.AudioPolicySource
import net.prototux.aare.audio.CaptureMethod
import net.prototux.aare.audio.CaptureMethods
import net.prototux.aare.audio.CarAudioOut
import net.prototux.aare.audio.MicRouter
import net.prototux.aare.audio.PcmSource
import net.prototux.aare.audio.PlaybackCaptureSource
import net.prototux.aare.audio.ShizukuPolicySource
import net.prototux.aare.audio.ShizukuSource
import net.prototux.aare.host.CarRuntime
import net.prototux.aare.media.MediaHub
import net.prototux.aare.video.BitrateController
import net.prototux.aare.video.ProjectionDisplay
import net.prototux.aare.video.VideoCodecKind
import net.prototux.aare.video.VideoEncoder

/**
 * One connection to a head unit, on the phone: AAP on one side, the car runtime (UI, hosted
 * apps, media) on the other.
 */
class CarSession(
    private val context: Context,
    private val transport: Transport,
    private val identity: PhoneIdentity,
    private val settings: Settings,
    private val media: MediaHub,
    /** Screen-capture consent, if the user gave it: phone audio to the car, and the phone screen. */
    private val projection: () -> MediaProjection?,
    private val wireless: Boolean,
    /** Identifies the head unit among the trusted certificates: Bluetooth address, USB accessory, or "tcp". */
    peerKey: String,
    /** Trust the head unit's first certificate without asking (Bluetooth bonding already was the user's consent). */
    trustOnFirstUse: Boolean,
    private val listener: Listener,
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

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val runtime = CarRuntime(context, scope, settings, media, ownsMedia = false, phoneScreenAllowed = mirror)
    private val aap = AapSession(transport, identity, PhoneDescription(
        deviceName = deviceName(), label = "Android", instanceId = settings.instanceId,
        smallIcon = icon(32), mediumIcon = icon(64), largeIcon = icon(128),
    ), this, SessionAapLog.also { it.verbose = settings.verboseProtocolLog }, SessionOptions(sendPings = wireless, pins = PinnedHeadUnits(context), peerKey = peerKey, trustOnFirstUse = trustOnFirstUse))

    private var video: VideoChannel? = null
    private var mic: MicrophoneChannel? = null
    private var navStatus: NavigationStatusChannel? = null
    /** The instrument cluster's video, when the car has a cluster display. */
    private var cluster: ClusterDisplay? = null
    private var playback: MediaPlaybackChannel? = null
    private var phoneStatus: net.prototux.aare.aap.channels.PhoneStatusChannel? = null
    @Volatile private var lastPairingAnswer: Pair<Boolean, Boolean>? = null
    @Volatile private var lastPairingAt = 0L
    /** Follows the Bluetooth pairing with the car and answers the car's code (I-005). */
    private var carPairing: CarPairing? = null
    /** Calls, signal, battery and call availability to the car (from onRunning). */
    @Volatile private var phoneBridge: PhoneStatusBridge? = null
    private val audio = ArrayList<AudioChannel>()

    /**
     * The car channel a kind of audio goes to: the first one the car lists. Some cars offer two of
     * a kind (the Ford Mustang Mach-E has two media and two guidance channels, #74). Feeding both
     * made their captures stop each other (Shizuku records once for the whole phone, and an output
     * replaced by the second channel releases that recording), so the car only got silence.
     */
    private fun isPrimary(channel: AudioChannel) = audio.firstOrNull { it.streamType == channel.streamType } === channel

    // @Volatile: written on main (startProjection), read on the AAP reader thread (input) and the
    // encoder callback thread; without it a restart can leave them seeing a stale display/mapper.
    @Volatile private var encoder: VideoEncoder? = null
    @Volatile private var display: ProjectionDisplay? = null
    @Volatile private var touch: TouchMapper? = null
    /** Overrides for this specific head unit from vehicles.json (density, margins…), matched at discovery. */
    @Volatile private var vehicleOverride: VehicleOverride? = null
    /** The video codec matched to this head unit (phone-hardware ∩ car-advertised), chosen at discovery. */
    @Volatile private var videoCodec: VideoCodecKind = VideoCodecKind.H264
    private val audioOuts = java.util.concurrent.ConcurrentHashMap<AudioStreamType, CarAudioOut>()
    private val micRouter = MicRouter({ mic }, { active -> if (aap.state == AapSession.State.RUNNING) aap.voiceSession(active) })
    @Volatile private var mediaFocus = false
    /** The car lets navigation voice play (but not music). */
    @Volatile private var guidanceFocusState = false
    /**
     * The car answered our own guidance request. Some head units (Ford SYNC) answer the transient
     * may-duck request with a plain LOSS: the music lost focus so the prompt can play. Taken as
     * a grant for the guidance channel, or the prompt waits for a GAIN that never comes.
     */
    @Volatile private var guidanceAnswered = false
    @Volatile var headUnitName: String = ""
        private set
    @Volatile var videoDescription: String = ""
        private set

    fun start() {
        // The head unit is waiting for our version answer: start the protocol before the UI work.
        aap.start()
        runtime.microphone = { sink, stopped -> micRouter.open(sink, stopped) }
        // dictation and voice wishes listen through the same router: the car's microphone when it has one (O96)
        Dictation.carMic = { sink, stopped -> micRouter.open(sink, stopped) }
        runtime.projection = projection
        runtime.exitToCar = ::exitToCar
        if (net.prototux.aare.BuildConfig.DEBUG) runtime.debugTap = { x, y, holdMs ->
            val t = SystemClock.uptimeMillis()
            display?.dispatchTouch(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0))
            main.postDelayed({
                val u = SystemClock.uptimeMillis()
                display?.dispatchTouch(android.view.MotionEvent.obtain(t, u, android.view.MotionEvent.ACTION_UP, x, y, 0))
            }, holdMs)
        }
        if (net.prototux.aare.BuildConfig.DEBUG) runtime.debugSwipe = { x0, y0, x1, y1, ms ->
            val t = SystemClock.uptimeMillis()
            val steps = (ms / 16).toInt().coerceAtLeast(2)
            // a finger held still first (a long press, then moved - the plan's stops, O222)
            val hold = debugSwipeHoldMs.also { debugSwipeHoldMs = 0 }
            display?.dispatchTouch(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x0, y0, 0))
            for (i in 1..steps) main.postDelayed({
                val f = i / steps.toFloat()
                val action = if (i == steps) android.view.MotionEvent.ACTION_UP else android.view.MotionEvent.ACTION_MOVE
                display?.dispatchTouch(android.view.MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, x0 + (x1 - x0) * f, y0 + (y1 - y0) * f, 0))
            }, hold + ms * i / steps)
        }
        if (net.prototux.aare.BuildConfig.DEBUG) runtime.debugPinch = { cx, cy, d0, d1, ms ->
            // two fingers on a horizontal line through (cx, cy), their distance going from d0 to d1
            val t = SystemClock.uptimeMillis()
            val steps = (ms / 16).toInt().coerceAtLeast(2)
            fun ev(action: Int, d: Float, n: Int): android.view.MotionEvent {
                val props = Array(n) { i -> android.view.MotionEvent.PointerProperties().apply { id = i; toolType = android.view.MotionEvent.TOOL_TYPE_FINGER } }
                val coords = Array(n) { i -> android.view.MotionEvent.PointerCoords().apply { x = cx + (if (i == 0) -d else d) / 2; y = cy; pressure = 1f; size = 1f } }
                return android.view.MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, n, props, coords, 0, 0, 1f, 1f, 0, 0,
                    android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            }
            val second = 1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT
            display?.dispatchTouch(ev(android.view.MotionEvent.ACTION_DOWN, d0, 1))
            display?.dispatchTouch(ev(android.view.MotionEvent.ACTION_POINTER_DOWN or second, d0, 2))
            for (i in 1..steps) main.postDelayed({
                display?.dispatchTouch(ev(android.view.MotionEvent.ACTION_MOVE, d0 + (d1 - d0) * i / steps, 2))
                if (i == steps) {
                    display?.dispatchTouch(ev(android.view.MotionEvent.ACTION_POINTER_UP or second, d1, 2))
                    display?.dispatchTouch(ev(android.view.MotionEvent.ACTION_UP, d1, 1))
                }
            }, ms * i / steps)
        }
        runtime.onTrip = { _, trip ->
            guidanceChanged(hosted = true, guiding = trip != null)
            navBridge?.update(trip)
        }
        // Mate Navi's own guidance (bauplan step 8): to the cluster and the head-up display like a hosted app's
        NaviHeadUp.sink = { trip ->
            guidanceChanged(hosted = true, guiding = trip != null)
            navBridge?.update(trip)
        }
        // podcasts and audio books pause for Mate's prompts instead of lying under them (System I-083)
        SpokenPause.init(context)
        // the music's level under a prompt, as chosen (System L-106)
        MediaFade.low = settings.promptDuckPercent / 100.0
        // a trip that waited during a short break goes on (System I-082)
        NaviKeep.scope.launch { NaviKeep.carBack() }
        runtime.onPhoneGuidance = { g ->
            guidanceChanged(hosted = false, guiding = g != null)
            navBridge?.updatePhone(g)
        }
        runtime.start()
        listener.onStatus(this, context.getString(R.string.notif_status_connecting_to, transport.name))
    }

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

    override fun onServiceDiscovery(session: AapSession, response: ServiceDiscoveryResponse): List<ServiceChannel> {
        headUnitName = AapSession.describe(response).substringBefore(" [").ifBlank { response.displayName }
        response.headunitInfo.let { hu ->
            vehicleOverride = VehicleOverrides.forHeadUnit(context,
                make = hu.make.ifEmpty { response.make }, model = hu.model.ifEmpty { response.model }, name = headUnitName)
            vehicleOverride?.let { Log.i(TAG, "vehicles.json override for \"$headUnitName\": $it") }
        }
        CarData.discovered(response, owner = this)
        val rhd = response.driverPosition == DriverPosition.DRIVER_POSITION_RIGHT
        main.post {
            runtime.ui.headUnitName = response.displayName.ifBlank { headUnitName }
            listener.onStatus(this, context.getString(R.string.notif_status_connected_to, headUnitName))
            settings.rememberCar(runtime.ui.headUnitName)
        }
        val channels = ArrayList<ServiceChannel>()
        // Input services are resolved after the loop, once the main display id is known: a car with
        // a cluster/second screen lists one input service per display, several of them empty.
        val inputServices = ArrayList<Service>()
        var mainDisplayId = 0
        for (s in response.channelsList) {
            when {
                s.hasMediaSinkService() && s.mediaSinkService.videoConfigsCount > 0 -> {
                    // The main display, and the instrument cluster's if the car has one (display_type CLUSTER).
                    when (s.mediaSinkService.displayType.number) {
                        0 -> if (video == null) {
                            mainDisplayId = s.mediaSinkService.displayId
                            videoCodec = pickVideoCodec(s.mediaSinkService.videoConfigsList)
                            video = VideoChannel(s, videoListener(rhd), videoType(videoCodec)).also { channels += it }
                        }
                        1 -> if (cluster == null) cluster = ClusterDisplay(context, runtime).also { channels += it.open(s) }
                    }
                }
                s.hasMediaSinkService() -> {
                    val sink = s.mediaSinkService
                    when {
                        // The official phone never uses telephony audio (calls stay on Bluetooth HFP).
                        sink.audioType == AudioStreamType.AUDIO_STREAM_TELEPHONY -> Unit
                        // We only encode PCM. A few head units advertise an AAC sink (sometimes
                        // alongside a PCM one, sometimes before it) and feeding PCM to it gives
                        // silence, so skip it: a PCM sink of the same stream, if the car lists one,
                        // becomes the primary instead. Codecs default to PCM, so cars that don't
                        // advertise one are unaffected.
                        sink.availableType != MediaCodecType.MEDIA_CODEC_AUDIO_PCM ->
                            Log.i(TAG, "skipping ${sink.audioType.name.removePrefix("AUDIO_STREAM_")} sink #${s.id}: " +
                                "needs ${sink.availableType.name.removePrefix("MEDIA_CODEC_AUDIO_")}, we only send PCM")
                        else -> AudioChannel(s, audioListener).also { audio += it; channels += it }
                    }
                }
                s.hasMediaSourceService() -> mic = MicrophoneChannel(s, micListener).also { channels += it }
                s.hasInputSourceService() -> inputServices += s
                s.hasSensorSourceService() -> channels += SensorChannel(s, sensorListener)
                s.hasNavigationStatusService() -> navStatus = NavigationStatusChannel(s).also { channels += it }
                s.hasMediaPlaybackService() -> playback = MediaPlaybackChannel(s).also { channels += it }
                s.hasPhoneStatusService() -> phoneStatus = net.prototux.aare.aap.channels.PhoneStatusChannel(s) { phoneBridge?.onInput(it) }.also { channels += it }
                // the car's Wi-Fi projection service (wireless Android Auto): opened like Android Auto does (AARE c2c16df)
                s.hasWifiProjectionService() -> channels += net.prototux.aare.aap.channels.WifiProjectionChannel(s) { ssid, pass, mode ->
                    // the car's Wi-Fi learnt over the cable: suggested to Android at once, so the tablet joins it (and takes its
                    // internet) without a wireless start first (18.11.2026)
                    DiagLog.add("car Wi-Fi: the car named its Wi-Fi \"$ssid\" ($mode) over the cable")
                    val security = when (mode) {
                        "OPEN" -> net.prototux.aare.aap.wireless.WifiSecurity.OPEN
                        "WPA_PERSONAL", "WPA2_PERSONAL", "WPA_WPA2_PERSONAL" -> net.prototux.aare.aap.wireless.WifiSecurity.WPA2_PERSONAL
                        else -> net.prototux.aare.aap.wireless.WifiSecurity.UNSUPPORTED
                    }
                    val named = net.prototux.aare.aap.wireless.WifiCredentials(ssid, pass, null, security, 0, null)
                    // System I-163: by this name the car's Wi-Fi is known when the tablet joins it (and is forgotten then)
                    runCatching { app.idmate.mate.carlink.CarWifiForget.named(context, ssid) }
                    runCatching { CarInternet.suggest(context, named) }
                    // System L-132: the car's Wi-Fi as Mate's own network for the minute Shizuku's start needs one
                    runCatching { app.idmate.mate.carlink.ShizukuWifi.offer(context, named) }
                    // suggested before: whether Android allows it now
                    runCatching { CarInternet.checkApproval(context) }
                }
                s.hasBluetoothService() -> {
                    val carBt = s.bluetoothService.carAddress
                    lateinit var bt: BluetoothChannel
                    // the car's code is answered after comparing it with the tablet's (I-005)
                    val pairing = if (OwnBluetooth.valid(carBt)) CarPairing(context, carBt.trim().uppercase()) { ok -> bt.sendAuthenticationResult(ok) }.also { carPairing = it } else null
                    bt = BluetoothChannel(s, phoneBtAddress(), object : BluetoothChannel.Listener {
                        override fun onPairingResponse(alreadyPaired: Boolean, ok: Boolean) {
                            // the car answers several times in a row at times (log 18.11.2026, 19:03:10: four alike): once is enough
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (lastPairingAnswer == (alreadyPaired to ok) && now - lastPairingAt < 10_000L) return
                            lastPairingAnswer = alreadyPaired to ok; lastPairingAt = now
                            DiagLog.add("car bluetooth: the car was told which phone this is - ${if (ok) "accepted" else "refused"}${if (alreadyPaired) " (already paired)" else ""}")
                            if (!ok) return
                            // the pairing itself follows from the phone's side (I-005)
                            if (!alreadyPaired) pairing?.start()
                            val (did, begun) = OwnBluetooth.bondWithCar(context, carBt)
                            DiagLog.add("car bluetooth: $did")
                            if (begun) main.post { runtime.notice(context.getString(R.string.bt_pair_title), context.getString(R.string.bt_pair_text), durationMs = 15_000) }
                        }
                        override fun onAuthenticationData(code: String) {
                            DiagLog.add("car bluetooth: the car sent its pairing code")
                            main.post {
                                runtime.notice(context.getString(R.string.bt_pair_title), context.getString(R.string.bt_pair_code, code), durationMs = 25_000)
                                pairing?.let { it.start(); it.onCarCode(code) } ?: bt.sendAuthenticationResult(true)
                            }
                        }
                    })
                    channels += bt
                }
            }
        }
        // The input service for the projected (main) display: match its display id, require a real
        // non-secondary touch panel, and skip the empty input services a multi-screen unit lists.
        fun realTouch(s: Service) = s.inputSourceService.touchscreenList.any { (it.width > 0 || it.height > 0) && !it.isSecondary }
        val mainInput = inputServices.firstOrNull { it.inputSourceService.displayId == mainDisplayId && realTouch(it) }
            ?: inputServices.firstOrNull(::realTouch)
            ?: inputServices.firstOrNull()
        mainInput?.let { s ->
            InputChannel(s, inputListener).also { ch ->
                ch.touchScreen?.let { touchSize = it.width to it.height }
                channels += ch
                Log.i(TAG, "input: display ${s.inputSourceService.displayId} panel ${ch.touchScreen?.let { "${it.width}x${it.height}" } ?: "none"} of ${inputServices.size} service(s)")
            }
        }
        // Into the kept log, not only logcat: which sound formats the car offers on each channel
        // (test drive B1: the ID.7's prompts channel differs from the desk's head units).
        DiagLog.add("audio offered: " + audio.joinToString { ch ->
            "${ch.streamType.name.removePrefix("AUDIO_STREAM_")}#${ch.id} " +
                ch.service.mediaSinkService.audioConfigsList.joinToString("|") { "${it.samplingRate}/${it.numberOfBits}/${it.numberOfChannels}" } +
                if (isPrimary(ch)) "" else " (not used: a second channel of this kind)"
        })
        // The car's whole description of itself (screens, densities, margins, sound, sensors, input),
        // kept per car for looking at afterwards (test drive T1: what does the car tell Mate?).
        runCatching {
            val dir = java.io.File(context.getExternalFilesDir(null), "cars").apply { mkdirs() }
            val name = headUnitName.replace(Regex("[^A-Za-z0-9._-]+"), "_").take(60).ifEmpty { "car" }
            java.io.File(dir, "$name.txt").writeText(response.toString())
        }.onFailure { Log.w(TAG, "car description not kept", it) }
        return channels
    }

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

    /** Matches the head unit's advertised video codecs against what this phone can hardware-encode. */
    private fun pickVideoCodec(configs: List<VideoConfiguration>): VideoCodecKind {
        val advertised = configs.map(::configCodec).toSet()
        val kind = matchVideoCodec(advertised, settings.forceH264) { VideoEncoder.hardwareEncodes(it) }
        Log.i(TAG, "video codec: ${kind.label} (car offers ${advertised.joinToString { it.name.removePrefix("MEDIA_CODEC_VIDEO_") }}" +
            (if (settings.forceH264) ", H.264 forced" else "") + ")")
        return kind
    }

    private fun videoListener(rightHandDrive: Boolean) = object : VideoChannel.Listener {
        override fun chooseConfiguration(configs: List<VideoConfiguration>, preferred: List<Int>): Int =
            chooseVideo(configs, preferred, vehicleOverride?.maxHeight ?: settings.maxVideoHeight,
                vehicleOverride?.prefer60fps ?: settings.prefer60fps, videoType(videoCodec))

        override fun onVideoStart(index: Int, config: VideoConfiguration) {
            main.post {
                if (closed) return@post
                try {
                    startProjection(config, rightHandDrive)
                } catch (e: Exception) {
                    // Never crash the app over one car: end this session and say why.
                    Log.e(TAG, "can't start the projection", e)
                    listener.onStatus(this@CarSession, context.getString(R.string.notif_status_cant_start_video, e.message))
                    aap.stop()
                }
            }
        }

        override fun onVideoFocus(projected: Boolean) {
            Log.i(TAG, "video focus: ${if (projected) "projected" else "native"}")
            main.post {
                encoder?.setSuspended(!projected)
                if (projected) encoder?.requestKeyFrame()
            }
        }

        override fun onKeyFrameNeeded() {
            encoder?.requestKeyFrame()
        }

        override fun onUiConfig(config: UiConfig) {
            // New insets or margins: lay the projection out again with them.
            main.post {
                if (closed) return@post
                val last = videoConfig ?: return@post
                Log.i(TAG, "UI config update from the head unit")
                try {
                    startProjection(last.toBuilder().setUiConfig(config).build(), rightHandDrive)
                } catch (e: Exception) {
                    Log.e(TAG, "can't apply the new UI config, keeping the old one", e)
                    try {
                        startProjection(last, rightHandDrive)
                    } catch (e: Exception) {
                        Log.e(TAG, "can't restart the projection", e)
                        aap.stop()
                    }
                }
            }
        }
    }

    /** The configuration the projection runs with (main thread), for UI config updates. */
    private var videoConfig: VideoConfiguration? = null

    private fun startProjection(config: VideoConfiguration, rightHandDrive: Boolean) {
        teardownVideo()
        videoConfig = config
        val (w, h) = resolution(config.codecResolution)
        val fps = if (config.frameRate == VideoFrameRateType.VIDEO_FPS_60) 60 else 30
        projectionFps = fps
        val dpi = vehicleOverride?.dpi ?: if (config.density > 0) config.density else defaultDensity(minOf(w, h))
        val layout = ProjectionLayout.of(config, w, h).let { base ->
            val o = vehicleOverride
            if (o?.widthMargin == null && o?.heightMargin == null) base
            else {
                // vehicles.json overrides the car's reported margins (split evenly, like the official phone).
                val fw = (o.widthMargin ?: (base.marginLeft + base.marginRight)).coerceIn(0, w - 1)
                val fh = (o.heightMargin ?: (base.marginTop + base.marginBottom)).coerceIn(0, h - 1)
                base.copy(marginLeft = fw / 2, marginRight = fw - fw / 2, marginTop = fh / 2, marginBottom = fh - fh / 2)
            }
        }
        videoDescription = "${w}x$h@$fps ${dpi}dpi" + layout.describe()
        Log.i(TAG, "projection $videoDescription")

        val ch = video ?: return
        // lateinit: the sink below needs to know whether its encoder is still the current one.
        lateinit var enc: VideoEncoder
        enc = VideoEncoder(w, h, fps, kind = videoCodec, sink = object : VideoEncoder.Sink {
            private var frames = 0
            // Per stream: a restart (new config, encoder error) starts again from the full bitrate.
            private val abr = BitrateController(VideoEncoder.defaultBitrate(w, h, fps)) { encoder?.setBitrate(it) }
            override fun onCodecConfig(data: ByteArray, offset: Int, length: Int) {
                Log.i(TAG, "codec config: $length bytes")
                ch.sendCodecConfig(data, offset, length)
            }
            override fun onFrame(data: ByteArray, offset: Int, length: Int, ptsUs: Long, keyFrame: Boolean) {
                frames++
                if (frames == 1 || keyFrame && frames < 100 || frames % 600 == 0) {
                    Log.i(TAG, "video frame $frames (${if (keyFrame) "key, " else ""}$length bytes), focused=${ch.focused}, dropped=${ch.droppedFrames}, ${ch.window}")
                }
                ch.sendFrame(data, offset, length, ptsUs, keyFrame) { encoder?.recycle(it) }
                abr.onFrame(ch)
            }
            override fun onError(e: Exception) {
                Log.e(TAG, "encoder failed, restarting", e)
                main.post {
                    // The session ended, or this encoder was already replaced: nothing to restart.
                    if (closed || encoder !== enc) return@post
                    try {
                        if (!encoderRestarts.allow()) throw IllegalStateException("the encoder keeps failing", e)
                        startProjection(videoConfig ?: config, rightHandDrive)
                    } catch (failure: Exception) {
                        // Same as a failed first start: end the session (onClosed tears it all down).
                        Log.e(TAG, "can't restart the projection", failure)
                        listener.onStatus(this@CarSession, context.getString(R.string.notif_status_cant_start_video, failure.message))
                        aap.stop()
                    }
                }
            }
        })
        enc.start()
        encoder = enc

        runtime.densityDpi = dpi
        runtime.screenWidthDp = layout.contentWidth * 160 / dpi
        runtime.screenHeightDp = layout.contentHeight * 160 / dpi
        runtime.rightHandDrive = rightHandDrive
        // Assigned before show(), so that a failing show() still has teardownVideo() release the display.
        val pd = ProjectionDisplay(context, w, h, dpi, enc.inputSurface) {
            val d = LocalDensity.current
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                // The car's margins are pixels of its screen: they are taken off here, at the display's own
                // density. Handed into Root they were measured again at Mate's size for this car - at 130 %
                // a margin of 100 px became 130 (a strip of nothing above and below, test drive B7), below
                // 100 % too little, with the edge of the screen cut off.
                with(d) {
                    Box(Modifier.fillMaxSize().padding(start = layout.padLeft.toDp(), top = layout.padTop.toDp(), end = layout.padRight.toDp(), bottom = layout.padBottom.toDp())) {
                        runtime.Root()
                    }
                }
            }
        }
        display = pd
        pd.show()
        // Pass the declared panel as-is (0 when the head unit declares none); the mapper resolves
        // the source resolution, including 0x0, visible-pixel and under-declared panels.
        val inputCh = touchSize
        touch = TouchMapper(inputCh?.first ?: 0, inputCh?.second ?: 0, layout)
    }

    /** An encoder that fails again and again ends the session rather than restart forever. */
    private val encoderRestarts = RestartLimiter(MAX_RESTARTS, RESTART_WINDOW_MS)

    private fun teardownVideo() {
        display?.release(); display = null
        encoder?.stop(); encoder = null
    }

    // ------------------------------------------------------------------ input

    @Volatile private var touchSize: Pair<Int, Int>? = null

    private val inputListener = object : InputChannel.Listener {
        override fun onInput(report: InputReport) {
            if (report.hasTouchEvent()) {
                val ev = touch?.map(report.touchEvent) ?: return
                Recorder.touch(ev)
                display?.dispatchTouch(ev)
            }
            if (report.hasKeyEvent()) {
                for (k in report.keyEvent.keysList) {
                    Log.d(TAG, "input key: code=${k.keycode} down=${k.down} long=${k.longpress}")
                    Recorder.event("TASTE ${k.keycode} ${if (k.down) "ab" else "auf"}")
                    main.post { onKey(k.keycode, k.down, k.longpress) }
                }
            }
            if (report.hasRelativeEvent()) {
                for (r in report.relativeEvent.dataList) {
                    Log.d(TAG, "input rotary: keycode=${r.keycode} delta=${r.delta}")
                }
                // Rotary controller: each detent moves focus to the next/previous element in layout
                // order, like Android Auto. Compose maps Tab to "focus next" and Shift+Tab to
                // "focus previous" (not D-pad up/down, which is 2D spatial and wrong for a knob).
                for (r in report.relativeEvent.dataList) {
                    val meta = if (r.delta < 0) KeyEvent.META_SHIFT_ON else 0
                    repeat(kotlin.math.abs(r.delta)) {
                        val t = SystemClock.uptimeMillis()
                        display?.dispatchKey(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB, 0, meta))
                        display?.dispatchKey(KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_TAB, 0, meta))
                    }
                }
            }
        }
    }

    /** HOME goes to the dashboard; held, it hands the screen back to the car. */
    private val homeKey = LongPressKey(onPress = { runtime.actions.goHome() }, onLongPress = ::exitToCar)

    private fun onKey(code: Int, down: Boolean, longPress: Boolean) {
        when (code) {
            KeyEvent.KEYCODE_HOME -> homeKey.onKey(down, longPress)
            KeyEvent.KEYCODE_BACK -> if (!down) back()
            KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_ASSIST -> if (!down) runtime.assistant()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> if (!down) media.playPause()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (!down && runtime.ui.nowPlaying?.playing != true) media.playPause()
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> if (!down) media.pause()
            KeyEvent.KEYCODE_MEDIA_NEXT -> if (!down) media.next()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (!down) media.previous()
            KEYCODE_MEDIA -> if (!down) runtime.ui.app(runtime.ui.activeMediaAppId)?.let(runtime.actions::openApp)
            KEYCODE_NAVIGATION, KEYCODE_TURN_CARD -> if (!down) runtime.ui.app(runtime.ui.activeNavAppId)?.let(runtime.actions::openApp)
            // The car's dedicated Phone button opens the phone app; the Call/Endcall keys answer and hang up.
            KEYCODE_TEL -> if (!down) runtime.ui.app(CarRuntime.PHONE_ID)?.let(runtime.actions::openApp)
            KeyEvent.KEYCODE_CALL -> if (!down) { if (runtime.ui.call?.ringing == true) runtime.actions.answerCall() else runtime.ui.app(CarRuntime.PHONE_ID)?.let(runtime.actions::openApp) }
            KeyEvent.KEYCODE_ENDCALL -> if (!down) runtime.actions.endCall()
            // The Radio button hands the screen back to the car's own source (radio, media…), like "exit".
            KEYCODE_RADIO -> if (!down) exitToCar()
            else -> display?.dispatchKey(KeyEvent(if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code))
        }
    }

    /**
     * The car's Back key. A Compose BackHandler on the car screen (the media browser going up a
     * folder) comes first, as it would for the phone's own Back; then the runtime's back stack.
     * The assistant overlay closes before anything under it handles Back.
     */
    private fun back() {
        if (runtime.ui.assistantAppId == null && display?.back() == true) return
        runtime.back()
    }

    // ------------------------------------------------------------------ sensors

    /** Do Not Disturb and auto-reply while connected. */
    private val drivingMode = DrivingMode(context, settings)

    /** The car's GPS as the phone's location, so apps don't mix two positions. */
    private val locationFeed = PhoneLocationFeed(context)

    private val sensorListener = object : SensorChannel.Listener {
        override fun onSensors(batch: SensorBatch) {
            CarData.update(batch) // every sensor, for car apps and the assistant
            var carSensors = false
            batch.locationDataList.lastOrNull()?.let { l ->
                runtime.carLocation = Location("car").apply {
                    latitude = l.latitudeE7 / 1e7
                    longitude = l.longitudeE7 / 1e7
                    if (l.hasAccuracyE3()) accuracy = l.accuracyE3 / 1e3f
                    if (l.hasAltitudeE2()) altitude = l.altitudeE2 / 1e2
                    if (l.hasSpeedE3()) speed = l.speedE3 / 1e3f
                    if (l.hasBearingE6()) bearing = l.bearingE6 / 1e6f
                    time = System.currentTimeMillis()
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                }.also {
                    // Mate Navi's real position (F1): the car's GPS
                    CarFixes.push(it)
                    // System L-117: the way driven, for the dashboard's map
                    DashTrail.note(it.latitude, it.longitude, SystemClock.elapsedRealtime())
                    // Turned off mid-drive: give the phone its own GPS back now, not at the disconnect.
                    if (settings.carGpsForPhone) locationFeed.push(it) else locationFeed.stop()
                }
                carSensors = true
            }
            batch.compassDataList.lastOrNull()?.let { runtime.carHeading = it.bearingE6 / 1e6f; carSensors = true }
            if (carSensors) runtime.carSensorsChanged()
            batch.nightModeDataList.lastOrNull()?.let { n ->
                main.post { runtime.carNightMode(n.nightMode) }
            }
            batch.drivingStatusDataList.lastOrNull()?.let { d ->
                main.post { runtime.carDriving(d.status != 0) }
            }
        }
    }

    // ------------------------------------------------------------------ audio

    private val audioListener = object : AudioChannel.Listener {
        override fun onAudioReady(channel: AudioChannel, config: aap_protobuf.service.media.shared.message.AudioConfigurationOuterClass.AudioConfiguration) {
            if (!settings.carAudio) return
            if (channel.streamType != AudioStreamType.AUDIO_STREAM_MEDIA && channel.streamType != AudioStreamType.AUDIO_STREAM_GUIDANCE) return
            if (!isPrimary(channel)) return
            main.post { startAudio(channel) }
        }
        override fun onUnderflow(channel: AudioChannel) { if (isPrimary(channel)) audioOuts[channel.streamType]?.onUnderflow() }
    }

    /** Capture methods that failed in this session: the next best one is used instead. */
    private val failedCapture = HashSet<CaptureMethod>()
    @Volatile private var mediaPlaying = false
    @Volatile private var guidancePlaying = false
    private var internetWatch: InternetWatch? = null
    /** A prompt ended while music played and the car hasn't said yet that the music has its focus back. */
    @Volatile private var musicBackPending = false
    /** The car's last word on focus, and when the last prompt ended (elapsedRealtime). */
    @Volatile private var carFocus: AudioFocusStateType? = null
    @Volatile private var guidanceEndedAt = 0L

    /**
     * The music left low after a prompt (17.11.2026, again after a speed warning: "dass dort die Musik nicht wieder
     * hochgegangen ist"): every 2 s - a comparison, no work of its own - no prompt playing, music playing, and the car
     * still holding it lowered for the prompt more than [STUCK_MS] after the prompt ended: the music's focus is asked
     * for again (every few seconds until the car gives it), whatever the earlier asking gave up on.
     */
    private val duckWatch = object : Runnable {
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

    /**
     * Phone audio to one car channel, with the best capture method available. Android Auto's own
     * method (audio policy) feeds music and navigation voice to their own channels; the others
     * only have one mixed stream, which goes to the media channel.
     */
    private fun startAudio(channel: AudioChannel) {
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
    private val mediaFocusRequests = object : CarAudioOut.Focus {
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

    /**
     * Without an answer, ask again: once the same way, like Android Auto (which asks again after
     * 500 ms, up to 3 times), then releasing first. Some head units (a Jancar one) drop the answer
     * to a request made before their session is ready, and never answer a request that doesn't
     * change their state.
     */
    private val mediaFocusRetry = FocusRetry()
    // Guards mediaFocusRetry: requests come from the capture thread, answers from the AAP reader, checks on main.
    private val focusLock = Any()
    private val focusCheck = Runnable { checkMediaFocus() }

    /** With focusLock held. Times are uptimeMillis, the handler's clock. */
    private fun scheduleFocusCheck() {
        main.removeCallbacks(focusCheck)
        mediaFocusRetry.nextCheckAtMs()?.let { main.postAtTime(focusCheck, it) }
    }

    private fun checkMediaFocus() {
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
    private val guidanceFocus = object : CarAudioOut.Focus {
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

    // ------------------------------------------------------------------ microphone

    private val micListener = object : MicrophoneChannel.Listener {
        override fun onMicData(data: ByteArray, offset: Int, length: Int, timestampUs: Long) = micRouter.onCarMic(data, offset, length)
        override fun onMicOpened(ok: Boolean) = micRouter.onCarMicOpened(ok)
    }

    // ------------------------------------------------------------------ status to the head unit

    private var navBridge: NavStatusBridge? = null
    // Guarded by navLock: trips, phone guidance and onRunning come from different threads.
    private val navLock = Any()
    private var hostedGuiding = false
    private var phoneGuiding = false
    /**
     * A route started and the car wasn't asked for projected nav focus yet. Once per route: a
     * driver who switched to the car's own navigation mid-route isn't overridden at every update,
     * but the next route asks again.
     */
    private var navFocusPending = false

    /** A hosted app's trip or a phone app's guidance started, changed or ended. */
    private fun guidanceChanged(hosted: Boolean, guiding: Boolean) {
        synchronized(navLock) {
            val was = hostedGuiding || phoneGuiding
            if (hosted) hostedGuiding = guiding else phoneGuiding = guiding
            val now = hostedGuiding || phoneGuiding
            if (now && !was) navFocusPending = true
            else if (!now) navFocusPending = false
        }
        requestNavFocus()
    }

    private fun requestNavFocus() {
        synchronized(navLock) {
            if (!navFocusPending || aap.state != AapSession.State.RUNNING) return
            navFocusPending = false
        }
        aap.requestNavFocus(NavFocusType.NAV_FOCUS_PROJECTED)
    }

    private fun turnImage(m: androidx.car.app.navigation.model.Maneuver, w: Int, h: Int): ByteArray? {
        val icon = m.icon ?: return null
        val img = runtime.icons.load(icon, maxOf(w, h), runtime.ui.tripPackage) ?: return null
        val bmp = Bitmap.createScaledBitmap(img.asAndroidBitmap(), w, h, true)
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun png(bmp: Bitmap, w: Int, h: Int): ByteArray? = runCatching {
        val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
        ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }.getOrNull()

    // The car took the audio (its radio, switching off): the pause that follows is not the driver's.
    private var carTookAudio = false

    /**
     * Remembers whether the music plays, for the next connection ([Settings.mediaWasPlaying]). A pause counts
     * only when it lasts and is the driver's: not the gap between two tracks, not the car taking the audio,
     * not a call or a message cutting in - and not the one the end of the connection brings (the scope ends first).
     */
    private fun startPlayingMemory() {
        scope.launch {
            media.playback.map { it?.playing }.distinctUntilChanged().collectLatest { playing ->
                if (playing == null) return@collectLatest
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

    private fun startPlaybackStatus() {
        startPlayingMemory()
        val ch = playback ?: return
        scope.launch {
            var lastTrack: List<Any?>? = null
            var lastArt: Bitmap? = null
            media.playback.collectLatest { p ->
                if (p == null) return@collectLatest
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

    private fun sameArt(a: Bitmap?, b: Bitmap?): Boolean = a === b ||
        (a != null && b != null && a.width == b.width && a.height == b.height && runCatching { a.sameAs(b) }.getOrDefault(false))

    // ------------------------------------------------------------------ teardown

    /** The session ended (main thread): work posted before that and run after must not start anything. */
    private var closed = false

    private fun teardown() {
        closed = true
        main.removeCallbacks(duckWatch)
        // Session ending while music fed the car: pause it, so it doesn't jump to the phone speaker.
        pauseIfFeedingCar(media, feedingCar = audioOuts.containsKey(AudioStreamType.AUDIO_STREAM_MEDIA))
        main.removeCallbacks(focusCheck)
        net.prototux.aare.notify.CarNotificationListener.sink = null
        net.prototux.aare.notify.CarNotificationListener.waitingSink = null
        net.prototux.aare.notify.CarNotificationListener.onSpeech = null
        audioOuts.values.forEach { it.stop() }; audioOuts.clear()
        phoneBridge?.stop(); phoneBridge = null
        carPairing?.stop(); carPairing = null
        internetWatch?.stop(); internetWatch = null
        locationFeed.stop()
        // the car is gone: Mate Navi's trip waits up to 10 min for it, then ends (kept for "Fortsetzen") - System I-082
        NaviHeadUp.sink = null
        NaviKeep.carGone()
        drivingMode.stop()
        cluster?.stop()
        Dictation.carMic = null
        micRouter.shutdown()
        teardownVideo()
        runtime.stop()
        CarData.reset(owner = this)
        scope.cancel()
    }

    private fun deviceName(): String {
        // the tablet's Bluetooth name, as the car lists it for calls: one name for one device (I-005)
        OwnBluetooth.ownName(context)?.let { return it }
        val m = Build.MODEL
        return if (m.startsWith(Build.MANUFACTURER, ignoreCase = true)) m else "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} $m"
    }

    /**
     * The phone's own Bluetooth MAC for the car's pairing handshake, or null if unknown. Prefer the
     * user-set value; else try to read it (Android hides it from apps on most devices, returning
     * null or the 02:00:00:00:00:00 placeholder — then we skip the handshake rather than send junk).
     */
    private fun phoneBtAddress(): String? {
        val fromSecure = runCatching {
            android.provider.Settings.Secure.getString(context.contentResolver, "bluetooth_address")
        }.getOrNull()
        val fromAdapter = runCatching {
            if (context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.address else null
        }.getOrNull()
        // typed in, readable, or asked from the system through Shizuku (18.11.2026, OwnBluetooth)
        return OwnBluetooth.forCar(context, settings, listOf(fromSecure, fromAdapter))
    }

    private fun icon(size: Int): ByteArray? = runCatching {
        val d = context.packageManager.getApplicationIcon(context.packageName)
        val bmp = androidx.core.graphics.drawable.DrawableCompat.wrap(d).let {
            val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b)
            it.setBounds(0, 0, size, size); it.draw(c); b
        }
        ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }.getOrNull()

    companion object {
        /** [AudioTrials.MusicBack]: the music's focus this long after the prompt's was given up, or asked again. */
        private const val RELEASE_FIRST_MS = 300L
        private const val GAIN_TWICE_MS = 1_500L
        private const val DUCK_WATCH_MS = 2_000L
        private const val STUCK_MS = 4_000L
        private const val FADE_AFTER_PROMPT_MS = 10_000L
        private const val ASK_AGAIN_MS = 2_500L

        private const val TAG = "AareSession"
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
