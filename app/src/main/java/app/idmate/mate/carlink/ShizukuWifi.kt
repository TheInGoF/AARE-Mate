// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

import android.content.Context
import android.net.wifi.WifiManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import app.idmate.mate.debug.DiagAapLog
import net.prototux.aare.DiagLog
import net.prototux.aare.aap.wireless.JoinResult
import net.prototux.aare.aap.wireless.WifiCredentials
import net.prototux.aare.aap.wireless.WifiSecurity
import net.prototux.aare.audio.CaptureMethods
import net.prototux.aare.transport.wireless.HeadUnitNetwork

/**
 * System L-132 (03.12.2026: "ich brauche den Hotspot, damit sich Shizuku die ADB-Rechte holen kann. Und im Hotspot habe
 * ich kein Internet. Also müsste irgendwie was geschaffen werden, dass ich trotz Hotspot weiter surfen kann ... ohne
 * ROM-Anpassungen"): the car's Wi-Fi for Shizuku's start only. Wireless debugging needs a Wi-Fi, any, for the minute of
 * the start; Shizuku then runs until the tablet restarts. So Mate joins the car's Wi-Fi itself - with the name and
 * password the car hands over the cable - as a network of Mate's own: Android never sends another app's internet over
 * such a network, they all stay on mobile data. Once Shizuku runs (or the try is over) Mate lets the network go.
 * The car's Wi-Fi need not be a saved network of the tablet for this - it is better not one (settings: forget it).
 */
object ShizukuWifi {
    /** How long joining may take (Android asks once whether Mate may connect to this network), and the start after it. */
    private const val JOIN_MS = 45_000L
    private const val START_MS = 60_000L
    private val busy = AtomicBoolean(false)

    /**
     * Why the car's Wi-Fi is not joined for Shizuku now, null when it is to be: Shizuku must be missing and startable
     * by Mate, the tablet's Wi-Fi switched on and not on a network already (that one serves, SelfAdb.watchWifi).
     */
    fun whyNot(running: Boolean, installed: Boolean, paired: Boolean, usable: Boolean, wifiOn: Boolean, onWifi: Boolean): String? = when {
        running -> "Shizuku runs"
        !installed -> "Shizuku not installed"
        !paired -> "Mate not paired with wireless debugging"
        !usable -> "the car's Wi-Fi has a kind of lock Mate cannot join"
        !wifiOn -> "the tablet's Wi-Fi is switched off - switch it on once (it need not join anything)"
        onWifi -> "the tablet is on a Wi-Fi already - Shizuku is started over that"
        else -> null
    }

    /** The car named its Wi-Fi over the cable: joined for Shizuku's start when that is needed. Returns at once. */
    fun offer(context: Context, credentials: WifiCredentials) {
        val app = context.applicationContext
        val why = runCatching {
            val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            val onWifi = cm?.allNetworks.orEmpty().any { cm?.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true }
            whyNot(CaptureMethods.shizukuAvailable(), CaptureMethods.shizukuInstalled(app), SelfAdb.paired(app),
                credentials.security != WifiSecurity.UNSUPPORTED, app.getSystemService(WifiManager::class.java)?.isWifiEnabled == true, onWifi)
        }.getOrElse { "could not be checked (${it.javaClass.simpleName})" }
        if (why != null) {
            if (why != "Shizuku runs") DiagLog.add("shizuku by Mate (the car's Wi-Fi): not joined - $why", area = "CONN")
            return
        }
        if (!busy.compareAndSet(false, true)) return
        Thread({
            val net = HeadUnitNetwork(app, DiagAapLog, JOIN_MS, matchBssid = false)
            try {
                DiagLog.add("shizuku by Mate (the car's Wi-Fi): joining it as Mate's own network, for the start only - the other apps stay on mobile data", area = "CONN")
                when (val joined = net.join(credentials)) {
                    is JoinResult.Failed -> DiagLog.add("shizuku by Mate (the car's Wi-Fi): not joined - ${joined.message}", area = "CONN")
                    is JoinResult.Joined -> {
                        val done = CountDownLatch(1)
                        SelfAdb.ensureShizuku(app, "the car's Wi-Fi") { done.countDown() }
                        done.await(START_MS, TimeUnit.MILLISECONDS)
                        DiagLog.add("shizuku by Mate (the car's Wi-Fi): " + (if (CaptureMethods.shizukuAvailable()) "Shizuku runs" else "Shizuku not started") + " - the car's Wi-Fi let go", area = "CONN")
                    }
                }
            } catch (t: Throwable) {
                DiagLog.add("shizuku by Mate (the car's Wi-Fi): failed - ${t.javaClass.simpleName}: ${t.message}", area = "CONN")
            } finally {
                runCatching { net.release() }
                busy.set(false)
            }
        }, "shizuku-wifi").apply { isDaemon = true }.start()
    }
}
