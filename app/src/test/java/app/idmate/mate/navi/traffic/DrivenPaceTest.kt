// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.traffic

import android.content.Context
import android.location.Location
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.navi.route.CollectingServer
import net.prototux.aare.Settings
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Navi L-083: the drive laid on the roads and sent - only when switched on, and not lost when the server is away. */
@RunWith(RobolectricTestRunner::class)
class DrivenPaceTest {
    private val c: Context = ApplicationProvider.getApplicationContext()
    private val sample = JSONObject(javaClass.getResource("/valhalla/trace.json")!!.readText())
    private var collecting = 201
    private val server = CollectingServer { path, _ -> if (path == "/route/trace_attributes") 200 to sample.getString("answer") else collecting to "" }
    private val sent get() = server.posted.filter { it.first == "/sammeln/tempo" }.map { JSONObject(it.second).getJSONArray("stuecke") }

    @Before fun setUp() { Settings(c).apply { mapServer = server.address; sharePace = true } }
    @After fun tearDown() = server.close()

    private fun drive(run: DrivenPace.Run, from: Double = 1_000.0) = sample.getJSONArray("track").let { a ->
        for (i in 0 until a.length()) a.getJSONArray(i).let { p -> run.note(Location("car").apply {
            latitude = p.getDouble(1); longitude = p.getDouble(2); elapsedRealtimeNanos = ((from + p.getDouble(0)) * 1e9).toLong() }) } }

    @Test fun sentWhenTheDriveEnds() {
        val run = DrivenPace.Run(c)
        drive(run); run.end()
        // 6.8 km: asked once on the way (after 5 km), once at the end
        assertEquals(2, server.posted.count { it.first.startsWith("/route") })
        assertTrue(sent.isNotEmpty())
        assertTrue(sent.first().getJSONObject(0).getJSONArray("linie").length() >= 2)
        // no time of day, no device
        assertEquals(setOf("stuecke"), JSONObject(server.posted.last { it.first == "/sammeln/tempo" }.second).keys().asSequence().toSet())
    }

    @Test fun nothingWithoutTheSwitch() {
        Settings(c).sharePace = false
        val run = DrivenPace.Run(c)
        drive(run); run.end()
        assertTrue(server.posted.isEmpty())
    }

    @Test fun waitsForTheServer() {
        collecting = 502
        val run = DrivenPace.Run(c)
        drive(run); run.end()
        val before = sent.size
        collecting = 201
        drive(run, 9_000.0); run.end()
        // what could not go before went after: more than this drive alone
        assertTrue("$before, ${sent.size}", sent.size >= before + 2)
        val goneAt = sent.size
        run.end()
        assertEquals(goneAt, sent.size)
    }
}
