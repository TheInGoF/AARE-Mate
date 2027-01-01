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

    /** The app's name, a television app's marked as one: YouTube's two apps have much the same name. */
    fun label(c: Context, info: ApplicationInfo): String {
        val name = c.packageManager.getApplicationLabel(info).toString()
        return if (isTv(c.packageManager, info.packageName) && !TV.containsMatchIn(name)) c.getString(R.string.cinema_tv_app, name) else name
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
}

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

    fun move(to: Offset): List<Int> {
        val keys = ArrayList<Int>()
        while (true) {
            val dx = to.x - from.x
            val dy = to.y - from.y
            if (maxOf(abs(dx), abs(dy)) < step) return keys
            moved = true
            // along the way the finger takes most; what it strayed to the side does not add up to a key of its own
            if (abs(dx) >= abs(dy)) {
                keys += if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                from = Offset(from.x + if (dx > 0) step else -step, to.y)
            } else {
                keys += if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                from = Offset(to.x, from.y + if (dy > 0) step else -step)
            }
        }
    }
}

/**
 * The touches over a television app: a swipe gives arrow keys ([key]), a tap [press]es and lets go, a finger held presses
 * until it is lifted (the remote's long OK: an entry's menu). [step]: the way for one key, in pixels.
 */
internal suspend fun PointerInputScope.tvRemote(step: () -> Float, key: (Int) -> Unit, press: (down: Boolean, at: Offset) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    down.consume()
    val remote = TvRemote(step(), down.position)
    val holdAt = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
    var now = down.uptimeMillis
    var held = false
    try {
        while (true) {
            val event = if (held || remote.moved) awaitPointerEvent() else withTimeoutOrNull((holdAt - now).coerceAtLeast(1)) { awaitPointerEvent() }
            if (event == null) { held = true; press(true, down.position); continue }
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            change.consume()
            now = change.uptimeMillis
            if (!change.pressed) {
                if (!held && !remote.moved) { press(true, down.position); press(false, down.position) }
                break
            }
            if (!held) remote.move(change.position).forEach(key)
        }
    } finally {
        if (held) press(false, down.position)
    }
}
