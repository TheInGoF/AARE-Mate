// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import net.prototux.aare.R
import net.prototux.aare.aap.PinRefusal
import net.prototux.aare.cert.CertificateDownload
import net.prototux.aare.service.ProjectionService.Companion.ACTION_DOWNLOAD_CERT
import net.prototux.aare.service.ProjectionService.Companion.ACTION_STOP
import net.prototux.aare.service.ProjectionService.Companion.CERT_DOWNLOAD_NOTIFICATION_ID
import net.prototux.aare.service.ProjectionService.Companion.CHANNEL
import net.prototux.aare.service.ProjectionService.Companion.NOTIFICATION_ID
import net.prototux.aare.service.ProjectionService.Companion.TAG
import net.prototux.aare.service.ProjectionService.Companion._state
import net.prototux.aare.ui.MainActivity

internal fun ProjectionService.goForeground(mediaProjection: Boolean = projection != null) {
    var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
    if (mediaProjection) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
    fun start(t: Int) {
        // Service types arrived in Android 10.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTIFICATION_ID, notification(_state.value.status), t)
        else startForeground(NOTIFICATION_ID, notification(_state.value.status))
    }
    // Car apps listen through the phone's mic (voice search) with the screen off: since
    // Android 11 that needs the microphone type, which Android 14 refuses when we were
    // started from the background (USB, Bluetooth); then run without it.
    val mic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    // Navigation apps read location with the screen off the same way: they are bound with
    // BIND_INCLUDE_CAPABILITIES, so they only get location while locked if this service has the
    // location type (Android Auto's host has it). Without it their location requests go inactive
    // once the phone locks: the map stops following the car, or stays black when the app was
    // never opened on the phone. Needs AARE's own location permission (already used for car GPS).
    val location = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    val micType = if (mic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
    val locationType = if (location) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
    // Android 14 refuses either extra type when we were started from the background: try with
    // both, then each, then neither.
    val attempts = listOf(types or micType or locationType, types or micType, types or locationType, types).distinct()
    runCatching {
        var last: Throwable? = null
        for (t in attempts) {
            val ok = runCatching { start(t) }.onFailure { last = it }.isSuccess
            if (ok) {
                if (location && t and locationType == 0) Log.i(TAG, "no location foreground type: ${last?.message}")
                if (mic && t and micType == 0) Log.i(TAG, "no microphone foreground type: ${last?.message}")
                // into the kept log when it changes (System I-134, 26.11.2026: Google heard nothing through the tablet's
                // microphone in the centre console - without this type Android hands Mate's recordings silence while the
                // tablet's screen is off, the recognizer's on Mate's behalf too)
                val held = mic && t and micType != 0
                if (held != micHeld) {
                    micHeld = held
                    // System I-182 (log 06.12.2026, right after an update): started in the background Android refuses the
                    // location and microphone types until Mate is in front - the car's connection asks again a few seconds
                    // later; a plain line then, not an error
                    val behind = last?.message?.contains("eligible state") == true
                    if (held) log("foreground: the microphone may be used with the screen off")
                    else if (behind) net.prototux.aare.DiagLog.add("foreground: microphone and location wait until Mate is in front " +
                        "(started in the background, e.g. after an update) - asked again when the car connects", net.prototux.aare.DiagLog.Level.INFO)
                    else log("foreground: no microphone with the screen off (Android refused it: ${last?.message ?: "no permission"}) - recordings get silence")
                }
                return@runCatching
            }
        }
        throw last ?: IllegalStateException("startForeground failed")
    }
        .onFailure { Log.w(TAG, "startForeground", it); log("can't run in the foreground: ${it.message}") }
}

internal fun ProjectionService.createChannel() {
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel_connection), NotificationManager.IMPORTANCE_LOW))
}

internal fun ProjectionService.notification(text: String): Notification {
    // Screen-capture consent only lives as long as the service: say why it stays without a car.
    val shown = if (session == null && projection != null) getString(R.string.notif_keeping_consent_suffix, text) else text
    val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val stop = PendingIntent.getService(this, 1, Intent(this, ProjectionService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
    return Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(getString(R.string.app_name))
        .setContentText(shown)
        .setStyle(Notification.BigTextStyle().bigText(shown))
        .setContentIntent(open)
        .setOngoing(true)
        .addAction(Notification.Action.Builder(null, getString(R.string.notif_action_stop), stop).build())
        .build()
}

/**
 * Asks the user to trust a head unit certificate the phone refused; they reconnect after.
 * Open-source and Google's desktop head units ship certificates whose private keys are
 * public: once trusted, anyone holding that key can pose as that head unit (notif_trust_warning).
 */
internal fun ProjectionService.notifyUntrusted(refusal: PinRefusal) {
    val trust = PendingIntent.getBroadcast(this, TrustReceiver.NOTIFICATION_ID,
        Intent(this, TrustReceiver::class.java)
            .putExtra(TrustReceiver.EXTRA_PEER_KEY, refusal.peerKey)
            .putExtra(TrustReceiver.EXTRA_SHA256, refusal.fingerprint),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val text = getString(R.string.notif_untrusted_message, refusal.fingerprint.take(16), getString(R.string.notif_trust_warning))
    getSystemService(NotificationManager::class.java).notify(TrustReceiver.NOTIFICATION_ID, Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(if (refusal.changed) getString(R.string.notif_cert_changed_title) else getString(R.string.notif_new_head_unit_title))
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setAutoCancel(true)
        .addAction(Notification.Action.Builder(null, getString(R.string.notif_action_trust), trust).build())
        .build())
}

internal fun ProjectionService.updateNotification(text: String) {
    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
}

/**
 * The certificate-download prompt and its progress/result. [retry] adds a Download action, for
 * the first offer and after a failed attempt; the progress and success notices are plain.
 */
internal fun ProjectionService.certNotice(title: String, text: String, retry: Boolean) {
    val builder = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setAutoCancel(!retry)
    if (retry) {
        val download = PendingIntent.getService(this, CERT_DOWNLOAD_NOTIFICATION_ID,
            Intent(this, ProjectionService::class.java).setAction(ACTION_DOWNLOAD_CERT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        builder.addAction(Notification.Action.Builder(null, getString(R.string.notif_action_download_cert), download).build())
    }
    getSystemService(NotificationManager::class.java).notify(CERT_DOWNLOAD_NOTIFICATION_ID, builder.build())
}

/**
 * Fetches Android Auto's certificate (the Advanced > Download certificate action, from a
 * notification), adds it to the store and offers it on the next connection, so the user can
 * just reconnect. Runs off the main thread; the notification tracks progress and the result.
 */
internal fun ProjectionService.downloadCertificate(fetch: () -> CertificateDownload.Downloaded = CertificateDownload::fetch) {
    // one at a time: two would delete each other's files in the store
    if (certDownloading) return
    certDownloading = true
    certNotice(getString(R.string.app_name), getString(R.string.notif_cert_download_progress), retry = false)
    Thread {
        val result = runCatching {
            certs.importDownloaded(fetch())
        }
        main.post {
            certDownloading = false
            if (destroyed) return@post
            // nothing else to wait for: the service goes, as after any other end
            scheduleIdleStop()
            result.onSuccess { entry ->
                // Offer the downloaded certificate first on the next connection.
                settings.certificateIndex = certs.entries().indexOfFirst { it.key == entry.key }.coerceAtLeast(0)
                certDownloadPrompted = false
                val address = lastWirelessAddress
                if (lastSessionWireless && address != null && session == null) {
                    // Wireless can reconnect itself over the still-bonded Bluetooth link.
                    certNotice(getString(R.string.notif_cert_download_ready_title),
                        getString(R.string.notif_cert_download_reconnecting), retry = false)
                    log("downloaded Android Auto's certificate \"${entry.name}\"; reconnecting wirelessly")
                    connectWireless(address)
                } else {
                    // USB (and anything else): the user reconnects, which re-triggers the flow.
                    certNotice(getString(R.string.notif_cert_download_ready_title),
                        getString(R.string.notif_cert_download_ready_message), retry = false)
                    log("downloaded Android Auto's certificate \"${entry.name}\"; reconnect to use it")
                }
            }.onFailure { e ->
                certNotice(getString(R.string.notif_cert_download_title),
                    getString(R.string.notif_cert_download_failed, e.message ?: e.toString()), retry = true)
                log("certificate download failed: ${e.message}")
            }
        }
    }.start()
}
