// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.ui.car

import android.graphics.SurfaceTexture
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.SpaceDashboard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.idmate.mate.shell.BlackPicture
import app.idmate.mate.shell.CINEMA_ASPECT
import app.idmate.mate.shell.ProtectedHint
import app.idmate.mate.shell.TvApps
import app.idmate.mate.shell.TvPicture
import app.idmate.mate.shell.tvDisplaySize
import app.idmate.mate.shell.tvDpi
import app.idmate.mate.shell.tvRemote
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import net.prototux.aare.host.CarRuntime
import net.prototux.aare.launch.AppLauncher
import net.prototux.aare.media.Placeholder

/**
 * Hosts an ordinary phone app on the car screen (NewPipe, an emulator, a browser app…). A
 * [TextureView] gives its surface to the privileged [AppLauncher], which puts a virtual display
 * there, launches [packageName] on it, and receives the car's touches we forward.
 *
 * Not an Android Auto app, so — like the phone-screen mirror — it is paused while driving. The
 * privileged core is device-tested; here it just wires the surface, touches and lifecycle.
 */
@Composable
internal fun StandaloneAppScreen(runtime: CarRuntime, driving: Boolean, packageName: String, modifier: Modifier) {
    val context = LocalContext.current
    val launcher = remember(packageName) { AppLauncher(context) }
    var started by remember(packageName) { mutableStateOf(false) }
    // System L-116: the start refused - said so, with the way back, not "starting" for ever
    var failed by remember(packageName) { mutableStateOf(false) }
    // System L-116 ("mit dem Zurückpfeil aus einer App rausgehen … man kommt nicht in das Menü zurück … lange auf den
    // Zurückpfeil drücken, dass er die dann schließt"): back to the menu the app was opened from - the cinema's, else the
    // Apps; leaving takes the app's display down, and the app with it (its content goes with the display)
    val cinemaMenu = LocalCinemaMenu.current
    // System L-141, L-142: shown in a field beside the other areas - operated there, Mate's bar stays, the shell draws the
    // field's own keys
    val mini = LocalCinemaMini.current
    val miniNow = androidx.compose.runtime.rememberUpdatedState(mini)
    // System L-154: an app made for a television - its picture 16:9 at a television's density, operated as by a remote:
    // a swipe is the arrow keys, a tap OK (or, chosen on the rail, a touch where the finger is)
    val tv = remember(packageName) { TvApps.isTv(context.packageManager, packageName) }
    var tapTouches by remember(packageName) { mutableStateOf(TvApps.touches(context, packageName)) }
    fun dpi(h: Int) = if (tv) tvDpi(h) else cinemaDpi(runtime.appDensityDpi)
    // a television app's display keeps the size it was started with, the picture is only drawn larger or smaller: a new
    // size means a new density, and with it many apps start their screen - and the film - anew
    val tvDisplay = remember(packageName) { IntArray(2) }
    // System L-155: the app keeps its film from Mate's display (Prime Video and the like): said so instead of a black screen
    var hidden by remember(packageName) { mutableStateOf(false) }
    val picture = remember(packageName) { arrayOfNulls<TextureView>(1) }
    androidx.compose.runtime.LaunchedEffect(packageName, started) {
        hidden = false
        if (started) BlackPicture.watch({ picture[0] }) { on ->
            hidden = on
            net.prototux.aare.DiagLog.add("cinema: $packageName - " + (if (on) "sound but a black picture: the app shows its film on the tablet's own screen only" else "the picture is seen again"), area = "CAR")
        }
    }
    val leave: () -> Unit = { cinemaMenu?.invoke() ?: run { runtime.ui.screen = CarScreen.Launcher } }
    // left (onDispose): a connect still waiting in its thread must not start a display nobody stops
    val cancelled = remember(packageName) { java.util.concurrent.atomic.AtomicBoolean(false) }
    // the starts one after the other: a late start of an earlier texture never overtakes a newer one (its stop would end
    // the newer display - the host has one display only)
    val starter = remember(packageName) { java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "cinema-start").apply { isDaemon = true } } }

    DisposableEffect(packageName) {
        // Hardware / head-unit Back goes to the launched app.
        // no app shown (not started, refused): back to the menu
        val back: () -> Boolean = {
            if (miniNow.value) false
            else if (!started) { leave(); true }
            else {
                val t = android.os.SystemClock.uptimeMillis()
                launcher.key(t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)
                launcher.key(t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)
                launcher.connected
            }
        }
        runtime.screenBack = back
        // the tablet kept awake while the cinema shows an app (22.11.2026: "Wenn das Tablet ausgeht, bricht auch die
        // Verbindung zur YouTube-App ab"): its screen going dark puts every display to sleep, the app's own too - dimmed,
        // not off; only while parked, the cinema's condition anyway
        @Suppress("DEPRECATION")
        val awake = (context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
            .newWakeLock(android.os.PowerManager.SCREEN_DIM_WAKE_LOCK or android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP, "mate:cinema")
            .apply { setReferenceCounted(false); runCatching { acquire(4 * 3600_000L) } }
        net.prototux.aare.DiagLog.add("cinema: $packageName - the tablet kept awake while it shows", area = "CAR")
        // System I-175: Mate makes room before the app comes in front of it
        app.idmate.mate.core.Memory.before(context.applicationContext, "the app $packageName is shown in the car")
        onDispose {
            if (runtime.screenBack === back) runtime.screenBack = null
            app.idmate.mate.core.Memory.note(context.applicationContext, "the app $packageName left")
            runCatching { if (awake.isHeld) awake.release() }
            cancelled.set(true)
            // what is queued still runs, sees [cancelled] and starts nothing
            starter.shutdown()
            launcher.release()
        }
    }

    // the app's picture ends above Mate's controls (22.11.2026: "dass die Bedienleiste der YouTube-App unter dem
    // Bedienfeld unserer Mate-App ist"): its display is made the height left over, its own bar stays in sight
    val covered = net.prototux.aare.host.templates.LocalCarBottomInset.current
    // System L-124: the keys beside Mate's bar (the shell draws them) - back in the app (held: closed, to the menu), the
    // cinema's menu, Android's home and recent apps (gestures from the screen's edge do not reach the app)
    fun press(code: Int) { val t = android.os.SystemClock.uptimeMillis(); launcher.key(t, KeyEvent.ACTION_DOWN, code); launcher.key(t, KeyEvent.ACTION_UP, code) }
    DisposableEffect(packageName, mini) {
        if (!mini) CinemaControls.set(CinemaControls.Keys(
            back = { if (!started) leave() else press(KeyEvent.KEYCODE_BACK) }, backHeld = leave, apps = leave,
            home = { if (started) press(KeyEvent.KEYCODE_HOME) }, recents = { if (started) press(KeyEvent.KEYCODE_APP_SWITCH) },
            tv = if (!tv) null else CinemaControls.Tv(playPause = { if (started) press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                tapTouches = { tapTouches }, toggleTap = { tapTouches = !tapTouches; TvApps.setTouches(context, packageName, tapTouches) })))
        else CinemaControls.setPane { if (started) press(KeyEvent.KEYCODE_BACK) }
        onDispose { CinemaControls.clear() }
    }
    // hidden after a while without a touch only while the app plays (not while it starts, failed or is held for driving)
    androidx.compose.runtime.SideEffect { CinemaControls.mayHide = started && !failed && !driving && !mini }
    // every touch anywhere brings the controls back: watched by the shell over the whole car screen (System L-125)
    Box(modifier.background(Color.Black)) {
        if (!driving) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        picture[0] = this
                        // the surface on this view's texture, one for its whole life; gone with the texture
                        var surface: Surface? = null
                        // one flag per texture: a start still waiting for an earlier texture of this view stays stopped
                        var alive = java.util.concurrent.atomic.AtomicBoolean(false)
                        val main = android.os.Handler(android.os.Looper.getMainLooper())
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                val sf = Surface(st).also { surface = it }
                                val live = java.util.concurrent.atomic.AtomicBoolean(true).also { alive = it }
                                val (dw, dh) = if (tv) tvDisplaySize(h) else w to h
                                if (tv) { tvDisplay[0] = dw; tvDisplay[1] = dh; st.setDefaultBufferSize(dw, dh) }
                                // connect() blocks (binds Shizuku), so do it off the main thread.
                                starter.execute {
                                    if (launcher.connect() && live.get() && !cancelled.get()) {
                                        var id = launcher.start(sf, dw, dh, dpi(dh), packageName)
                                        // System I-149: refused at once (the surface not quite ready, the tablet's screen just woken):
                                        // once more after a moment, with what Android said the first time in the log
                                        if (id < 0 && live.get() && !cancelled.get()) {
                                            net.prototux.aare.DiagLog.add("cinema: $packageName - first try refused: " + launcher.report().ifEmpty { "no display" } + " - trying again", area = "CAR")
                                            Thread.sleep(RETRY_MS)
                                            if (live.get() && !cancelled.get()) id = launcher.start(sf, dw, dh, dpi(dh), packageName)
                                        }
                                        // gone while it started: stopped at once
                                        if (id >= 0 && (!live.get() || cancelled.get())) { launcher.stop(); return@execute }
                                        main.post { started = id >= 0; failed = id < 0 }
                                        net.prototux.aare.DiagLog.add("cinema: $packageName - " + (if (id >= 0) launcher.report() else "not started: " + launcher.report().ifEmpty { "no display" }), area = "CAR")
                                    }
                                }
                            }
                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                // the view has just given the texture its own new size: back to the display's
                                if (tv) { st.setDefaultBufferSize(tvDisplay[0], tvDisplay[1]); return }
                                val sf = surface ?: Surface(st).also { surface = it }
                                launcher.resize(sf, w, h, dpi(h))
                                // System I-179: the app's display in the field has the video's shape - to see it in the log
                                net.prototux.aare.DiagLog.add("cinema: $packageName - display now ${w}x$h", area = "CAR")
                            }
                            // the view gone (driving, another area): its display stopped, not left drawing into a dead surface
                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                alive.set(false)
                                launcher.stop()
                                started = false
                                surface?.release()
                                surface = null
                                return true
                            }
                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                        }
                    }
                },
                modifier = Modifier.fillMaxSize().padding(bottom = covered).then(if (tv) Modifier.wrapContentSize().aspectRatio(CINEMA_ASPECT) else Modifier),
            )
            // System L-154: the whole screen is the remote, the black beside the picture too
            if (tv) Box(Modifier.fillMaxSize().padding(bottom = covered).pointerInput(packageName) {
                var downAt = 0L
                tvRemote(step = { size.height * if (miniNow.value) TV_STEP_SMALL else TV_STEP }, key = { if (started) press(it) }) { down, at ->
                    val t = android.os.SystemClock.uptimeMillis()
                    if (down) downAt = t
                    val picture = TvPicture(size.width, size.height)
                    val p = picture.onDisplay(at, tvDisplay[0], tvDisplay[1])
                    if (!started || tapTouches && !picture.has(at)) Unit
                    else if (!tapTouches) launcher.key(t, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)
                    else launcher.touch(downAt, t, if (down) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP, p.x, p.y, 0)
                }
            })
            // Forward the car's touches to the launched app's display (single pointer for now).
            else Box(Modifier.fillMaxSize().padding(bottom = covered).pointerInput(packageName) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val t0 = down.uptimeMillis
                    launcher.touch(t0, t0, MotionEvent.ACTION_DOWN, down.position.x, down.position.y, 0)
                    down.consume()
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.pressed) {
                            launcher.touch(t0, change.uptimeMillis, MotionEvent.ACTION_MOVE, change.position.x, change.position.y, 0)
                        } else {
                            launcher.touch(t0, change.uptimeMillis, MotionEvent.ACTION_UP, change.position.x, change.position.y, 0)
                            change.consume()
                            break
                        }
                        change.consume()
                    }
                }
            })
            if (failed) Placeholder(stringResource(R.string.standalone_failed), loading = false)
            else if (!started) Placeholder(stringResource(R.string.standalone_starting), loading = true)
            else if (hidden) ProtectedHint(mini)
            // On-screen keys (19.11.2026: "weil ich habe ja keine On-Screen-Tasten"): since System L-124/L-125 in the shell's rail
            // at the driver's side (CinemaControls) - the app's back (held: the app closed), the menu, Android's keys
                } else {
            Placeholder(stringResource(R.string.standalone_paused_driving), loading = false, icon = Icons.Rounded.PauseCircle)
        }
    }
}

/** System L-141, L-142: the app is shown in its field beside the other areas (the shell's CinemaFloat). */
internal val LocalCinemaMini = androidx.compose.runtime.compositionLocalOf { false }

/** The cinema's app menu, given by the shell that shows the app (null: no menu). */
internal val LocalCinemaMenu = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }

/** A round key over the app: half see-through, so the app stays visible beneath. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun CinemaKey(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Box(Modifier.size(64.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color.Black.copy(alpha = 0.55f))
        .combinedClickable(onClick = onClick, onLongClick = onLongClick), contentAlignment = Alignment.Center) {
        androidx.compose.material3.Icon(icon, label, tint = Color.White, modifier = Modifier.size(32.dp))
    }
}


/**
 * The cinema's apps larger than the car's own (22.11.2026: "dass die Bedienung sehr schwierig ist in dem Kinomodus … ob
 * wir die Auflösung dafür ändern müssen"): at the car's 183 dpi YouTube saw a 1678 dp wide tablet and drew everything
 * small; 1.4 times the density gives it about 1200 dp - its phone-and-tablet layout with larger controls.
 */
private fun cinemaDpi(appDpi: Int): Int = (appDpi * 1.4f).toInt()

/**
 * System L-154: the finger's way for one arrow key, of the picture's height; more in the small field beside the map. Not
 * too short: the car shows the mark moving a moment after the finger, a swipe should not run past the entry meant.
 */
private const val TV_STEP = 0.14f
private const val TV_STEP_SMALL = 0.24f

/** I-149: the second try at a refused display, after this. */
private const val RETRY_MS = 800L

/**
 * System L-124 (29.11.2026: "Für den Kinomodus wäre hilfreich, wenn der Zurück- und App-Button, der oben links angezeigt
 * wird, nach unten zu den anderen Bedienelementen wandert, nicht da rein, aber daneben, und daneben die Android-Buttons,
 * damit ich in den Apps navigieren kann, weil Swipe zur Seite nicht übertragen wird. Alle Buttons nach 5 Sekunden
 * ausgeblendet, wenn keine Eingaben auf dem Display passieren - sie müssen 100-prozentig wiederkommen"): the cinema's keys
 * for the shell to draw beside the bar, and whether the bar and the keys are shown - hidden [HIDE_MS] after the last
 * touch while the app plays, back with any touch anywhere.
 */
internal object CinemaControls {
    /** [tv]: an app made for a television (System L-154) - its keys in the place of Android's home and recent apps. */
    class Keys(val back: () -> Unit, val backHeld: () -> Unit, val apps: () -> Unit, val home: () -> Unit, val recents: () -> Unit, val tv: Tv? = null)
    /** Play and pause, and what a tap means: OK, or a touch where the finger is ([tapTouches]). */
    class Tv(val playPause: () -> Unit, val tapTouches: () -> Boolean, val toggleTap: () -> Unit)
    val keys = androidx.compose.runtime.mutableStateOf<Keys?>(null)
    val shown = androidx.compose.runtime.mutableStateOf(true)
    /** System L-142: the app's back key while it is shown in its field beside another area (the full keys are [keys]). */
    val pane = androidx.compose.runtime.mutableStateOf<(() -> Unit)?>(null)
    fun setPane(back: () -> Unit): Boolean = main.post { pane.value = back }
    @Volatile var mayHide = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val hide: Runnable = Runnable { if (keys.value != null && mayHide) shown.value = false else touched() }

    /** The keys of the app shown now; after a [clear] still on its way (both in the main thread's order). */
    fun set(k: Keys): Boolean = main.post { keys.value = k; touched() }

    /** A touch: shown, and hidden again [HIDE_MS] after the last one. Any thread. */
    fun touched(): Boolean = main.post { if (!shown.value) shown.value = true; main.removeCallbacks(hide); main.postDelayed(hide, HIDE_MS) }

    /** The cinema left: the bar always shown again. */
    fun clear(): Boolean = main.post { keys.value = null; pane.value = null; shown.value = true; mayHide = false; main.removeCallbacks(hide) }

    const val HIDE_MS = 5_000L
}
