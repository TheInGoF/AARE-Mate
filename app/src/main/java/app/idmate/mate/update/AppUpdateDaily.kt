// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.annotation.VisibleForTesting

/**
 * System L-147 V4 (06.12.2026: "jede Bedienung in höchstens 3–5 Taps"): Mate looks for a new version by itself, once a
 * day - parked, or on Wi-Fi with internet, never on the mobile data of a drive. It only looks: the download waits for the
 * driver's tap. A newer version puts a dot on the settings' tile and its row at the top of the car's settings.
 */
object AppUpdateDaily {
    const val DAY_MS = 24 * 3600_000L
    /** When the releases were asked last with an answer (kept beside the version found, see [AppUpdater]). */
    internal const val CHECKED_AT = "checked_at"

    /** Whether a day has gone by since [lastMs]; a clock set back counts as due as well. */
    fun due(lastMs: Long, nowMs: Long): Boolean = lastMs <= 0L || nowMs < lastMs || nowMs - lastMs >= DAY_MS

    /** Whether looking is all right now: a network that reaches the internet, and the car parked or the network Wi-Fi. */
    fun allowed(parked: Boolean, wifi: Boolean, internet: Boolean): Boolean = internet && (parked || wifi)

    @VisibleForTesting
    internal var now: () -> Long = System::currentTimeMillis

    /** The network now: (Wi-Fi, internet reached). */
    @VisibleForTesting
    internal var network: (Context) -> Pair<Boolean, Boolean> = ::networkNow

    /**
     * Looks once a day when [allowed]; called when the car screen starts and whenever the car parks or drives off. A
     * version found before comes back at once ([AppUpdater.restore]). True when a look started.
     */
    fun maybeCheck(context: Context, parked: Boolean): Boolean {
        AppUpdater.restore(context)
        val last = context.applicationContext.getSharedPreferences("mate_update", Context.MODE_PRIVATE).getLong(CHECKED_AT, 0L)
        if (!due(last, now())) return false
        val (wifi, internet) = network(context)
        if (!allowed(parked, wifi, internet)) return false
        return AppUpdater.check(context, quiet = true)
    }

    private fun networkNow(context: Context): Pair<Boolean, Boolean> = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val nc = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching false to false
        nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) to
            (nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
    }.getOrDefault(false to false)
}
