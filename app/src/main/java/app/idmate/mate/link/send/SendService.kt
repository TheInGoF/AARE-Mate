// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import app.idmate.mate.link.VehicleHub
import net.prototux.aare.BuildConfig
import net.prototux.aare.DiagLog
import net.prototux.aare.R

/**
 * System L-157: Mate passes the car's values on to IDmate, always and not only in a session with the car - so a service of its
 * own. The values come over Bluetooth from the stick (or from the car through Android Auto), [RowCapture] picks the rows,
 * [SendQueue] keeps them sealed, [SendLoop] sends them over TLS.
 */
class SendService : Service() {
    private val hands = HandlerThread("mate-send-rows").apply { start() }
    private lateinit var main: Handler
    private lateinit var queue: SendQueue
    private val capture = RowCapture()
    private var loop: SendLoop? = null
    private var source: SendSource? = null
    private var lastTs = 0L
    private var fullSaid = false
    private val look = Runnable { take() }
    private val changed = Runnable { main.removeCallbacks(look); main.postDelayed(look, TOGETHER_MS) }
    private val silent = object : Runnable {
        override fun run() {
            if (lastTs > 0 && System.currentTimeMillis() / 1000 - lastTs > RowCapture.GONE_S) { lastTs = 0; capture.end()?.let(::keep) }
            main.postDelayed(this, 30_000)
        }
    }
    private val net = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { loop?.again() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        main = Handler(hands.looper)
        queue = SendQueue(this, SendConfig.queueKey(this))
        val hub = VehicleHub.get(this)
        source = SendSource(hub.telemetry, { SendConfig.odoGap(this) }, { SendConfig.odoGap(this, it) })
        foreground()
        hub.listen(changed)
        hub.sending(true)
        main.post(silent)
        runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(net) }
        running = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        foreground()
        if (loop != null && SendConfig.on(this) && intent?.getBooleanExtra(RENEW, false) != true) return START_STICKY
        val config = if (SendConfig.on(this)) SendConfig.load(this) else null
        loop?.stop()
        loop = null
        if (config == null) { stopSelf(); return START_NOT_STICKY }
        loop = SendLoop(queue, config.user, config.key, BuildConfig.VERSION_NAME,
            connect = { MqttLink(config, "mate-${config.user}") }, log = { DiagLog.add("to IDmate: $it", area = "SEND") })
            .also { Thread(it::run, "mate-send").apply { isDaemon = true }.start() }
        return START_STICKY
    }

    override fun onDestroy() {
        running = null
        loop?.stop()
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(net) }
        VehicleHub.get(this).apply { unlisten(changed); sending(false) }
        main.removeCallbacksAndMessages(null)
        // what is still on its way into the queue goes first, then the file is closed
        main.post { runCatching { queue.close() }; hands.quitSafely() }
        super.onDestroy()
    }

    /** Status and position of one second come as two telegrams: looked at together. */
    private fun take() {
        val now = source?.now(System.currentTimeMillis(), SendConfig.optional(this)) ?: return
        lastTs = System.currentTimeMillis() / 1000
        capture.feed(now)?.let(::keep)
    }

    private fun keep(row: SendRow) {
        val kept = runCatching { queue.add(StickTelegram.plain(row)) }
            .onFailure { DiagLog.add("to IDmate: a row was not kept: ${it.javaClass.simpleName}", area = "SEND") }.getOrDefault(true)
        if (!kept && !fullSaid) DiagLog.add("to IDmate: ${SendQueue.MAX} rows wait, no room for more", area = "SEND")
        fullSaid = !kept
        loop?.wake()
    }

    private fun foreground() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.send_title), NotificationManager.IMPORTANCE_MIN))
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE) }
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.dash_ic_app).setContentTitle(getString(R.string.send_notice))
            .setContentIntent(open).setOngoing(true).build()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(ID, n)
        }.onFailure { DiagLog.add("to IDmate: not in the foreground: ${it.javaClass.simpleName}", area = "SEND"); stopSelf() }
    }

    /** What the page shows. */
    class Status(val state: String, val waiting: Int, val sent: Long, val lastAt: Long)

    companion object {
        private const val CHANNEL = "telemetry_send"
        private const val ID = 4711
        private const val RENEW = "renew"
        private const val TOGETHER_MS = 250L
        @Volatile private var running: SendService? = null

        fun status(): Status? = running?.let { s -> s.loop?.let { Status(it.state.name, s.queue.size(), it.sent, it.lastAt) } }

        /** Starts, renews or ends the sending as the settings say. Refused by Android from the background: the next start does it. */
        fun apply(c: Context, renew: Boolean = false) {
            val i = Intent(c, SendService::class.java).putExtra(RENEW, renew)
            if (!SendConfig.on(c)) { c.stopService(i); return }
            runCatching { c.startForegroundService(i) }
                .onFailure { DiagLog.add("to IDmate: not started: ${it.javaClass.simpleName}", area = "SEND") }
        }

        /** The connection taken away for good: account, keys and the rows still waiting. */
        fun forget(c: Context) {
            SendConfig.forget(c)
            val s = running
            if (s != null) s.queue.clear() else c.deleteDatabase(SendQueue.FILE)
            apply(c)
        }

        /** Connection, certificate and account tried at once, without sending a value. The name of a [SendLoop.State]; not on the main thread. */
        fun test(c: Context): String {
            val config = SendConfig.load(c) ?: return SendLoop.State.OFF.name
            return try {
                MqttLink(config, "mate-${config.user}-test").close()
                SendLoop.State.SENDING.name
            } catch (e: Exception) {
                SendLoop.reason(e).name
            }
        }
    }
}

/** After a start of the tablet and after an update of Mate the sending goes on by itself. */
class SendStart : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) SendService.apply(context)
    }
}
