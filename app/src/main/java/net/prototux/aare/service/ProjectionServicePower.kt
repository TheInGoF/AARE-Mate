// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import app.idmate.mate.debug.PowerState

/**
 * While a car is connected: the processor awake (as before), Wi-Fi without its power saving, and what Android does to
 * Mate with the screen off into the log (19.11.2026: "Es knarzen alle Töne, aber es knarzen noch alle Töne nicht. Der
 * Unterschied ist eventuell, wenn das Tablet in Standby geht. Eventuell wird dann der Prozessortakt runtergeregelt ...
 * dass wenn die Mate-App im Hintergrund läuft und das Gerät in Standby geht, dass das Telefon dann nicht einfach
 * drosseln darf").
 */
internal fun ProjectionService.acquireWakeLock(wireless: Boolean) {
    if (wakeLock?.isHeld == true) return
    wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aare:projection").apply {
        setReferenceCounted(false)
        acquire(12 * 60 * 60 * 1000L)
    }
    // the Wi-Fi radio only for a wireless link: over the cable it kept the Wi-Fi awake for nothing (System I-135)
    if (wireless) runCatching {
        val wifi = applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = wifi.createWifiLock(mode, "aare:projection").apply { setReferenceCounted(false); acquire() }
    }.onFailure { log("power: Wi-Fi kept awake - not possible: ${it.message}") }
    PowerState.screenOn = getSystemService(PowerManager::class.java).isInteractive
    log("power: " + PowerState.describe(this) + ", processor " + (if (wireless) "and Wi-Fi " else "") + "kept awake while connected")
    if (screenWatch == null) {
        screenWatch = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                PowerState.screenOn = i.action != Intent.ACTION_SCREEN_OFF
                log("power: screen ${if (i.action == Intent.ACTION_SCREEN_OFF) "off" else "on"} - " + PowerState.describe(c))
            }
        }.also { r -> runCatching { registerReceiver(r, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) }) } }
    }
    watchCallChannel()
}

/**
 * Who holds the call channel (19.11.2026: "Und jetzt geht das Telefonsymbol im Fahrzeug nicht mehr weg ... wenn ich
 * die Tonausgabe abbreche, dann sagt er immer noch, ich würde telefonieren"): the audio mode, the Bluetooth voice
 * link to the car and what plays as speech, into the log as they change. Mate itself never opens it; an app that
 * plays voice messages in call mode and keeps it after does.
 */
internal fun ProjectionService.watchCallChannel() {
    val am = getSystemService(android.media.AudioManager::class.java) ?: return
    fun mode(m: Int) = when (m) {
        android.media.AudioManager.MODE_NORMAL -> "normal"; android.media.AudioManager.MODE_RINGTONE -> "ringing"
        android.media.AudioManager.MODE_IN_CALL -> "phone call"; android.media.AudioManager.MODE_IN_COMMUNICATION -> "app call (voice chat)"
        else -> "mode $m" }
    fun state() = "audio mode ${mode(am.mode)}, phone ${when (net.prototux.aare.car.Calls.state(this)) {
        android.telephony.TelephonyManager.CALL_STATE_IDLE -> "idle"; android.telephony.TelephonyManager.CALL_STATE_RINGING -> "ringing"; else -> "in a call" }}, " +
        (if (Build.VERSION.SDK_INT >= 31) "call sound to ${am.communicationDevice?.let { "type ${it.type} ${it.productName}" } ?: "none"}, " else "") +
        "speech playing: ${am.activePlaybackConfigurations.count { it.audioAttributes.usage == android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION }}"
    if (callWatch != null) return
    log("call channel: " + state())
    val r = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            val sco = i.getIntExtra(android.media.AudioManager.EXTRA_SCO_AUDIO_STATE, -1)
            log("call channel: Bluetooth voice link to the car ${when (sco) { 1 -> "open"; 0 -> "closed"; 2 -> "opening"; else -> "error" }} - " + state())
        }
    }
    callWatch = r
    runCatching { registerReceiver(r, android.content.IntentFilter(android.media.AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)) }
    if (Build.VERSION.SDK_INT >= 31) {
        val l = android.media.AudioManager.OnModeChangedListener { log("call channel: " + state()) }
        modeWatch = l
        runCatching { am.addOnModeChangedListener(mainExecutor, l) }
    }
}

internal fun ProjectionService.releaseWakeLock() {
    wakeLock?.takeIf { it.isHeld }?.release()
    wifiLock?.takeIf { it.isHeld }?.let { runCatching { it.release() } }
    wifiLock = null
    screenWatch?.let { runCatching { unregisterReceiver(it) } }
    screenWatch = null
    callWatch?.let { runCatching { unregisterReceiver(it) } }
    callWatch = null
    if (Build.VERSION.SDK_INT >= 31) (modeWatch as? android.media.AudioManager.OnModeChangedListener)?.let { l ->
        runCatching { getSystemService(android.media.AudioManager::class.java).removeOnModeChangedListener(l) } }
    modeWatch = null
}
