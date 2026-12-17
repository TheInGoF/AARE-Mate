// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host

import android.Manifest
import android.util.Log
import androidx.car.app.FailureResponse
import androidx.car.app.IOnDoneCallback
import androidx.car.app.hardware.ICarHardwareHost
import androidx.car.app.hardware.ICarHardwareResult
import androidx.car.app.serialization.Bundleable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import net.prototux.aare.car.CarData
import net.prototux.aare.host.CarAppConnection.Companion.TAG

/**
 * Car hardware for apps: CarInfo (model, energy, speed, mileage, toll card) and CarSensors
 * (compass, GPS, accelerometer, gyroscope) from what the head unit reports (see
 * CarHardwareResults). CoMaps and Organic Maps subscribe to the compass and the car's GPS and
 * crash if there is no hardware host at all.
 */
// Mate implements the host side of this AndroidX binder contract. There is no public host interface.
@android.annotation.SuppressLint("RestrictedApi")
internal fun CarAppConnection.newHardwareHost(): ICarHardwareHost.Stub = object : ICarHardwareHost.Stub() {
    override fun getInterfaceVersion(): Int = ICarHardwareHost.VERSION

    override fun getCarHardwareResult(resultType: Int, params: Bundleable?, callback: ICarHardwareResult) {
        deliverHardware(resultType, callback)
    }

    override fun subscribeCarHardwareResult(resultType: Int, params: Bundleable?, callback: ICarHardwareResult) {
        // Refuse an unpermitted location subscription up front instead of failing on every GPS fix.
        if (resultType == CarHardwareResults.CAR_LOCATION && !hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            deliverHardware(resultType, callback)
            return
        }
        // Binder thread: cleanup() may already have torn this connection down.
        synchronized(hardwareSubscriptions) {
            if (cleanedUp) return
            hardwareSubscriptions[resultType] = callback
            CarData.addListener(carDataListener)
        }
        // Outside the lock: a call back into the app.
        deliverHardware(resultType, callback)
    }

    override fun unsubscribeCarHardwareResult(resultType: Int, params: Bundleable?) {
        synchronized(hardwareSubscriptions) {
            hardwareSubscriptions.remove(resultType)
            if (hardwareSubscriptions.isEmpty()) CarData.removeListener(carDataListener)
        }
    }
}

/**
 * New car data (reader thread). GPS and compass keep their own path ([carSensorsChanged], after
 * the runtime has stored them); everything else is pushed from here.
 */
internal fun CarAppConnection.newCarDataListener() = CarData.Listener { _, changed ->
    val types = CarHardwareResults.typesFor(changed) - CarHardwareResults.COMPASS - CarHardwareResults.CAR_LOCATION
    if (types.isEmpty()) return@Listener
    val wanted = synchronized(hardwareSubscriptions) { types.filter { it in hardwareSubscriptions } }
    if (wanted.isEmpty()) return@Listener
    val first = synchronized(pendingHardware) { pendingHardware.isEmpty().also { pendingHardware += wanted } }
    if (first) main.post {
        val due = synchronized(pendingHardware) { pendingHardware.toList().also { pendingHardware.clear() } }
        val subs = synchronized(hardwareSubscriptions) { hardwareSubscriptions.toMap() }
        for (type in due) subs[type]?.let { deliverHardware(type, it) }
    }
}

/** Pushes fresh car GPS/compass values to subscribed apps (called by the runtime on sensor updates). */
fun CarAppConnection.carSensorsChanged() {
    val subs = synchronized(hardwareSubscriptions) { hardwareSubscriptions.toMap() }
    for ((type, cb) in subs) if (type == CarHardwareResults.COMPASS || type == CarHardwareResults.CAR_LOCATION) deliverHardware(type, cb)
    // System L-001: IDmate's new battery level to the apps that asked for it (ABRP) - it is no car data, so the car's
    // own changes never pushed it; looked at with the GPS, at most every 10 s
    if (CarHardwareResults.ENERGY_LEVEL in subs || CarHardwareResults.ENERGY_PROFILE in subs) {
        val t = android.os.SystemClock.uptimeMillis()
        if (t - socLookedAt < SOC_LOOK_MS) return
        socLookedAt = t
        val at = CarHardwareResults.idmateSocAt()
        if (at != 0L && at != socPushedAt) {
            socPushedAt = at
            subs[CarHardwareResults.ENERGY_LEVEL]?.let { deliverHardware(CarHardwareResults.ENERGY_LEVEL, it) }
            subs[CarHardwareResults.ENERGY_PROFILE]?.let { deliverHardware(CarHardwareResults.ENERGY_PROFILE, it) }
        }
    }
}

// Replies must use the same host-side AIDL contract as newHardwareHost.
@android.annotation.SuppressLint("RestrictedApi")
internal fun CarAppConnection.deliverHardware(type: Int, cb: ICarHardwareResult) {
    // The car's position is location data: like Android Auto, only hand it to an app that holds the permission itself.
    val result = if (type == CarHardwareResults.CAR_LOCATION && !hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
        log("car location refused: ACCESS_FINE_LOCATION not granted")
        null
    } else runCatching { CarHardwareResults.build(type, CarData.state.value, env.carLocation, env.carHeading) }
        .onFailure { Log.w(TAG, "hardware result $type: $it") }.getOrNull()
    runCatching {
        if (result != null) cb.onCarHardwareResult(type, true, Bundleable.create(result), LoggingDone.asBinder())
        else cb.onCarHardwareResult(type, false, null, LoggingDone.asBinder())
    }.onFailure { Log.w(TAG, "hardware result $type to ${info.packageName} failed: $it") }
}

private object LoggingDone : IOnDoneCallback.Stub() {
    override fun getInterfaceVersion(): Int = IOnDoneCallback.VERSION

    override fun onSuccess(response: Bundleable?) = Unit
    override fun onFailure(response: Bundleable) {
        Log.w(TAG, "callback failed: ${runCatching { (response.get() as FailureResponse).stackTrace.lineSequence().first() }.getOrNull()}")
    }
}
