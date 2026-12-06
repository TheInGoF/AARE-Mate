// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host

import android.telephony.TelephonyManager
import android.util.Log
import app.idmate.mate.carlink.CarRingtone
import app.idmate.mate.core.Memory
import app.idmate.mate.dash.DashView
import app.idmate.mate.link.DashData
import app.idmate.mate.navi.charge.ChargeAsk
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.shell.ParkedGate
import kotlinx.coroutines.launch
import net.prototux.aare.DiagLog
import net.prototux.aare.R
import net.prototux.aare.car.Calls
import net.prototux.aare.car.DashboardInfo
import net.prototux.aare.host.CarRuntime.Companion.TAG
import net.prototux.aare.notify.CarNotificationListener
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarCall
import net.prototux.aare.ui.car.CarScreen

/**
 * Navi L-001: the level, the place and the speed every 10 s while Mate runs in the car, so that a charge is noticed
 * afterwards and asked about when the car drives off ([ChargeAsk]). Not for a
 * combustion car, not on the desk. The level may be old: after a charge IDmate's new one comes late.
 */
internal suspend fun CarRuntime.watchCharge() {
    while (true) {
        kotlinx.coroutines.delay(10_000)
        // the tablet's memory, looked at in the same beat (Memory): tight - Mate gives back what it does not show
        runCatching { Memory.check(context) }
        runCatching {
            if (settings.combustion || NaviKeep.testDrive.value == true) return@runCatching
            val soc = DashData.socWithin(context, 24 * 3600_000L) ?: return@runCatching
            val fromCar = carLocation?.takeIf { System.currentTimeMillis() - it.time < 30_000L }
            val fix = fromCar ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DashboardInfo.phoneLocation(context) }
                ?.takeIf { System.currentTimeMillis() - it.time < 60_000L } ?: return@runCatching
            val sensor = net.prototux.aare.car.CarData.state.value.speed?.takeIf { System.currentTimeMillis() - it.atMillis < 15_000L }?.value?.metersPerSecond?.toDouble()
            val speed = sensor ?: fix.takeIf { it.hasSpeed() }?.speed?.toDouble()
            val at = org.maplibre.spatialk.geojson.Position(longitude = fix.longitude, latitude = fix.latitude)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                ChargeAsk.reading(context, soc, at, speed)
            }
        }.onFailure { android.util.Log.w("MateNavi", "charge watch", it) }
    }
}

/**
 * Films and videos only while the car stands parked for sure (18.11.2026, "Parken und Ladezeit, Amüsement"): looked
 * at every second ([ParkedGate]). Closed, a phone app on the car screen goes at once - the
 * dashboard comes in front, the app's display is taken away and what plays is paused.
 */
internal suspend fun CarRuntime.watchParked() {
    val gate = ParkedGate()
    var was = false
    var lastWhy: String? = "start"
    var whySince = System.currentTimeMillis()
    var loggedAt = 0L
    var unlogged = 0
    while (true) {
        // the phone's position off the main thread, as elsewhere
        val loc = carLocation ?: runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DashboardInfo.phoneLocation(context) } }.getOrNull()
        val reading = runCatching {
            val s = net.prototux.aare.car.CarData.state.value
            ParkedGate.Reading(System.currentTimeMillis(), s.gear?.value, s.gear?.atMillis ?: 0L,
                s.speed?.value?.metersPerSecond?.toDouble()?.times(3.6), s.speed?.atMillis ?: 0L, s.parkingBrake?.value,
                loc?.let { l -> ParkedGate.Fix(l.latitude, l.longitude, if (l.hasSpeed()) l.speed * 3.6 else null, l.time) })
        }.getOrNull()
        val (open, why) = reading?.let { runCatching { gate.check(it) }.getOrNull() } ?: (false to "error")
        ui.parkedForFilms = open
        // System L-141: read every second, so the switch works at once. System L-145 (06.12.2026: "ich aktiviere den
        // Beifahrermodus und dann kann der Kinomodus auch während der Fahrt aktiviert werden"): the passenger mode of the
        // car's settings is the switch, the developer's one is gone
        val free = settings.ignoreDriving && settings.standaloneApps
        if (free != ui.filmsFree) {
            ui.filmsFree = free
            net.prototux.aare.DiagLog.add("cinema: passenger mode " + (if (free) "on - videos also while driving, small at the passenger's side" else "off - parked only"), area = "CAR")
        }
        ui.parkedWhy = why
        // every change of the verdict or of its reason, with all readings and how long the last one lasted - to see
        // values that jump or go missing (18.11.2026), before time limits are set for them
        if (why != lastWhy && why != "settling") {
            val now = System.currentTimeMillis()
            // a value jumping every second: one line in 10 s, saying how often it changed in between
            if (now - loggedAt < 10_000L) unlogged++
            else {
                net.prototux.aare.DiagLog.add("parked for videos: " + (if (open) "yes" else "no ($why)") +
                    " after ${(now - whySince) / 1000} s of ${lastWhy ?: "yes"}" + (if (unlogged > 0) ", $unlogged changes before unlogged" else "") +
                    " - " + (reading?.let { gate.describe(it) } ?: "no readings"))
                loggedAt = now; unlogged = 0
            }
            lastWhy = why; whySince = now
        }
        // a change kept back by the 10 s limit is said once the limit has passed - before, the last of a quick run of
        // changes was never written (19.11.2026: the log said "no gear from the car" at every start and nothing after,
        // though the car told P a few seconds later)
        val now2 = System.currentTimeMillis()
        if (unlogged > 0 && now2 - loggedAt >= 10_000L && why != "settling") {
            net.prototux.aare.DiagLog.add("parked for videos: " + (if (open) "yes" else "no ($why)") + " - now, after $unlogged change(s) unlogged - " +
                (reading?.let { gate.describe(it) } ?: "no readings"))
            loggedAt = now2; unlogged = 0
        }
        if (open != was) {
            if (was && !open && !ui.filmsFree) leaveStandalone()
            was = open
        }
        kotlinx.coroutines.delay(1_000)
    }
}

/** A phone app on the car screen when the car is no longer parked: away, and its sound paused. */
internal fun CarRuntime.leaveStandalone() {
    val app = (ui.screen as? CarScreen.App)?.let { s -> ui.apps.firstOrNull { it.id == s.appId } } ?: return
    if (app.kind != CarAppKind.STANDALONE) return
    ui.screen = CarScreen.Dashboard
    runCatching {
        val am = context.getSystemService(android.media.AudioManager::class.java)
        val t = android.os.SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
        am.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
    }
    notice(context.getString(R.string.cinema_title), context.getString(R.string.cinema_closed), durationMs = 6_000)
}

/**
 * The car's own speed, odometer and GPS for the dashboard's values, at most once a second - the whole connection
 * long, not only while the dashboard is shown (P-155): the range area and IDmate's polling follow them.
 */
internal suspend fun CarRuntime.watchCarValues() {
    var last = 0L
    net.prototux.aare.car.CarData.state.collect { s ->
        val now = System.currentTimeMillis()
        if (now - last < 1_000) return@collect
        last = now
        // the car's GPS (Android Auto) for the map, when it is fresh (System L-087)
        val loc = carLocation?.takeIf { now - it.time < 10_000L }
        DashView.carValues(context, s.speed?.value?.metersPerSecond?.times(3.6f), s.odometer?.value?.km,
            loc?.latitude, loc?.longitude, loc?.takeIf { it.hasBearing() }?.bearing)
    }
}

/**
 * The next calendar event (every 5 minutes), for the dashboard. The weather beside the clock went with the old
 * styles (System N-039): nothing showed it any more, so the position is no longer sent for it.
 */
internal suspend fun CarRuntime.watchDashboardInfo() {
    while (true) {
        ui.nextEvent = if (settings.showCalendar)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DashboardInfo.nextEvent(context) } else null
        kotlinx.coroutines.delay(5 * 60_000)
    }
}

/** Phone calls for the car's call card: polled, as no telephony listener needs fewer permissions. */
internal suspend fun CarRuntime.watchCalls() {
    var since = 0L
    var last = TelephonyManager.CALL_STATE_IDLE
    while (true) {
        val state = Calls.state(context)
        if (state != last) { since = System.currentTimeMillis(); last = state }
        val name = CarNotificationListener.caller.value
        val call = when (state) {
            TelephonyManager.CALL_STATE_RINGING -> CarCall(ringing = true, name = name ?: context.getString(R.string.phone_incoming_call), sinceMs = since)
            TelephonyManager.CALL_STATE_OFFHOOK -> CarNotificationListener.waiting.value.let { w ->
                CarCall(ringing = false, name = name ?: context.getString(R.string.phone_call_fallback_name), sinceMs = since,
                    waiting = w?.name, canEndAndAnswer = w?.find(net.prototux.aare.notify.WaitingCall.END_ANSWER) != null) }
            else -> null
        }
        if (call != ui.call) {
            // A call cuts into an audio book or a podcast: afterwards it goes on half a minute earlier.
            if (ui.call == null && call != null) media.cutIn()
            if (ui.call != null && call == null) media.cutOut(30_000)
            // System I-159: a call that was talked over (not only rung) is over - a short sound says so
            if (ui.call?.ringing == false && call == null) CarRingtone.ended(context, settings.carRingtoneVolume / 100f)
            ui.call = call
        }
        kotlinx.coroutines.delay(if (state == TelephonyManager.CALL_STATE_IDLE) 1_500 else 500)
    }
}

/** Starts the last media app playing again (the "resume music" setting). */
internal fun CarRuntime.resumeMedia() {
    scope.launch {
        // The app list and the media apps come in asynchronously: give them a moment.
        kotlinx.coroutines.delay(1_500)
        val app = media.apps.value.firstOrNull { it.packageName == settings.lastMediaApp } ?: return@launch
        media.select(app)
        // A play before the app is connected is dropped (playPause then only connects).
        val waitMs = 10_000L
        if (!media.awaitConnection(waitMs)) {
            val line = "resume music: ${app.label} wasn't ready, not playing (waited up to ${waitMs / 1_000} s)"
            Log.w(TAG, line)
            DiagLog.add(line)
            return@launch
        }
        // Paused when the car was last connected: stays paused, the app is only made ready.
        if (!settings.mediaWasPlaying) {
            DiagLog.add("resume music: was paused last time, stays paused")
            return@launch
        }
        if (media.playback.value?.playing != true) media.playPause()
    }
}
