// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.car

import aap_protobuf.service.sensorsource.message.SensorBatchOuterClass.SensorBatch
import android.location.Location
import android.os.SystemClock
import app.idmate.mate.dash.DashTrail
import app.idmate.mate.navi.guide.CarFixes
import net.prototux.aare.aap.channels.SensorChannel
import net.prototux.aare.host.carNightMode

internal fun CarSession.newSensorListener(): SensorChannel.Listener = object : SensorChannel.Listener {
    override fun onSensors(batch: SensorBatch) {
        CarData.update(batch) // every sensor, for car apps and the assistant
        var carSensors = false
        batch.locationDataList.lastOrNull()?.let { l ->
            runtime.carLocation = Location("car").apply {
                latitude = l.latitudeE7 / 1e7
                longitude = l.longitudeE7 / 1e7
                if (l.hasAccuracyE3()) accuracy = l.accuracyE3 / 1e3f
                if (l.hasAltitudeE2()) altitude = l.altitudeE2 / 1e2
                if (l.hasSpeedE3()) speed = l.speedE3 / 1e3f
                if (l.hasBearingE6()) bearing = l.bearingE6 / 1e6f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }.also {
                // Mate Navi's real position (F1): the car's GPS
                CarFixes.push(it)
                // System L-117: the way driven, for the dashboard's map
                DashTrail.note(it.latitude, it.longitude, SystemClock.elapsedRealtime())
                // Turned off mid-drive: give the phone its own GPS back now, not at the disconnect.
                if (settings.carGpsForPhone) locationFeed.push(it) else locationFeed.stop()
            }
            carSensors = true
        }
        batch.compassDataList.lastOrNull()?.let { runtime.carHeading = it.bearingE6 / 1e6f; carSensors = true }
        if (carSensors) runtime.carSensorsChanged()
        batch.nightModeDataList.lastOrNull()?.let { n ->
            main.post { runtime.carNightMode(n.nightMode) }
        }
        batch.drivingStatusDataList.lastOrNull()?.let { d ->
            main.post { runtime.carDriving(d.status != 0) }
        }
    }
}
