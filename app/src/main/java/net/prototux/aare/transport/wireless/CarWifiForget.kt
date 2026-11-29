// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.transport.wireless

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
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
 */
object CarWifiForget {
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
    fun forgetCurrent(context: Context): Boolean {
        if (!wanted(context)) return false
        if (!mayForget(context)) {
            DiagLog.add("car Wi-Fi: joined without internet - forgetting it is switched off (settings, connection)", area = "NET")
            return false
        }
        if (!shizukuReady()) {
            DiagLog.add("car Wi-Fi: joined without internet, but Shizuku is not running - forget it once in the tablet's Wi-Fi settings", area = "NET")
            return false
        }
        val ssid = currentSsid() ?: run { DiagLog.add("car Wi-Fi: the Wi-Fi joined could not be named", area = "NET"); return false }
        val ids = networkIds(ssid)
        if (ids.isEmpty()) {
            // not a saved network (a suggestion or Mate's own link): only the suggestions can keep it, taken back above
            DiagLog.add("car Wi-Fi: the Wi-Fi without internet is no saved network - suggestions taken back", area = "NET")
            withdrawAll(context); return false
        }
        ids.forEach { shell(arrayOf("cmd", "wifi", "forget-network", it)) }
        DiagLog.add("car Wi-Fi: the Wi-Fi without internet (${ids.size} saved entr${if (ids.size == 1) "y" else "ies"}) forgotten - the tablet stays on mobile data", area = "NET")
        return true
    }

    /** The name of the Wi-Fi joined now, from the shell (an app sees it only with the location permission). */
    private fun currentSsid(): String? =
        shell(arrayOf("cmd", "wifi", "status")).firstNotNullOfOrNull { l -> SSID.find(l)?.groupValues?.get(1) }?.takeIf { it.isNotBlank() }

    /** The saved networks of that name: their ids. */
    private fun networkIds(ssid: String): List<String> =
        shell(arrayOf("cmd", "wifi", "list-networks")).drop(1).mapNotNull { l ->
            val cols = l.trim().split(Regex("\\s{2,}|\\t"))
            if (cols.size >= 2 && cols[1].trim().trim('"') == ssid) cols[0].trim().takeIf { id -> id.all { it.isDigit() } } else null
        }

    private fun shizukuReady(): Boolean = runCatching {
        rikka.shizuku.Shizuku.pingBinder() && rikka.shizuku.Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun shell(cmd: Array<String>): List<String> = runCatching {
        val m = rikka.shizuku.Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val p = m.invoke(null, cmd, null, null) as Process
        try { p.inputStream.bufferedReader().readLines().take(400) } finally { runCatching { p.destroy() } }
    }.getOrDefault(emptyList())

    /** "Wifi is connected to "Name"" in the shell's status. */
    private val SSID = Regex("connected to \"(.*)\"")

    /** A Wi-Fi without internet this long while the car is connected is taken for the car's. */
    const val AFTER_MS = 45_000L
}
