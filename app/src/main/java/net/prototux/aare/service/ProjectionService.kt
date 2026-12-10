// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.IntentCompat
import app.idmate.mate.carlink.QuietWithoutCar
import app.idmate.mate.carlink.UsbReattach
import app.idmate.mate.debug.BatteryWatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import net.prototux.aare.DiagLog
import net.prototux.aare.PinnedHeadUnits
import net.prototux.aare.R
import net.prototux.aare.Settings
import net.prototux.aare.aap.PinRefusal
import net.prototux.aare.aap.Transport
import net.prototux.aare.car.CarSession
import net.prototux.aare.car.start
import net.prototux.aare.car.DrivingMode
import net.prototux.aare.cert.CertificateStore
import net.prototux.aare.media.MediaHub
import net.prototux.aare.transport.LocalSocketTransport
import net.prototux.aare.transport.TcpServer

/**
 * Keeps the car connection alive: owns at most one [CarSession], the transports that can start
 * one (USB accessory, developer TCP server, wireless) and the audio-capture consent.
 */
class ProjectionService : Service() {

    data class State(
        val running: Boolean = false,
        val connected: Boolean = false,
        val status: String = "Not connected",
        val headUnit: String = "",
        val video: String = "",
        val transport: String = "",
        val certificate: String = "",
        val audioCapture: Boolean = false,
        val lastError: String? = null,
        /** The last head unit certificate refused as not trusted yet (new or changed), for the Trust button. */
        val pendingTrust: PinRefusal? = null,
    )

    internal val main = Handler(Looper.getMainLooper())
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal lateinit var settings: Settings
    internal lateinit var certs: CertificateStore
    internal lateinit var media: MediaHub
    internal var session: CarSession? = null
    private var tcpServer: TcpServer? = null
    private var tcpServerLan = false
    private var tcpServerLocalhost = false
    /** The running session came in over the head unit server's LAN listener, which turns off after it. */
    private var lanSession = false
    internal var projection: MediaProjection? = null
    /**
     * The notification's two taps, asked of the system once: [notification] is built at every change of the status, and
     * asking took up to 0.7 s on the screen's thread when a car went (System I-195, log 08.12.2026).
     */
    internal val notificationOpen: PendingIntent by lazy {
        PendingIntent.getActivity(this, 0, Intent(this, net.prototux.aare.ui.MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    }
    internal val notificationStop: PendingIntent by lazy {
        PendingIntent.getService(this, 1, Intent(this, ProjectionService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
    }
    internal var usbAccessory: UsbAccessory? = null
    internal var usbRetries = 0
    /** Waiting for the head unit of a dropped USB link to come back ([awaitUsbHeadUnit]). */
    internal var usbWait: Runnable? = null
    /** The accessory whose USB permission dialog is showing; keeps the service alive until answered. */
    internal var usbPermissionPending: UsbAccessory? = null
    internal var usbPermissionReceiver: BroadcastReceiver? = null
    /** When the running session started, so a link that worked for a while gets a fresh retry budget. */
    private var sessionStart = 0L
    internal var wakeLock: PowerManager.WakeLock? = null
    /** Wi-Fi without its power saving while connected: a wireless session's sound came in bursts with the screen off. */
    internal var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    internal var screenWatch: android.content.BroadcastReceiver? = null
    internal var wirelessJob: Job? = null
    /** onDestroy ran: a session closing late must not touch this instance any more. */
    internal var destroyed = false
    /** The download prompt is shown at most once per service lifetime, until a Google cert arrives. */
    internal var certDownloadPrompted = false
    /** A certificate download is under way: the service waits for it (I-190: stopped meanwhile, its notice stayed at "downloading"). */
    internal var certDownloading = false
    /** The last session's transport and wireless address, so a certificate download can reconnect wireless (not USB). */
    internal var lastSessionWireless = false
    internal var lastWirelessAddress: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        certs = CertificateStore(this)
        media = MediaHub(this, scope)
        // No session runs yet: undo a Do Not Disturb left on by a drive that crashed, now rather than at the next drive.
        DrivingMode.recover(this)
        createChannel()
        _state.update { it.copy(running = true, status = getString(R.string.notif_status_not_connected)) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        when (intent?.action) {
            ACTION_USB -> IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)?.let { openUsb(it) }
            ACTION_WIRELESS -> intent.getStringExtra(EXTRA_DEVICE)?.let { connectWireless(it) }
            ACTION_PROBE_WIRELESS -> probeConnectedWireless()
            ACTION_AUDIO_CONSENT -> acceptAudioConsent(intent)
            ACTION_DOWNLOAD_CERT -> downloadCertificate()
            ACTION_STOP -> { stopEverything(); return START_NOT_STICKY }
        }
        applyListeners()
        // Nothing to do: go away (USB attach and the Bluetooth receiver start us again when needed).
        main.postDelayed({ if (idle()) stopEverything() }, 3_000)
        return START_STICKY
    }

    override fun onDestroy() {
        destroyed = true
        // Pending retries and idle checks would run on a dead instance.
        main.removeCallbacksAndMessages(null)
        wirelessJob?.cancel()
        usbPermissionReceiver?.let { runCatching { unregisterReceiver(it) } }
        usbPermissionReceiver = null
        usbPermissionPending = null
        // The session closes up to a second later; forget it first so its onEnded is ignored.
        val s = session
        session = null
        s?.stop()
        // Sessions borrow this hub (ownsMedia = false): only the service can release its browser and listeners.
        media.release()
        net.prototux.aare.mirror.PhoneMirror.release()
        // onEnded is ignored from here on: a LAN session must not leave the network listener on.
        if (lanSession) { lanSession = false; settings.headUnitServerLan = false }
        tcpServer?.stop()
        projection?.stop()
        // the session's onEnded is ignored from here on: release the locks and watchers it would have released
        releaseWakeLock()
        // I-190: and what the car going away does - stopped mid-drive, the tablet goes quiet as without the car (I-157)
        // and the battery's level is noted for the time away (I-135)
        if (s != null) { BatteryWatch.carGone(this); QuietWithoutCar.carGone(this) }
        scope.cancel()
        _state.value = State()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ transports

    /** Starts or stops the head unit server according to the settings. */
    private fun applyListeners() {
        val lan = settings.headUnitServer && settings.headUnitServerLan
        val localhost = settings.headUnitServer && settings.headUnitServerLocalhost
        // A scope option changed (or LAN switched itself off after a session): listen again with it.
        if (tcpServer != null && (tcpServerLan != lan || tcpServerLocalhost != localhost)) { tcpServer?.stop(); tcpServer = null }
        if (settings.headUnitServer && tcpServer == null) {
            tcpServerLan = lan
            tcpServerLocalhost = localhost
            tcpServer = runCatching {
                // Unless the user keeps network mode on, a LAN session clears the stored LAN option right away,
                // so a service killed mid-session does not come back listening on the network.
                TcpServer(lan = lan, localhost = localhost) { t ->
                    main.post {
                        // Accepted while onDestroy ran: a session here would hold a wake lock nothing releases.
                        if (destroyed) { t.close(); return@post }
                        if (session == null) {
                            lanSession = lan && t !is LocalSocketTransport && settings.headUnitServerLanOnce
                            if (lanSession) settings.headUnitServerLan = false
                        }
                        startSession(t, wireless = true, peerKey = "tcp", trustOnFirstUse = false, mirror = settings.headUnitServerMirror)
                    }
                }.also { it.start() }
            }.onFailure { log("can't listen for the head unit server: ${it.message}") }.getOrNull()
            if (tcpServer != null) log("head unit server listening on @${TcpServer.LOCAL_NAME} (adb)" +
                (if (lan) " and TCP ${TcpServer.PORT} (LAN)" else if (localhost) " and TCP ${TcpServer.PORT} (localhost)" else ""))
        } else if (!settings.headUnitServer && tcpServer != null) {
            tcpServer?.stop(); tcpServer = null
        }
    }

    internal fun scheduleIdleStop() {
        main.postDelayed({ if (idle()) stopEverything() }, 3_000)
    }

    /**
     * [trustOnFirstUse] only for wireless, where the head unit was bonded over Bluetooth by the user:
     * USB and developer server head units need a Trust tap for each new certificate.
     * [mirror]: whether the car may be offered the phone screen (the developer TCP server only if opted in).
     */
    internal fun startSession(transport: Transport, wireless: Boolean, peerKey: String, trustOnFirstUse: Boolean, mirror: Boolean = true) {
        if (destroyed) { transport.close(); return }
        if (session != null) {
            log("already connected; refusing ${transport.name}")
            transport.close()
            return
        }
        lastSessionWireless = wireless
        val cert = certs.pick(settings.certificateIndex)
        log("connecting ${transport.name} with certificate \"${cert.key}\"")
        acquireWakeLock(wireless)
        // what the battery lost while the car was away (System I-135)
        BatteryWatch.carBack(this)
        // System I-157: the tablet's sound goes to the car again
        QuietWithoutCar.carBack(this)
        sessionStart = SystemClock.elapsedRealtime()
        val s = CarSession(this, transport, cert.identity, settings, media, { projection }, wireless, peerKey, trustOnFirstUse, sessionListener, mirror)
        session = s
        // started from the background (USB), Android refuses the microphone type; once Mate's car screen is up Mate counts as
        // in front, and asking again may get it (System I-134)
        if (micHeld != true) main.postDelayed({ if (session === s && micHeld != true) goForeground() }, MIC_AGAIN_MS)
        _state.update { it.copy(connected = true, transport = transport.name, certificate = cert.name, lastError = null, pendingTrust = null) }
        s.start()
    }

    private val sessionListener = object : CarSession.Listener {
        override fun onStatus(session: CarSession, status: String) {
            log(status)
            _state.update { it.copy(status = status, headUnit = session.headUnitName, video = session.videoDescription) }
            updateNotification(status)
        }

        override fun onEnded(session: CarSession, reason: String, failed: Boolean, certificateRejected: Boolean, pinRefusal: PinRefusal?) {
            if (destroyed || this@ProjectionService.session !== session) return
            this@ProjectionService.session = null
            releaseWakeLock()
            BatteryWatch.carGone(this@ProjectionService)
            // System I-157: without the car the tablet stays silent (a player held for a call would start again on its speaker)
            QuietWithoutCar.carGone(this@ProjectionService)
            if (lanSession && pinRefusal != null && tcpServerLan) {
                // Refused at the handshake, before any car screen: keep listening so it can reconnect after Trust.
                lanSession = false
                settings.headUnitServerLan = true
            } else if (lanSession) {
                // Listening on the network is for one session at a time: switch it off again.
                lanSession = false
                settings.headUnitServerLan = false
                log("head unit server: LAN access switched off after the session")
                applyListeners()
            }
            // A changed certificate gets the same Trust prompt as a new head unit, saying it changed.
            val why = when {
                pinRefusal == null -> reason
                pinRefusal.changed -> getString(R.string.notif_cert_changed_message)
                else -> getString(R.string.notif_cert_untrusted_message)
            }
            pinRefusal?.let { notifyUntrusted(it) }
            if (certificateRejected) {
                // Offer the next certificate next time: strict head units only accept Google-issued ones.
                settings.certificateIndex = settings.certificateIndex + 1
                log("head unit rejected the certificate; next connection offers \"${certs.pick(settings.certificateIndex).key}\"")
                // Strict head units accept only a Google-issued certificate. If we don't have one yet,
                // offer to fetch it, so the user needn't open Advanced before connecting.
                if (!certs.hasGoogleCertificate() && !certDownloadPrompted) {
                    certDownloadPrompted = true
                    certNotice(getString(R.string.notif_cert_download_title), getString(R.string.notif_cert_download_message), retry = true)
                }
            }
            pinRefusal?.let { log("head unit ${it.peerKey} showed certificate SHA-256 ${it.fingerprint}") }
            // System I-197: the link lost with the car in P is the car switched off, a plain line
            app.idmate.mate.debug.LinkEnd.told("disconnected: $why", SystemClock.elapsedRealtime()).let { (text, level) -> DiagLog.add(text, level) }
            _state.update { it.copy(connected = false, status = getString(R.string.notif_status_not_connected), video = "", lastError = when {
                pinRefusal != null -> why
                failed -> getString(R.string.error_connection_lost)
                else -> null
            }, pendingTrust = pinRefusal) }
            updateNotification(getString(R.string.notif_status_not_connected))
            // A USB link that dropped while still plugged in usually comes back: retry a few times.
            // Not a refused certificate: it would be refused again until the user trusts it.
            // The budget counts drops in a row, not per plug-in: a head unit that drops each link at once is not retried forever.
            if (SystemClock.elapsedRealtime() - sessionStart > USB_RETRY_RESET_MS) usbRetries = 0
            val acc = usbAccessory
            // the cable pulled: what looks like the head unit coming back is the old accessory for a moment, and the try on it
            // ends with "no version request" (18.11.2026, log 20:29-20:31) - wireless then, not another wait on USB
            // only with the accessory gone by now: a link dropped with the cable in ends the same way and is retried on USB (I-038)
            val cableOut = runCatching { getSystemService(UsbManager::class.java).accessoryList.isNullOrEmpty() }.getOrDefault(false)
            if (acc != null && settings.wireless && "no version request" in reason && cableOut) {
                usbAccessory = null
                usbRetries = 0
                log("USB: no answer on the cable - going wireless")
                main.postDelayed({ if (this@ProjectionService.session == null) probeConnectedWireless() }, 1_000)
            } else if (acc != null && pinRefusal == null && usbRetries++ < 3) {
                awaitUsbHeadUnit(UsbReattach.id(acc))
            } else {
                usbAccessory = null
                usbRetries = 0
                // no USB retry left: wireless, where the car offers it (probeConnectedWireless stops the service otherwise)
                if (settings.wireless && pinRefusal == null) main.postDelayed({ if (this@ProjectionService.session == null) probeConnectedWireless() }, WIRELESS_AFTER_UNPLUG_MS)
                else main.postDelayed({ if (idle()) stopEverything() }, 3_000)
            }
        }
    }

    // ------------------------------------------------------------------ audio capture consent

    private fun acceptAudioConsent(intent: Intent) {
        val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java) ?: return
        // The service must be a media-projection foreground service before taking the token.
        goForeground(mediaProjection = true)
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projection?.stop()
        projection = runCatching { mpm.getMediaProjection(code, data) }.onFailure { log("audio capture: ${it.message}") }.getOrNull()
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                projection = null
                net.prototux.aare.mirror.PhoneMirror.release()
                _state.update { it.copy(audioCapture = false) }
                if (destroyed) return
                updateNotification(_state.value.status)
                // The consent was what kept an unconnected service alive.
                main.postDelayed({ if (idle()) stopEverything() }, 3_000)
            }
        }, main)
        _state.update { it.copy(audioCapture = projection != null) }
        log(if (projection != null) "car audio enabled" else "car audio not enabled")
        updateNotification(_state.value.status)
    }

    // ------------------------------------------------------------------ foreground, notification

    /** Whether the service runs with the microphone type (null: not known yet). */
    internal var micHeld: Boolean? = null

    internal var callWatch: android.content.BroadcastReceiver? = null
    internal var modeWatch: Any? = null

    /** Nothing to keep the service for. A held screen-capture consent counts: it can't be given again silently. */
    internal fun idle() = session == null && usbPermissionPending == null && usbWait == null && tcpServer == null && wirelessJob?.isActive != true && projection == null &&
        !certDownloading

    private fun stopEverything() {
        // No USB reconnect after this: the session's onEnded may come after the stop.
        usbWait?.let(main::removeCallbacks); usbWait = null
        usbAccessory = null
        usbRetries = 0
        session?.stop()
        tcpServer?.stop(); tcpServer = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    internal fun log(line: String) = DiagLog.add(line)

    companion object {
        /** After the cable is pulled: this long a look for the USB head unit coming back, then wireless (18.11.2026). */
        internal const val WIRELESS_AFTER_UNPLUG_MS = 3_000L
        /** After the car screen is up: the microphone type asked for once more. */
        private const val MIC_AGAIN_MS = 8_000L
        internal const val TAG = "AareService"
        internal const val CHANNEL = "connection"
        internal const val NOTIFICATION_ID = 1
        // 2 = wireless re-connect, 3 = trust prompt (TrustReceiver); 4 = certificate download prompt.
        internal const val CERT_DOWNLOAD_NOTIFICATION_ID = 4
        /** A USB session that lasted this long had recovered: its drop starts a new retry budget. */
        private const val USB_RETRY_RESET_MS = 60_000L
        /** Wireless attempts after a car that wasn't ready yet, waiting this much longer each time. */
        internal const val WIRELESS_RETRIES = 2
        internal const val WIRELESS_RETRY_DELAY_MS = 10_000L
        const val ACTION_USB = "net.prototux.aare.USB"
        const val ACTION_USB_PERMISSION = "net.prototux.aare.USB_PERMISSION"
        const val ACTION_IDLE = "net.prototux.aare.IDLE"
        const val ACTION_STOP = "net.prototux.aare.STOP"
        const val ACTION_DOWNLOAD_CERT = "net.prototux.aare.DOWNLOAD_CERT"
        const val ACTION_WIRELESS = "net.prototux.aare.WIRELESS"
        const val ACTION_PROBE_WIRELESS = "net.prototux.aare.PROBE_WIRELESS"
        const val EXTRA_DEVICE = "device"
        const val ACTION_AUDIO_CONSENT = "net.prototux.aare.AUDIO_CONSENT"
        const val EXTRA_RESULT_CODE = "code"
        const val EXTRA_RESULT_DATA = "data"

        internal val _state = MutableStateFlow(State())
        val state: StateFlow<State> = _state

        /**
         * Trusts a refused head unit certificate, from the notification's Trust action or the app's
         * Trust button; the next connection to that head unit goes through.
         */
        fun trust(context: Context, peerKey: String, sha256: String) {
            PinnedHeadUnits(context).add(peerKey, sha256)
            context.getSystemService(NotificationManager::class.java).cancel(TrustReceiver.NOTIFICATION_ID)
            _state.update { s -> s.copy(pendingTrust = null, lastError = s.lastError.takeIf { s.pendingTrust == null }) }
        }

        /** Accessory strings head units use for Android Auto (res/xml/accessory_filter.xml). */
        private fun isAndroidAuto(a: UsbAccessory) =
            a.manufacturer == "Android" && (a.model == "Android Auto" || a.model == "Android Open Automotive Protocol")

        /**
         * Opening the app: an Android Auto accessory may already be attached without the USB
         * permission (Samsung). Hand it to the service, which asks for the permission and connects.
         */
        fun probeUsb(context: Context) {
            if (_state.value.connected) return
            val usb = context.getSystemService(UsbManager::class.java) ?: return
            val accessory = runCatching { usb.accessoryList }.getOrNull()?.firstOrNull(::isAndroidAuto) ?: return
            startUsb(context, accessory)
        }

        fun startUsb(context: Context, accessory: UsbAccessory) {
            context.startForegroundService(Intent(context, ProjectionService::class.java).setAction(ACTION_USB)
                .putExtra(UsbManager.EXTRA_ACCESSORY, accessory))
        }

        /** (Re)applies the listening settings: starts the service if something should listen. */
        fun startIdleIfEnabled(context: Context) {
            val s = Settings(context)
            if (s.headUnitServer || _state.value.running) {
                context.startForegroundService(Intent(context, ProjectionService::class.java).setAction(ACTION_IDLE))
            }
        }

        /** Try to connect to a car already on Bluetooth (#56): opening AARE, or enabling wireless. */
        fun probeWireless(context: Context) {
            if (!Settings(context).wireless) return
            context.startForegroundService(Intent(context, ProjectionService::class.java).setAction(ACTION_PROBE_WIRELESS))
        }

        /**
         * A wireless head unit appeared. Starting a foreground service from the background can be
         * refused; then a notification lets the driver start it with one tap.
         */
        fun startWireless(context: Context, address: String) {
            val intent = Intent(context, ProjectionService::class.java).setAction(ACTION_WIRELESS).putExtra(EXTRA_DEVICE, address)
            try {
                context.startForegroundService(intent)
            } catch (e: Exception) {
                Log.w(TAG, "can't start from background, asking the user", e)
                DiagLog.add("wireless: Android didn't let AARE start in the background; tap the notification to connect")
                val nm = context.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.notif_channel_connection), NotificationManager.IMPORTANCE_LOW))
                val pi = PendingIntent.getForegroundService(context, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                nm.notify(2, Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.notif_car_nearby_title)).setContentText(context.getString(R.string.notif_car_nearby_text)).setContentIntent(pi).setAutoCancel(true).build())
            }
        }

        fun giveAudioConsent(context: Context, resultCode: Int, data: Intent) {
            context.startForegroundService(Intent(context, ProjectionService::class.java).setAction(ACTION_AUDIO_CONSENT)
                .putExtra(EXTRA_RESULT_CODE, resultCode).putExtra(EXTRA_RESULT_DATA, data))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ProjectionService::class.java).setAction(ACTION_STOP))
        }
    }
}
