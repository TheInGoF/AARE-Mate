// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.service

import android.content.Context
import android.os.BatteryManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import net.prototux.aare.aap.Transport
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** I-190: the service stopped while the car is connected does what the car going away does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProjectionServiceStopTest {
    @Test fun stoppedDuringADriveNotesTheCarGone() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(app.getSystemService(BatteryManager::class.java)).setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        val prefs = app.getSharedPreferences("battery_watch", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val service = Robolectric.buildService(ProjectionService::class.java).create()
        val input = PipedInputStream(PipedOutputStream())       // a car that says nothing yet
        val link = object : Transport {
            override val name = "test link"
            override val input = input
            override val output = ByteArrayOutputStream()
            override fun close() { runCatching { input.close() } }
        }
        service.get().startSession(link, wireless = false, peerKey = "test", trustOnFirstUse = false, mirror = false)
        service.destroy()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("the car's going is noted for the battery watch", prefs.contains("at"))
    }
}
