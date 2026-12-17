// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.transport.wireless

import android.Manifest
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.wifi.WifiManager
import java.net.InetAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import net.prototux.aare.aap.AapLog
import net.prototux.aare.aap.wireless.JoinResult
import net.prototux.aare.aap.wireless.WifiCredentials
import net.prototux.aare.aap.wireless.WifiSecurity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HeadUnitNetworkTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val cm get() = app.getSystemService(ConnectivityManager::class.java)
    private val link = HeadUnitNetwork(app, AapLog.Stdout, 3000)
    private val car = ShadowNetwork.newInstance(70)

    private fun joining(test: (ConnectivityManager.NetworkCallback, CompletableFuture<JoinResult>) -> Unit) {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        @Suppress("DEPRECATION")
        app.getSystemService(WifiManager::class.java).isWifiEnabled = true
        val before = shadowOf(cm).networkCallbacks.toSet()
        val future = CompletableFuture.supplyAsync {
            link.join(WifiCredentials("Demo", "", null, WifiSecurity.OPEN, 0, null))
        }
        try {
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (System.nanoTime() < end && !future.isDone && shadowOf(cm).networkCallbacks.size == before.size)
                Thread.sleep(5)
            val callback = (shadowOf(cm).networkCallbacks - before).single()
            test(callback, future)
        } finally {
            link.release()
        }
        assertEquals(before, shadowOf(cm).networkCallbacks)
    }

    @Test fun queuedCallbacksAfterCancelDoNotReviveTheLink() = joining { callback, future ->
        link.release()
        assertTrue(future.get(2, TimeUnit.SECONDS) is JoinResult.Failed)
        callback.onAvailable(car)
        assertNull(link.network)
    }

    @Test fun lostNetworkIsClearedAndReportedOnce() = joining { callback, future ->
        var losses = 0
        link.onLost = { losses++ }
        val address = LinkAddress::class.java.getConstructor(InetAddress::class.java, Int::class.javaPrimitiveType)
            .newInstance(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 2)), 24)
        val properties = LinkProperties().apply { setLinkAddresses(listOf(address)) }
        callback.onAvailable(car)
        callback.onLinkPropertiesChanged(car, properties)
        assertTrue(future.get(2, TimeUnit.SECONDS) is JoinResult.Joined)
        assertEquals(car, link.network)
        callback.onLost(car)
        callback.onLost(car)
        assertEquals(1, losses)
        assertNull(link.network)
    }
}
