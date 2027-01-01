// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.view.KeyEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import net.prototux.aare.R
import kotlin.math.abs

/**
 * System L-154 (01.01.2027: "dass die YouTube-App nativ im System läuft und wir nicht die Android-Oberfläche übernehmen.
 * Eher so wie bei Apple TV oder in TV-Apps von LG, Samsung"; O-050, way b): apps made for a television in the cinema. They
 * have a start icon for televisions only and are operated by a remote's keys, not by touch - Mate is that remote.
 */
internal object TvApps {
    /** Made for a television: a start icon there ([Intent.CATEGORY_LEANBACK_LAUNCHER]) and none for the tablet. */
    fun isTv(pm: PackageManager, pkg: String): Boolean =
        pkg in starts(pm, Intent.CATEGORY_LEANBACK_LAUNCHER, pkg) && pkg !in starts(pm, Intent.CATEGORY_LAUNCHER, pkg)

    /** Every app that can be started: with an icon for the tablet or for a television. */
    fun launchable(pm: PackageManager): List<String> =
        (starts(pm, Intent.CATEGORY_LAUNCHER) + starts(pm, Intent.CATEGORY_LEANBACK_LAUNCHER)).distinct()

    /** The apps made for a television only, all at once: for a list of every app ([label]). */
    fun tvOnly(pm: PackageManager): Set<String> =
        starts(pm, Intent.CATEGORY_LEANBACK_LAUNCHER).toSet() - starts(pm, Intent.CATEGORY_LAUNCHER).toSet()

    /** The app's name, a television app's ([tv]) marked as one: YouTube's two apps have much the same name. */
    fun label(c: Context, info: ApplicationInfo, tv: Boolean = isTv(c.packageManager, info.packageName)): String {
        val name = c.packageManager.getApplicationLabel(info).toString()
        return if (tv && !TV.containsMatchIn(name)) c.getString(R.string.cinema_tv_app, name) else name
    }

    private fun starts(pm: PackageManager, category: String, pkg: String? = null): List<String> = runCatching {
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(pkg), 0).mapNotNull { it.activityInfo?.packageName }
    }.getOrDefault(emptyList())

    private val TV = Regex("\\bTV\\b", RegexOption.IGNORE_CASE)

    // ------------------------------------------------------------ what a tap means, kept per app

    /** A tap goes to the app as a touch where the finger is; otherwise it is the remote's OK (the start: every TV app knows it). */
    fun touches(c: Context, pkg: String): Boolean = prefs(c).getBoolean("tap_touch:$pkg", false)
    fun setTouches(c: Context, pkg: String, on: Boolean) = prefs(c).edit().putBoolean("tap_touch:$pkg", on).apply()
    private fun prefs(c: Context) = c.getSharedPreferences("mate_cinema", Context.MODE_PRIVATE)
}

/** Where a television app's picture lies on a [width] x [height] display: 16:9, as large as it fits, in the middle. */
internal class TvPicture(width: Int, height: Int) {
    val w: Int = minOf(width.toFloat(), height * CINEMA_ASPECT).toInt()
    val h: Int = minOf(height.toFloat(), width / CINEMA_ASPECT).toInt()
    val left: Float = (width - w) / 2f
    val top: Float = (height - h) / 2f

    /** The finger's place ([at], on the screen) on the app's own display, [displayW] x [displayH]: that keeps the size it was started with. */
    fun onDisplay(at: Offset, displayW: Int, displayH: Int): Offset =
        Offset((at.x - left) * displayW / w.coerceAtLeast(1), (at.y - top) * displayH / h.coerceAtLeast(1))

    /** The finger is on the picture, not on the black beside it. */
    fun has(at: Offset): Boolean = at.x >= left && at.x < left + w && at.y >= top && at.y < top + h
}

/** The size of a television app's own display, drawn [heightPx] high: never below [TV_MIN_HEIGHT] - started in the small field it stays sharp when it is made large. */
internal fun tvDisplaySize(heightPx: Int): Pair<Int, Int> = heightPx.coerceAtLeast(TV_MIN_HEIGHT).let { h -> (h * CINEMA_ASPECT).toInt() to h }
private const val TV_MIN_HEIGHT = 720

/** A finger lying still on a television app is the long OK after this: twice the tablet's own time, for the car's slower screen. */
internal const val TV_HOLD_MS = 800L

/** The density a television app expects: its picture is 540 dp high on every television (960 x 540). */
internal fun tvDpi(heightPx: Int): Int = (heightPx * 160f / 540f).toInt().coerceAtLeast(120)

/**
 * A finger drawn over the screen as a remote's arrow keys: one key for each [step] of the way, in the direction of the
 * finger - the mark goes where the finger goes, and in a film to the right is forward.
 */
internal class TvRemote(private val step: Float, start: Offset) {
    private var from = start
    /** The finger went far enough for a key: no tap any more. */
    var moved = false
        private set

    /** Drawn, though not far enough for a key yet: neither a tap nor a finger held still. */
    fun drawn(to: Offset): Boolean = maxOf(abs(to.x - from.x), abs(to.y - from.y)) >= step * FLICK

    /** A short flick, let go at [to] before the first key's way: one key all the same. Null: a tap. */
    fun flick(to: Offset): Int? = if (moved || !drawn(to)) null else towards(to.x - from.x, to.y - from.y)

    private fun towards(dx: Float, dy: Float): Int = when {
        abs(dx) >= abs(dy) -> if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        else -> if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
    }

    fun move(to: Offset): List<Int> {
        val keys = ArrayList<Int>()
        while (true) {
            val dx = to.x - from.x
            val dy = to.y - from.y
            if (maxOf(abs(dx), abs(dy)) < step) return keys
            moved = true
            keys += towards(dx, dy)
            // along the way the finger takes most; what it strayed to the side does not add up to a key of its own
            from = if (abs(dx) >= abs(dy)) Offset(from.x + if (dx > 0) step else -step, to.y)
                else Offset(to.x, from.y + if (dy > 0) step else -step)
        }
    }

    private companion object {
        /** From this part of a key's way on the finger is drawn, not laid on. */
        const val FLICK = 0.4f
    }
}

/**
 * The touches over a television app: a swipe gives arrow keys ([key]), a tap [press]es and lets go, a finger held presses
 * until it is lifted (the remote's long OK: an entry's menu). [step]: the way for one key, in pixels.
 *
 * The car's screen reports touches later and less often than a tablet's own (01.01.2027: "dass das Car-Touchscreen ein wenig
 * langsamer ist als ein natives Touchscreen"): a finger counts as held only after [TV_HOLD_MS], and a fast swipe of which
 * only the start and the end arrive counts its whole way.
 */
internal suspend fun PointerInputScope.tvRemote(step: () -> Float, key: (Int) -> Unit, press: (down: Boolean, at: Offset) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    down.consume()
    val remote = TvRemote(step(), down.position)
    val holdAt = down.uptimeMillis + TV_HOLD_MS
    var now = down.uptimeMillis
    var at = down.position
    var held = false
    try {
        while (true) {
            // a slow swipe is not a finger held: the long OK only while it lies still
            val event = if (held || remote.moved || remote.drawn(at)) awaitPointerEvent() else withTimeoutOrNull((holdAt - now).coerceAtLeast(1)) { awaitPointerEvent() }
            if (event == null) { held = true; press(true, down.position); continue }
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            change.consume()
            now = change.uptimeMillis
            at = change.position
            // the end's place too: it may be the first report after the start
            if (!held) remote.move(at).forEach(key)
            if (!change.pressed) {
                val flick = remote.flick(at)
                if (held || remote.moved) Unit
                else if (flick != null) key(flick)
                else { press(true, down.position); press(false, down.position) }
                break
            }
        }
    } finally {
        if (held) press(false, down.position)
    }
}
