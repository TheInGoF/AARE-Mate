// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.track

import aap_protobuf.service.sensorsource.message.SensorBatchOuterClass.SensorBatch
import aap_protobuf.service.sensorsource.message.SpeedDataOuterClass.SpeedData
import android.content.Context
import android.location.Location
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.navi.guide.CarFixes
import net.prototux.aare.car.CarData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration

/** System L-156: from the car's messages to the values shown and kept. */
@RunWith(RobolectricTestRunner::class)
class TrackRecorderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!ok()) { assertTrue(what, System.nanoTime() < end); Thread.sleep(5) }
    }

    @Test fun fromTheCarsMessages() {
        TrackRecorder.start(context)
        until("running") { TrackRecorder.view.value.running }
        for (i in 0..80) {
            val v = ((i * 0.2 - 2) * 5).coerceIn(0.0, 60.0)
            ShadowSystemClock.advanceBy(Duration.ofMillis(200))
            CarData.update(SensorBatch.newBuilder().addSpeedData(SpeedData.newBuilder().setSpeedE3((v * 1000).toInt())).build())
        }
        until("0 to 100") { TrackRecorder.view.value.drag[DragKind.FROM_100] != null }
        assertEquals(100 / 3.6 / 5, TrackRecorder.view.value.drag.getValue(DragKind.TO_100).seconds, 0.05)
        // the car's own position
        until("a position") {
            CarFixes.push(Location("car").apply { latitude = 50.0; longitude = 10.0; speed = 60f })
            TrackRecorder.view.value.here != null
        }
        TrackRecorder.stop()
        until("stopped") { !TrackRecorder.view.value.running }
        val file = File(context.filesDir, "track.json")
        assertEquals(100 / 3.6 / 5, TrackStore(file).drag.getValue(DragKind.TO_100).seconds, 0.05)
        // stopped: what the car sends is no longer counted
        CarData.update(SensorBatch.newBuilder().addSpeedData(SpeedData.newBuilder().setSpeedE3(1000)).build())
        assertEquals(216.0, TrackRecorder.view.value.speedKmh!!, 0.5)
        TrackRecorder.clear(context)
        until("deleted") { !file.exists() && TrackRecorder.view.value.dragBest.isEmpty() }
    }
}
