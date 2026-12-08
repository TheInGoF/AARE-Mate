// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.car

import aap_protobuf.service.media.sink.message.AudioStreamTypeOuterClass.AudioStreamType
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import app.idmate.mate.carlink.OwnBluetooth
import app.idmate.mate.navi.guide.NaviHeadUp
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.carBack
import app.idmate.mate.navi.guide.carGone
import app.idmate.mate.sound.MediaFade
import app.idmate.mate.sound.SpokenPause
import app.idmate.mate.speech.Dictation
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import net.prototux.aare.R
import net.prototux.aare.Settings

internal fun CarSession.start() {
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

internal fun CarSession.teardown() {
    closed = true
    main.removeCallbacks(duckWatch)
    // Session ending while music fed the car: pause it, so it doesn't jump to the phone speaker.
    pauseIfFeedingCar(media, feedingCar = audioOuts.containsKey(AudioStreamType.AUDIO_STREAM_MEDIA))
    main.removeCallbacks(focusCheck)
    // System I-172: a new session that already has the car set these for itself - not wiped by the old one ending late
    val replaced = CarData.ownedByOther(this)
    if (!replaced) {
        net.prototux.aare.notify.CarNotificationListener.sink = null
        net.prototux.aare.notify.CarNotificationListener.waitingSink = null
        net.prototux.aare.notify.CarNotificationListener.onSpeech = null
    }
    // System I-195: the screen's thread does not wait for the sound threads, they end by themselves
    audioOuts.values.forEach { it.stopNoWait() }; audioOuts.clear()
    phoneBridge?.stop(); phoneBridge = null
    carPairing?.stop(); carPairing = null
    internetWatch?.stop(); internetWatch = null
    locationFeed.stop()
    // the car is gone: Mate Navi's trip waits up to 10 min for it, then ends (kept for "Fortsetzen") - System I-082
    if (!replaced) NaviHeadUp.sink = null
    NaviKeep.carGone()
    drivingMode.stop()
    cluster?.stop()
    if (!replaced) Dictation.carMic = null
    micRouter.shutdown()
    teardownVideo()
    runtime.stop()
    CarData.reset(owner = this)
    scope.cancel()
}

internal fun CarSession.deviceName(): String {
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
internal fun CarSession.phoneBtAddress(): String? {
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

internal fun CarSession.icon(size: Int): ByteArray? = runCatching {
    val d = context.packageManager.getApplicationIcon(context.packageName)
    val bmp = androidx.core.graphics.drawable.DrawableCompat.wrap(d).let {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        it.setBounds(0, 0, size, size); it.draw(c); b
    }
    ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}.getOrNull()
