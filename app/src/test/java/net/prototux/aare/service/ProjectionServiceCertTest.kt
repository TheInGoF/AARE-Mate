// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.service

import android.os.Looper
import java.io.IOException
import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** I-190: a certificate download keeps the service until it is done, or its notice stays at "downloading". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProjectionServiceCertTest {
    @Test fun aSlowDownloadKeepsTheService() {
        val service = Robolectric.buildService(ProjectionService::class.java).create().get()
        assertTrue(service.idle())
        val go = CountDownLatch(1)
        service.downloadCertificate { go.await(); throw IOException("offline") }
        assertFalse("still downloading: not idle", service.idle())
        go.countDown()
        repeat(100) { if (!service.idle()) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle() } }
        assertTrue("done: idle again", service.idle())
    }
}
