// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.car

import aap_protobuf.service.ServiceOuterClass.Service
import aap_protobuf.service.control.message.DriverPositionOuterClass.DriverPosition
import aap_protobuf.service.control.message.ServiceDiscoveryResponseOuterClass.ServiceDiscoveryResponse
import aap_protobuf.service.media.shared.message.MediaCodecTypeOuterClass.MediaCodecType
import aap_protobuf.service.media.sink.message.AudioStreamTypeOuterClass.AudioStreamType
import android.os.SystemClock
import android.util.Log
import app.idmate.mate.carlink.CarInternet
import app.idmate.mate.carlink.CarPairing
import app.idmate.mate.carlink.OwnBluetooth
import net.prototux.aare.DiagLog
import net.prototux.aare.R
import net.prototux.aare.aap.AapSession
import net.prototux.aare.aap.ServiceChannel
import net.prototux.aare.aap.channels.AudioChannel
import net.prototux.aare.aap.channels.BluetoothChannel
import net.prototux.aare.aap.channels.InputChannel
import net.prototux.aare.aap.channels.MediaPlaybackChannel
import net.prototux.aare.aap.channels.MicrophoneChannel
import net.prototux.aare.aap.channels.NavigationStatusChannel
import net.prototux.aare.aap.channels.SensorChannel
import net.prototux.aare.aap.channels.VideoChannel
import net.prototux.aare.car.CarSession.Companion.TAG
import net.prototux.aare.car.CarSession.Companion.videoType
import net.prototux.aare.rememberCar

internal fun CarSession.discoverServices(response: ServiceDiscoveryResponse): List<ServiceChannel> {
    headUnitName = AapSession.describe(response).substringBefore(" [").ifBlank { response.displayName }
    response.headunitInfo.let { hu ->
        vehicleOverride = VehicleOverrides.forHeadUnit(context,
            make = hu.make.ifEmpty { response.make }, model = hu.model.ifEmpty { response.model }, name = headUnitName)
        vehicleOverride?.let { Log.i(TAG, "vehicles.json override for \"$headUnitName\": $it") }
    }
    CarData.discovered(response, owner = this)
    val rhd = response.driverPosition == DriverPosition.DRIVER_POSITION_RIGHT
    main.post {
        if (!CarData.currentSession(this)) return@post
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
                DiagLog.add("car Wi-Fi: the car named its Wi-Fi (${DiagLog.wifi(ssid)}, $mode) over the cable")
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
