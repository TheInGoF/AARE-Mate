// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.music

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.idmate.mate.update.AppUpdateDaily
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineNetworkTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val cm get() = app.getSystemService(ConnectivityManager::class.java)

    private fun network(transport: Int) = ShadowNetworkCapabilities.newInstance().also { caps ->
        shadowOf(caps).addTransportType(transport)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    @Test fun wifiOnlyDoesNotMeanUnmeteredCellular() {
        val active = requireNotNull(cm.activeNetwork)
        shadowOf(cm).setNetworkCapabilities(active, network(NetworkCapabilities.TRANSPORT_CELLULAR))
        Offline.setWifiOnly(app, true)
        assertFalse(Offline.netOk(app))
        Offline.setWifiOnly(app, false)
        assertTrue(Offline.netOk(app))
    }

    @Test fun boundMobileDataTakesPrecedenceOverTheCarsWifi() {
        val wifi = requireNotNull(cm.activeNetwork)
        shadowOf(cm).setNetworkCapabilities(wifi, network(NetworkCapabilities.TRANSPORT_WIFI))
        val mobile = ShadowNetwork.newInstance(52)
        shadowOf(cm).setNetworkCapabilities(mobile, network(NetworkCapabilities.TRANSPORT_CELLULAR))
        Offline.setWifiOnly(app, true)
        assertTrue(Offline.netOk(app))
        assertTrue(cm.bindProcessToNetwork(mobile))
        try {
            assertEquals(mobile, cm.boundNetworkForProcess)
            assertFalse(Offline.netOk(app))
        } finally { cm.bindProcessToNetwork(null) }
        assertTrue(Offline.netOk(app))
    }

    @Test fun dailyCheckAlsoUsesTheBoundNetwork() {
        val wifi = requireNotNull(cm.activeNetwork)
        shadowOf(cm).setNetworkCapabilities(wifi, network(NetworkCapabilities.TRANSPORT_WIFI))
        val mobile = ShadowNetwork.newInstance(53)
        shadowOf(cm).setNetworkCapabilities(mobile, network(NetworkCapabilities.TRANSPORT_CELLULAR))
        assertEquals(true to true, AppUpdateDaily.network(app))
        assertTrue(cm.bindProcessToNetwork(mobile))
        try {
            assertEquals(false to true, AppUpdateDaily.network(app))
        } finally { cm.bindProcessToNetwork(null) }
    }
}
