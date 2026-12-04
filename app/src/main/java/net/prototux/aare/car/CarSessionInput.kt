// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.car

import aap_protobuf.service.inputsource.message.InputReportOuterClass.InputReport
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import app.idmate.mate.debug.Recorder
import net.prototux.aare.aap.channels.InputChannel
import net.prototux.aare.car.CarSession.Companion.KEYCODE_MEDIA
import net.prototux.aare.car.CarSession.Companion.KEYCODE_NAVIGATION
import net.prototux.aare.car.CarSession.Companion.KEYCODE_RADIO
import net.prototux.aare.car.CarSession.Companion.KEYCODE_TEL
import net.prototux.aare.car.CarSession.Companion.KEYCODE_TURN_CARD
import net.prototux.aare.car.CarSession.Companion.TAG
import net.prototux.aare.host.CarRuntime
import net.prototux.aare.host.assistant

internal fun CarSession.newInputListener(): InputChannel.Listener = object : InputChannel.Listener {
    override fun onInput(report: InputReport) {
        if (report.hasTouchEvent()) {
            val ev = touch?.map(report.touchEvent) ?: return
            Recorder.touch(ev)
            display?.dispatchTouch(ev)
        }
        if (report.hasKeyEvent()) {
            for (k in report.keyEvent.keysList) {
                Log.d(TAG, "input key: code=${k.keycode} down=${k.down} long=${k.longpress}")
                Recorder.event("TASTE ${k.keycode} ${if (k.down) "ab" else "auf"}")
                main.post { onKey(k.keycode, k.down, k.longpress) }
            }
        }
        if (report.hasRelativeEvent()) {
            for (r in report.relativeEvent.dataList) {
                Log.d(TAG, "input rotary: keycode=${r.keycode} delta=${r.delta}")
            }
            // Rotary controller: each detent moves focus to the next/previous element in layout
            // order, like Android Auto. Compose maps Tab to "focus next" and Shift+Tab to
            // "focus previous" (not D-pad up/down, which is 2D spatial and wrong for a knob).
            for (r in report.relativeEvent.dataList) {
                val meta = if (r.delta < 0) KeyEvent.META_SHIFT_ON else 0
                repeat(kotlin.math.abs(r.delta)) {
                    val t = SystemClock.uptimeMillis()
                    display?.dispatchKey(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB, 0, meta))
                    display?.dispatchKey(KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_TAB, 0, meta))
                }
            }
        }
    }
}

internal fun CarSession.onKey(code: Int, down: Boolean, longPress: Boolean) {
    when (code) {
        KeyEvent.KEYCODE_HOME -> homeKey.onKey(down, longPress)
        KeyEvent.KEYCODE_BACK -> if (!down) back()
        KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_ASSIST -> if (!down) runtime.assistant()
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> if (!down) media.playPause()
        KeyEvent.KEYCODE_MEDIA_PLAY -> if (!down && runtime.ui.nowPlaying?.playing != true) media.playPause()
        KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> if (!down) media.pause()
        KeyEvent.KEYCODE_MEDIA_NEXT -> if (!down) media.next()
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (!down) media.previous()
        KEYCODE_MEDIA -> if (!down) runtime.ui.app(runtime.ui.activeMediaAppId)?.let(runtime.actions::openApp)
        KEYCODE_NAVIGATION, KEYCODE_TURN_CARD -> if (!down) runtime.ui.app(runtime.ui.activeNavAppId)?.let(runtime.actions::openApp)
        // The car's dedicated Phone button opens the phone app; the Call/Endcall keys answer and hang up.
        KEYCODE_TEL -> if (!down) runtime.ui.app(CarRuntime.PHONE_ID)?.let(runtime.actions::openApp)
        KeyEvent.KEYCODE_CALL -> if (!down) { if (runtime.ui.call?.ringing == true) runtime.actions.answerCall() else runtime.ui.app(CarRuntime.PHONE_ID)?.let(runtime.actions::openApp) }
        KeyEvent.KEYCODE_ENDCALL -> if (!down) runtime.actions.endCall()
        // The Radio button hands the screen back to the car's own source (radio, media…), like "exit".
        KEYCODE_RADIO -> if (!down) exitToCar()
        else -> display?.dispatchKey(KeyEvent(if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code))
    }
}

/**
 * The car's Back key. A Compose BackHandler on the car screen (the media browser going up a
 * folder) comes first, as it would for the phone's own Back; then the runtime's back stack.
 * The assistant overlay closes before anything under it handles Back.
 */
internal fun CarSession.back() {
    if (runtime.ui.assistantAppId == null && display?.back() == true) return
    runtime.back()
}
