// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.car

import aap_protobuf.service.media.shared.message.UiConfigOuterClass.UiConfig
import aap_protobuf.service.media.sink.message.VideoConfigurationOuterClass.VideoConfiguration
import aap_protobuf.service.media.sink.message.VideoFrameRateTypeOuterClass.VideoFrameRateType
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import net.prototux.aare.R
import net.prototux.aare.aap.channels.VideoChannel
import net.prototux.aare.car.CarSession.Companion.TAG
import net.prototux.aare.car.CarSession.Companion.chooseVideo
import net.prototux.aare.car.CarSession.Companion.configCodec
import net.prototux.aare.car.CarSession.Companion.defaultDensity
import net.prototux.aare.car.CarSession.Companion.matchVideoCodec
import net.prototux.aare.car.CarSession.Companion.resolution
import net.prototux.aare.car.CarSession.Companion.videoType
import net.prototux.aare.host.Root
import net.prototux.aare.video.BitrateController
import net.prototux.aare.video.ProjectionDisplay
import net.prototux.aare.video.VideoCodecKind
import net.prototux.aare.video.VideoEncoder

/** Matches the head unit's advertised video codecs against what this phone can hardware-encode. */
internal fun CarSession.pickVideoCodec(configs: List<VideoConfiguration>): VideoCodecKind {
    val advertised = configs.map(::configCodec).toSet()
    val kind = matchVideoCodec(advertised, settings.forceH264) { VideoEncoder.hardwareEncodes(it) }
    Log.i(TAG, "video codec: ${kind.label} (car offers ${advertised.joinToString { it.name.removePrefix("MEDIA_CODEC_VIDEO_") }}" +
        (if (settings.forceH264) ", H.264 forced" else "") + ")")
    return kind
}

internal fun CarSession.videoListener(rightHandDrive: Boolean) = object : VideoChannel.Listener {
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
                listener.onStatus(this@videoListener, context.getString(R.string.notif_status_cant_start_video, e.message))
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

internal fun CarSession.startProjection(config: VideoConfiguration, rightHandDrive: Boolean) {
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
                    listener.onStatus(this@startProjection, context.getString(R.string.notif_status_cant_start_video, failure.message))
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

internal fun CarSession.teardownVideo() {
    display?.release(); display = null
    encoder?.stop(); encoder = null
}
