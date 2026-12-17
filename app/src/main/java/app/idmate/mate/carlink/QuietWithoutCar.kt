// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

import net.prototux.aare.notify.CarNotificationListener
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
import net.prototux.aare.car.Calls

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

    /** The car went (any thread): all players paused, and kept so while it is away; calls as set (O-043). */
    fun carGone(context: Context) = main.post {
        val c = context.applicationContext; app = c
        pauseAll(c, "the car went")
        watch(c)
        val s = net.prototux.aare.Settings(c)
        if (s.muteCallsWithoutCar) muteRing(c)
        // a car that comes straight back (a dropped link) keeps the call: ended only once it stays away
        if (s.endCallWhenCarGone) { main.removeCallbacks(endCall); main.postDelayed(endCall, END_CALL_AFTER_MS) }
    }

    /** The car is back (any thread): the tablet's sound goes to it again, nothing is held back. */
    fun carBack(context: Context) = main.post {
        val c = context.applicationContext; app = c
        main.removeCallbacks(endCall)
        unwatch(c)
        unmuteRing(c)
    }

    /** A call going on once the car stayed away [END_CALL_AFTER_MS]: ended (the tablet sits in the seat pocket). */
    private val endCall = Runnable {
        val c = app ?: return@Runnable
        if (!net.prototux.aare.Settings(c).endCallWhenCarGone) return@Runnable
        if (c.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) != android.content.pm.PackageManager.PERMISSION_GRANTED) return@Runnable
        val inCall = try {
            c.getSystemService(android.telecom.TelecomManager::class.java)?.isInCall == true
        } catch (_: SecurityException) {
            // Permission may have been revoked since the disconnect.
            return@Runnable
        }
        if (!inCall) return@Runnable
        Calls.end(c)
        net.prototux.aare.DiagLog.add("quiet without the car: the call going on was ended (the car stayed away)")
    }

    private fun ringPrefs(c: Context) = c.getSharedPreferences("quiet_without_car", Context.MODE_PRIVATE)

    /** The ring muted (needs the access to "Nicht stören"); noted, so only Mate's own mute is undone. */
    private fun muteRing(c: Context) {
        val am = c.getSystemService(android.media.AudioManager::class.java) ?: return
        if (am.isStreamMute(android.media.AudioManager.STREAM_RING)) return
        if (!accessGranted(c)) { net.prototux.aare.DiagLog.add("quiet without the car: ring not muted - no access to Do Not Disturb"); return }
        runCatching { am.adjustStreamVolume(android.media.AudioManager.STREAM_RING, android.media.AudioManager.ADJUST_MUTE, 0) }
            .onSuccess { ringPrefs(c).edit().putBoolean("muted", true).apply(); net.prototux.aare.DiagLog.add("quiet without the car: ring muted") }
            .onFailure { net.prototux.aare.DiagLog.add("quiet without the car: muting the ring failed: ${it.message ?: it}") }
    }

    private fun unmuteRing(c: Context) {
        if (!ringPrefs(c).getBoolean("muted", false)) return
        val am = c.getSystemService(android.media.AudioManager::class.java) ?: return
        runCatching { am.adjustStreamVolume(android.media.AudioManager.STREAM_RING, android.media.AudioManager.ADJUST_UNMUTE, 0) }
        ringPrefs(c).edit().putBoolean("muted", false).apply()
        net.prototux.aare.DiagLog.add("quiet without the car: ring back on (the car is there)")
    }

    /** Whether Mate may change the ring (the access to "Nicht stören"). */
    fun accessGranted(c: Context) = c.getSystemService(android.app.NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true

    /** A dropped link that comes back within this keeps the call. */
    private const val END_CALL_AFTER_MS = 15_000L

    private fun component(c: Context) = ComponentName(c, CarNotificationListener::class.java)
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
