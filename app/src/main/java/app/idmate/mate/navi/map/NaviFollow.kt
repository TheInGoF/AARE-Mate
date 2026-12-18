// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The map is free until the last real gesture has been idle for six seconds during guidance. */
internal class NaviFollow {
    var following by mutableStateOf(true)
        private set
    private var resumeAt = 0L
    private var animation: Job? = null
    private var started = 0L
    val returning get() = animation != null

    /** Repeated camera notifications are not a second touch. Only actual fingers extend a pause. */
    fun gestureStarted(now: Long) {
        if (following) pause(now)
    }

    fun pause(now: Long, delayMs: Long = RESUME_FOLLOW_MS) {
        val old = animation
        animation = null
        old?.cancel()
        following = false
        resumeAt = now + delayMs
    }

    fun recenter() { resumeAt = 0L }

    /** Called only by the guidance loop. A hung map animation must never disable following for good. */
    fun due(now: Long): Boolean {
        if (returning && now - started >= RETURN_MAX_MS) {
            val old = animation
            animation = null
            old?.cancel()
            following = true
        }
        return !following && !returning && now >= resumeAt
    }

    fun glide(scope: CoroutineScope, now: Long, move: suspend () -> Unit) {
        if (returning) return
        started = now
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                withTimeoutOrNull(RETURN_MAX_MS) { move() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Map replaced while animating. The next update will set the position directly.
            } finally {
                // A gesture or a new panel may have interrupted this glide and started another one.
                if (animation === coroutineContext[Job]) {
                    animation = null
                    following = true
                }
            }
        }
        animation = job
        job.start()
    }
}

/**
 * MapLibre can keep reporting a moving GESTURE even after the last finger is up. Observe the actual
 * pan/pinch and release on the map only, before its Android view consumes them. No events consumed here.
 */
internal fun Modifier.observeMapGestures(follow: NaviFollow) = pointerInput(follow) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var moved = false
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!moved) moved = event.changes.size > 1 || event.changes.any {
                    (it.position - down.position).getDistance() > viewConfiguration.touchSlop
                }
                if (moved && event.changes.any { it.pressed }) follow.pause(SystemClock.uptimeMillis())
            } while (event.changes.any { it.pressed })
        } finally {
            if (moved) follow.pause(SystemClock.uptimeMillis())
        }
    }
}
