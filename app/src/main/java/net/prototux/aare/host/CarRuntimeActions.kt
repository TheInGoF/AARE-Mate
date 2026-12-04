// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host

import android.telephony.TelephonyManager
import app.idmate.mate.debug.FaultMark
import app.idmate.mate.debug.FaultNote
import app.idmate.mate.shell.isDash
import net.prototux.aare.DiagLog
import net.prototux.aare.R
import net.prototux.aare.car.Calls
import net.prototux.aare.notify.CarNotificationListener
import net.prototux.aare.ui.car.CarActions
import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarNotice
import net.prototux.aare.ui.car.CarScreen

internal fun CarRuntime.carActions(): CarActions = object : CarActions {
    override fun openApp(app: CarAppEntry) {
        // No screen of its own and not a recent app: the projection stays as it is until the car takes focus.
        if (app.kind == CarAppKind.EXIT) { exitToCar?.invoke(); return }
        when {
            // Mate's own dashboard is drawn by Mate itself: no car app to start (19.11.2026)
            isDash(app) -> Unit
            else -> when (app.kind) {
            CarAppKind.MEDIA -> {
                ui.activeMediaAppId = app.id
                settings.lastMediaApp = app.packageName
                media.apps.value.firstOrNull { it.packageName == app.packageName }?.let { media.select(it) }
            }
            CarAppKind.NAVIGATION -> {
                ui.activeNavAppId = app.id
                settings.lastNavApp = app.packageName
                connection(app.id)?.connect()
            }
            // draws by itself once its surface is on the screen
            CarAppKind.PROJECTED -> settings.lastNavApp = app.packageName
            else -> connection(app.id)?.connect()
            }
        }
        ui.screen = CarScreen.App(app.id)
        ui.recentAppIds.remove(app.id)
        ui.recentAppIds.add(0, app.id)
        while (ui.recentAppIds.size > 6) ui.recentAppIds.removeAt(ui.recentAppIds.lastIndex)
    }

    override fun goHome() { ui.screen = CarScreen.Dashboard }
    override fun openLauncher() { ui.screen = CarScreen.Launcher }
    override fun assistant() { this@carActions.assistant() }
    override fun faultNote(text: String) {
        FaultNote.save(text)
        notice(context.getString(R.string.fault_mark_title), context.getString(R.string.fault_note_saved), durationMs = 4_000)
    }
    override fun markFault() {
        val state = runCatching { CarTools.run(this@carActions, "car_status", org.json.JSONObject()).toString(2) }.getOrDefault("{}")
        FaultNote.begin()
        FaultMark.capture(context, state) { dir ->
            FaultNote.marked(dir)
            main.post {
                notice(context.getString(R.string.fault_mark_title),
                    context.getString(if (dir != null) R.string.fault_mark_done else R.string.fault_mark_failed), durationMs = 5_000)
            }
        }
    }
    override fun mediaPlayPause() = media.playPause()
    override fun mediaNext() = media.next()
    override fun mediaSeekBy(deltaMs: Long) = media.seekBy(deltaMs)
    override fun mediaPrevious() = media.previous()
    override fun dismissNotice(notice: CarNotice) { ui.notices.remove(notice) }
    override fun answerCall() = Calls.answer(context)
    override fun endCall() {
        if (Calls.state(context) != TelephonyManager.CALL_STATE_IDLE) { Calls.end(context); return }
        // hang up in the car with no phone call (19.11.2026: "Wenn ich im Fahrzeug auf Auflegen drücke, dann passiert
        // nichts ... der Anruf, der bleibt weiterhin bestehen"): an app holds the call channel (voice messages, a
        // messenger) - the playing app is asked to stop, which most let go of the channel with
        val am = context.getSystemService(android.media.AudioManager::class.java)
        DiagLog.add("call: hang up from the car without a phone call - audio mode ${am?.mode}; the playing app asked to stop", area = "PHONE")
        runCatching {
            for (code in intArrayOf(android.view.KeyEvent.KEYCODE_MEDIA_STOP, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE)) {
                am?.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
                am?.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
            }
        }
    }
    // the second call: the phone app's own answer where it has one (its words matched), else Android's telephony -
    // answering a ringing call holds the one on, ending with a call ringing turns the ringing one away
    override fun holdAndAnswer() {
        val w = CarNotificationListener.waiting.value
        val a = w?.find(net.prototux.aare.notify.WaitingCall.HOLD) ?: w?.find(net.prototux.aare.notify.WaitingCall.ANSWER, net.prototux.aare.notify.WaitingCall.END_ANSWER)
        net.prototux.aare.DiagLog.add("call: hold and answer" + (a?.let { " - the phone app's \"${it.title}\"" } ?: " - by the telephony"), area = "PHONE")
        if (a?.intent != null) runCatching { a.intent.send() }.onFailure { Calls.answer(context) } else Calls.answer(context)
    }
    override fun endAndAnswer() {
        val a = CarNotificationListener.waiting.value?.find(net.prototux.aare.notify.WaitingCall.END_ANSWER) ?: return
        net.prototux.aare.DiagLog.add("call: end and answer - the phone app's \"${a.title}\"", area = "PHONE")
        runCatching { a.intent?.send() }
    }
    override fun declineWaiting() {
        val a = CarNotificationListener.waiting.value?.find(net.prototux.aare.notify.WaitingCall.DECLINE)
        net.prototux.aare.DiagLog.add("call: the waiting call declined" + (a?.let { " - the phone app's \"${it.title}\"" } ?: " - by the telephony"), area = "PHONE")
        if (a?.intent != null) runCatching { a.intent.send() }.onFailure { Calls.end(context) } else Calls.end(context)
    }
    override fun navigateTo(place: String) {
        if (!this@carActions.navigateTo(place)) notice(context.getString(R.string.notif_navigation_title), context.getString(R.string.notif_navigation_no_app_text))
    }
    override fun placeCall(number: String) {
        // a call Android did not take (no right to call): the driver is told instead
        if (!Calls.place(context, number)) notice(context.getString(R.string.idmate_tab_phone), context.getString(R.string.phone_permissions_placeholder))
    }
}
