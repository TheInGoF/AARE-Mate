// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.car

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.PowerManager

/**
 * System I-157 (29.11.2026: "wenn man telefoniert hat … die Musik auf dem Tablet weiter abspielt und Telefonate weiter
 * abspielt, wenn Android Auto nicht mehr verbunden ist. Wenn Android Auto nicht verbunden ist, dann sollte das Tablet
 * ruhig bleiben und sich nicht leer machen im Hintergrund. Ich bin grade im Auto eingestiegen und da lief die Musik aufm
 * Tablet noch"): without the car the tablet stays silent. When the car goes, every player is paused - also one held only
 * for a call, which starts again on its own once the call is over, then on the tablet's speaker. While no car is there,
 * a player that starts with the screen off is paused again, and the screen going off pauses what plays. With the screen
 * on the driver may play on the tablet on purpose.
 */
internal object QuietWithoutCar {
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var sessions: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private val watched = HashMap<MediaController, MediaController.Callback>()
    private var screen: BroadcastReceiver? = null

    /** The car went (any thread): all players paused, and kept so while it is away. */
    fun carGone(context: Context) = main.post {
        val c = context.applicationContext; app = c
        pauseAll(c, "the car went")
        watch(c)
    }

    /** The car is back (any thread): the tablet's sound goes to it again, nothing is held back. */
    fun carBack(context: Context) = main.post { unwatch(context.applicationContext) }

    private fun component(c: Context) = ComponentName(c, "net.prototux.aare.notify.CarNotificationListener")
    private fun manager(c: Context) = c.getSystemService(MediaSessionManager::class.java)
    private fun screenOn(c: Context) = c.getSystemService(PowerManager::class.java)?.isInteractive == true

    private fun pauseAll(c: Context, why: String) {
        val ctls = runCatching { manager(c).getActiveSessions(component(c)) }.getOrNull().orEmpty()
        // paused or held for a call alike: a pause makes a held one stay so when the call ends
        for (ctl in ctls) {
            val st = ctl.playbackState?.state
            if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_PAUSED || st == PlaybackState.STATE_BUFFERING) {
                runCatching { ctl.transportControls.pause() }
                if (st != PlaybackState.STATE_PAUSED) net.prototux.aare.DiagLog.add("quiet without the car: ${ctl.packageName} paused ($why)")
            }
        }
    }

    private fun watch(c: Context) {
        if (sessions != null) return
        val l = MediaSessionManager.OnActiveSessionsChangedListener { list -> follow(c, list.orEmpty()) }
        runCatching { manager(c).addOnActiveSessionsChangedListener(l, component(c), main) }.onFailure { return }
        sessions = l
        follow(c, runCatching { manager(c).getActiveSessions(component(c)) }.getOrNull().orEmpty())
        screen = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) { if (i.action == Intent.ACTION_SCREEN_OFF) pauseAll(c, "the screen went off") }
        }.also { runCatching { c.registerReceiver(it, IntentFilter(Intent.ACTION_SCREEN_OFF)) } }
    }

    /** Each player seen: one that starts while the screen is off is paused again. */
    private fun follow(c: Context, list: List<MediaController>) {
        val now = list.map { it.sessionToken }.toSet()
        watched.keys.filter { it.sessionToken !in now }.forEach { ctl -> watched.remove(ctl)?.let { runCatching { ctl.unregisterCallback(it) } } }
        for (ctl in list) {
            if (watched.keys.any { it.sessionToken == ctl.sessionToken }) continue
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    if (state?.state == PlaybackState.STATE_PLAYING && !screenOn(c)) {
                        runCatching { ctl.transportControls.pause() }
                        net.prototux.aare.DiagLog.add("quiet without the car: ${ctl.packageName} started with the screen off - paused")
                    }
                }
            }
            runCatching { ctl.registerCallback(cb, main) }.onSuccess { watched[ctl] = cb }
        }
    }

    private fun unwatch(c: Context) {
        sessions?.let { runCatching { manager(c).removeOnActiveSessionsChangedListener(it) } }; sessions = null
        watched.forEach { (ctl, cb) -> runCatching { ctl.unregisterCallback(cb) } }; watched.clear()
        screen?.let { runCatching { c.unregisterReceiver(it) } }; screen = null
    }
}
