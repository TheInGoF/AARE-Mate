// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** InternetWatch can bind Mate to mobile data while the system default is still the car Wi-Fi. */
object AppNetwork {
    @JvmStatic fun capabilities(cm: ConnectivityManager): NetworkCapabilities? =
        cm.getNetworkCapabilities(cm.boundNetworkForProcess ?: cm.activeNetwork)

    @JvmStatic fun wifi(caps: NetworkCapabilities): Boolean =
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
}
