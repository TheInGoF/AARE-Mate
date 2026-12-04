// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import app.idmate.mate.core.ShizukuShell
import net.prototux.aare.DiagLog

/**
 * System I-158 (29.11.2026: "Oh mein Gott, ist das nervig, dass er sich immer noch mit diesem blöden WLAN vom Auto verbinden
 * möchte. Jedes Mal geht nichts mehr, weil er sich mit diesem WLAN verbindet und kein Internet hat. Das betrifft nicht die
 * Mate-App, das betrifft alle anderen Apps wie Claude, Podcasts …"): the car's Wi-Fi gone for good. Mate's own traffic
 * already goes over mobile data then (InternetWatch), the other apps do not. Two steps:
 * - every network suggestion of Mate taken back at once (the one of CarInternet was taken back by rebuilding it - a
 *   rebuilt one that differs in a detail removes nothing);
 * - while the car is connected and the tablet sits on a Wi-Fi without internet (no login page) for [AFTER_MS], that Wi-Fi
 *   is the car's: Mate makes Android forget it through Shizuku (the shell may, an app may not), so it never joins again -
 *   only when the driver switched that on ([Settings.forgetCarWifi]), as it removes a saved network from the tablet.
 * Only while the car's internet is not wanted (Settings.carInternet and wireless Android Auto off). No names in the log.
 *
 * System I-163 (04.12.2026: "Das Hotspot vom Fahrzeug hat sich trotz allen deiner Bemühungen immer noch reingefuscht ... Das
 * WLAN darf er nur einmal kurz anwählen, dann soll sich Shizuku verbinden und dann muss er sich das WLAN gleich wieder
 * rauslöschen"): the 45 s rule never ran where the car's Wi-Fi shows a login page or counts as "online" for Android, and
 * it was switched off until the driver found the switch. Now the car's Wi-Fi is known by the name the car hands over the
 * cable ([named]): joined while the car is connected, it is forgotten as soon as Shizuku runs - whatever Android says of
 * its internet - and the switch is on from the start. A Wi-Fi of another name is never touched once the car's is known.
 */
object CarWifiForget {
    private fun prefs(c: Context) = c.getSharedPreferences("car_wifi", Context.MODE_PRIVATE)
    private val waiting = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The car named its Wi-Fi over the cable: kept, to know that Wi-Fi when the tablet joins it. */
    fun named(context: Context, ssid: String) {
        if (ssid.isNotBlank() && known(context) != ssid) prefs(context).edit().putString("ssid", ssid).apply()
    }

    /** The name of the car's Wi-Fi, null while the car never named one. */
    fun known(context: Context): String? = prefs(context).getString("ssid", null)

    /** Whether the Wi-Fi the tablet is joined to is the car's; null when the car's or the joined one's name is not known. */
    @Suppress("DEPRECATION")
    fun joinedCar(context: Context): Boolean? {
        val car = known(context) ?: return null
        val ssid = context.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid?.trim('"')
            ?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" } ?: (if (ShizukuShell.ready()) currentSsid() else null) ?: return null
        return ssid == car
    }

    /**
     * Whether the Wi-Fi [joined] is forgotten now. The [car]'s Wi-Fi known by name: that one at once, no other ever. Not
     * known yet: a Wi-Fi that gave no internet for [AFTER_MS] while the car is connected ([dead]). Pure, for the tests.
     */
    fun forgetNow(car: String?, joined: String, dead: Boolean, lastedMs: Long): Boolean =
        if (car != null) joined == car else dead && lastedMs >= AFTER_MS

    /**
     * The tablet sits on a Wi-Fi while the car is connected: once Shizuku runs (Mate starts it over that very Wi-Fi, which
     * takes a moment) the car's is forgotten. Waits up to [WAIT_MS] while [alive]; [onCar] when the Wi-Fi is the car's.
     * Returns at once.
     */
    fun whenShizuku(context: Context, alive: () -> Boolean, onCar: () -> Unit) {
        if (!wanted(context) || !waiting.compareAndSet(false, true)) return
        Thread({
            try {
                val until = android.os.SystemClock.elapsedRealtime() + WAIT_MS
                var told = false
                while (alive() && android.os.SystemClock.elapsedRealtime() < until) {
                    if (!told && joinedCar(context) == true) { told = true; onCar() }
                    if (ShizukuShell.ready()) { forgetCurrent(context, dead = false, lastedMs = 0); break }
                    Thread.sleep(3_000)
                }
            } catch (_: Throwable) {
            } finally { waiting.set(false) }
        }, "car-wifi-forget").apply { isDaemon = true }.start()
    }

    /** Every suggestion of Mate taken back (an empty list: all of them). */
    fun withdrawAll(context: Context) {
        if (Build.VERSION.SDK_INT < 29) return
        val wm = context.getSystemService(WifiManager::class.java) ?: return
        val had = if (Build.VERSION.SDK_INT >= 30) runCatching { wm.networkSuggestions.size }.getOrNull() else null
        val status = runCatching { wm.removeNetworkSuggestions(emptyList()) }.getOrNull()
        DiagLog.add("car Wi-Fi: all of Mate's Wi-Fi suggestions taken back (${had ?: "?"} there, status $status)", area = "NET")
    }

    /** Whether the car's Wi-Fi is to be kept away (Mate uses neither the car's internet nor wireless Android Auto). */
    fun wanted(context: Context): Boolean = net.prototux.aare.Settings(context).let { !it.carInternet && !it.wireless }

    /** Whether a saved Wi-Fi may be forgotten: the driver switched it on (it removes a network from the tablet). */
    fun mayForget(context: Context): Boolean = wanted(context) && net.prototux.aare.Settings(context).forgetCarWifi

    /**
     * The Wi-Fi the tablet is joined to now, forgotten through Shizuku; true when it was. Called when a Wi-Fi without
     * internet lasted while the car is connected.
     */
    fun forgetCurrent(context: Context, dead: Boolean, lastedMs: Long): Boolean {
        if (!wanted(context)) return false
        if (!mayForget(context)) {
            DiagLog.add("car Wi-Fi: joined without internet - forgetting it is switched off (settings, connection)", area = "NET")
            return false
        }
        if (!ShizukuShell.ready()) {
            DiagLog.add("car Wi-Fi: joined without internet, but Shizuku is not running - forget it once in the tablet's Wi-Fi settings", area = "NET")
            return false
        }
        val ssid = currentSsid() ?: run { DiagLog.add("car Wi-Fi: the Wi-Fi joined could not be named", area = "NET"); return false }
        val car = known(context)
        if (!forgetNow(car, ssid, dead, lastedMs)) {
            if (car != null) DiagLog.add("car Wi-Fi: the Wi-Fi joined is not the car's - left alone", area = "NET")
            return false
        }
        val ids = networkIds(ssid)
        if (ids.isEmpty()) {
            // not a saved network (a suggestion or Mate's own link): only the suggestions can keep it, taken back above
            DiagLog.add("car Wi-Fi: the Wi-Fi joined is no saved network (Mate's own link, or a suggestion) - suggestions taken back", area = "NET")
            withdrawAll(context); return false
        }
        ids.forEach { runCatching { ShizukuShell.run(arrayOf("cmd", "wifi", "forget-network", it)) }.getOrDefault(emptyList()) }
        DiagLog.add("car Wi-Fi: " + (if (car != null) "the car's Wi-Fi" else "the Wi-Fi without internet") +
            " (${ids.size} saved entr${if (ids.size == 1) "y" else "ies"}) forgotten - the tablet stays on mobile data", area = "NET")
        return true
    }

    /** The name of the Wi-Fi joined now, from the shell (an app sees it only with the location permission). */
    private fun currentSsid(): String? =
        runCatching { ShizukuShell.run(arrayOf("cmd", "wifi", "status")) }.getOrDefault(emptyList()).firstNotNullOfOrNull { l -> SSID.find(l)?.groupValues?.get(1) }?.takeIf { it.isNotBlank() }

    /** The saved networks of that name: their ids. */
    private fun networkIds(ssid: String): List<String> =
        runCatching { ShizukuShell.run(arrayOf("cmd", "wifi", "list-networks")) }.getOrDefault(emptyList()).drop(1).mapNotNull { l ->
            val cols = l.trim().split(Regex("\\s{2,}|\\t"))
            if (cols.size >= 2 && cols[1].trim().trim('"') == ssid) cols[0].trim().takeIf { id -> id.all { it.isDigit() } } else null
        }

    /** "Wifi is connected to "Name"" in the shell's status. */
    private val SSID = Regex("connected to \"(.*)\"")

    /** A Wi-Fi without internet this long while the car is connected is taken for the car's. */
    const val AFTER_MS = 45_000L
    /** How long the start of Shizuku over the car's Wi-Fi is waited for before it is given up for this connection. */
    private const val WAIT_MS = 180_000L
}
