// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.launch

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.util.Log
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import app.idmate.mate.core.HiddenApi
import kotlin.system.exitProcess

/**
 * Puts an ordinary phone app on the car screen, from a process with adb-level (Shizuku) rights. It
 * creates a virtual display that renders into the car screen's [Surface], launches the chosen app
 * there, and injects the car's touches and keys into that display.
 *
 * DEVICE-TESTED, NOT verified here: creating a display an arbitrary app can run on
 * (VIRTUAL_DISPLAY_FLAG_TRUSTED and friends) and injecting input into it use hidden framework APIs
 * whose exact shape and permission requirements vary by Android version and by the uid Shizuku
 * runs it as. Everything is wrapped so a failure logs and degrades rather than
 * crashing, but the privileged path WILL need on-device iteration. This is the scrcpy approach,
 * adapted to feed AARE's car screen.
 */
class LaunchHostService : ILaunchHost.Stub {
    private val injectedContext: Context?
    @Volatile private var display: VirtualDisplay? = null
    @Volatile private var displayId: Int = -1

    constructor() : this(null)

    /** Shizuku passes a Context when the service has this constructor; without one the system context is used. */
    constructor(context: Context?) {
        this.injectedContext = context
        exemptHiddenApis()
    }

    override fun start(surface: Surface, width: Int, height: Int, dpi: Int, packageName: String): Int {
        stop()
        val ctx = injectedContext ?: systemContext() ?: return -1
        // System I-149 (27.11.2026: the Claude app "öffnet nicht während der Fahrt" - "no display could be made", why not said):
        // Android's own words for each refusal go into the report, and the size and surface it was asked with
        failures.clear()
        val vd = createDisplay(ctx, surface, width, height, dpi) ?: run {
            lastReport = "no display could be made (${width}x$height, $dpi dpi, surface ${if (surface.isValid) "valid" else "not valid"}): " +
                failures.joinToString("; ").take(400)
            return -1
        }
        display = vd
        displayId = vd.display.displayId
        val how = launch(ctx, packageName, displayId)
        if (how == null) Log.w(TAG, "created display ${displayId} but could not launch $packageName on it")
        lastReport = "display $displayId ${width}x$height ${dpi} dpi, $usedAs, flags $usedFlags (${if (usedFlags and FLAG_TRUSTED != 0) "trusted" else "not trusted"}" +
            "${if (usedFlags and FLAG_SYSTEM_DECORATIONS != 0) ", keyboard and decorations" else ""}); app ${if (how == null) "not launched" else "launched by $how"}"
        // no app on it: said on the car's screen, not a black picture without a word (System L-154)
        if (how == null) { stop(); return -1 }
        return displayId
    }

    override fun resize(surface: Surface, width: Int, height: Int, dpi: Int) {
        val vd = display ?: return
        runCatching { vd.resize(width, height, dpi) }
        runCatching { vd.surface = surface }
    }

    override fun touch(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float, pointerId: Int) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        ev.source = SOURCE_TOUCHSCREEN
        setDisplayId(ev, displayId)
        inject(ev)
        ev.recycle()
    }

    override fun key(eventTime: Long, action: Int, keyCode: Int) {
        // the release tells when the key went down: an app tells a long press from a short one by it (System L-154)
        val down = if (action == KeyEvent.ACTION_DOWN) eventTime.also { keyDownAt[keyCode] = it } else keyDownAt.remove(keyCode) ?: eventTime
        val ev = KeyEvent(down, eventTime, action, keyCode, 0, 0, -1, 0, 0, SOURCE_KEYBOARD)
        setDisplayId(ev, displayId)
        inject(ev)
    }

    private val keyDownAt = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    @Volatile private var lastReport = ""
    private val failures = java.util.Collections.synchronizedList(ArrayList<String>())
    @Volatile private var usedFlags = 0

    override fun report(): String = lastReport

    override fun stop() {
        display?.let { runCatching { it.release() } }
        display = null
        displayId = -1
    }

    override fun destroy() {
        stop()
        exitProcess(0)
    }

    // ---------------------------------------------------------------- privileged plumbing (reflection)

    /** Build the virtual display. Trusted + its own display group lets an arbitrary app run and focus on it. */
    private fun createDisplay(ctx: Context, surface: Surface, w: Int, h: Int, dpi: Int): VirtualDisplay? {
        // System I-152 (27.11.2026, every kind refused: "SecurityException packageName must match the owner uid"): the
        // display service checks that the asking package belongs to the uid this process runs as (the shell's under adb,
        // none under root) - Mate's own name, which the context Shizuku hands over may carry, does not. First as it is
        // (it worked so on 22.11.), then in the name of this uid's own package
        val managers = listOfNotNull(ctx.getSystemService(DisplayManager::class.java)?.let { "as ${ctx.packageName}" to it }) +
            listOfNotNull(ownUidManager(ctx))
        for ((who, dm) in managers) {
            // Preferred flags for hosting a foreign app interactively; fall back to the plain public ones
            // if the framework rejects the hidden bits for this uid/version.
            // Every kind has its own content only: without that flag an empty display mirrors the tablet's screen - the cinema
            // showed the tablet's screen instead of the app at the car's size (19.11.2026: "Was wirklich ist, dass es einfach eine
            // Bildschirmspiegelung ist"). Best first: trusted with its own focus, keyboard and decorations, then less.
            for (flags in intArrayOf(FULL_FLAGS or FLAG_SYSTEM_DECORATIONS or ownFocus(), FULL_FLAGS or ownFocus(), FULL_FLAGS,
                    BASE_FLAGS or FLAG_TRUSTED, BASE_FLAGS)) {
                val vd = runCatching { dm.createVirtualDisplay("AARE app", w, h, dpi.coerceAtLeast(120), surface, flags) }
                    .onFailure { Log.w(TAG, "createVirtualDisplay($who, flags=$flags) failed: ${it.message}"); failures += "$who flags $flags: ${it.javaClass.simpleName} ${it.message}" }
                    .getOrNull()
                if (vd != null) { usedFlags = flags; usedAs = who; return vd }
                // the name refused: the other flags would be refused alike
                if (failures.lastOrNull()?.contains("owner uid") == true) break
            }
        }
        return null
    }

    @Volatile private var usedAs = ""

    /**
     * A DisplayManager asking in the name of the package of this process's uid ("com.android.shell" under adb): a context
     * of that package, else Mate's context under that name (DisplayManager's hidden constructor). Null where the name is
     * the same already or none is known (root: any name passes).
     */
    @SuppressLint("PrivateApi")
    private fun ownUidManager(ctx: Context): Pair<String, DisplayManager>? {
        val uid = android.os.Process.myUid()
        val pkg = runCatching { ctx.packageManager.getPackagesForUid(uid)?.firstOrNull() }.getOrNull()
            ?: if (uid == SHELL_UID) "com.android.shell" else return null
        if (pkg == ctx.packageName) return null
        runCatching { ctx.createPackageContext(pkg, 0).getSystemService(DisplayManager::class.java) }
            .onFailure { Log.w(TAG, "no context of $pkg: ${it.message}") }.getOrNull()?.let { return "as $pkg" to it }
        return runCatching {
            val named = object : android.content.ContextWrapper(ctx) {
                override fun getPackageName() = pkg
                override fun getOpPackageName() = pkg
            }
            val c = DisplayManager::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }
            "as $pkg (named)" to c.newInstance(named)
        }.onFailure { Log.w(TAG, "no DisplayManager as $pkg: ${it.message}") }.getOrNull()
    }

    /** Launch [pkg]'s main activity onto [onDisplay]; how it went ("the system", "am start"), null when not. */
    @SuppressLint("QueryPermissionsNeeded")
    private fun launch(ctx: Context, pkg: String, onDisplay: Int): String? {
        // System L-154: an app made for a television has a start icon only there
        val pm = ctx.packageManager
        val intent = (pm.getLaunchIntentForPackage(pkg) ?: pm.getLeanbackLaunchIntentForPackage(pkg))
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK) ?: return null
        val direct = runCatching {
            val opts = ActivityOptions.makeBasic().setLaunchDisplayId(onDisplay)
            ctx.startActivity(intent, opts.toBundle())
            true
        }.onFailure { Log.w(TAG, "startActivity($pkg) failed: ${it.message}") }.getOrDefault(false)
        if (direct) return "the system"
        // as the shell does it: "am start --display"
        val component = intent.component?.flattenToShortString() ?: return null
        return runCatching {
            val p = ProcessBuilder("am", "start", "--display", onDisplay.toString(), "-n", component).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            if (p.waitFor() == 0 && !Regex("(?m)^Error").containsMatchIn(out)) "am start" else { Log.w(TAG, "am start: $out"); null }
        }.getOrNull()
    }

    /** Inject one event into the launched app's display via InputManager's hidden injectInputEvent. */
    private fun inject(event: InputEvent) {
        runCatching {
            val im = inputManager ?: return
            val method = im.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            method.invoke(im, event, INJECT_INPUT_EVENT_MODE_ASYNC)
        }.onFailure { Log.w(TAG, "injectInputEvent failed: ${it.message}") }
    }

    /** InputManager.getInstance() (hidden; still the simplest handle that exposes injectInputEvent). */
    private val inputManager: Any? by lazy {
        runCatching {
            val cls = Class.forName("android.hardware.input.InputManager")
            cls.getMethod("getInstance").invoke(null)
        }.onFailure { Log.w(TAG, "InputManager.getInstance failed: ${it.message}") }.getOrNull()
    }

    private fun setDisplayId(event: InputEvent, id: Int) {
        if (id < 0) return
        runCatching { event.javaClass.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(event, id) }
    }

    /** The system context of this (app_process) process, when Shizuku did not inject one. */
    @SuppressLint("PrivateApi")
    private fun systemContext(): Context? = runCatching {
        val at = Class.forName("android.app.ActivityThread")
        val thread = at.getMethod("currentActivityThread").invoke(null) ?: at.getMethod("systemMain").invoke(null)
        at.getMethod("getSystemContext").invoke(thread) as Context
    }.onFailure { Log.w(TAG, "no system context: ${it.message}") }.getOrNull()

    private fun exemptHiddenApis() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        runCatching {
            HiddenApi.exempt(
                "Landroid/app/ActivityThread;", "Landroid/hardware/input/InputManager;",
                "Landroid/hardware/display/DisplayManager;", "Landroid/view/MotionEvent;", "Landroid/view/KeyEvent;",
            )
        }
    }

    private companion object {
        const val TAG = "AareLaunchHost"
        const val SOURCE_TOUCHSCREEN = 0x00001002 // InputDevice.SOURCE_TOUCHSCREEN
        const val SOURCE_KEYBOARD = 0x00000101 // InputDevice.SOURCE_KEYBOARD
        const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
        const val SHELL_UID = 2000

        // VirtualDisplay flags (public + hidden bits). Hidden ones let a foreign app run and take focus.
        const val FLAG_PUBLIC = 1 shl 0
        const val FLAG_PRESENTATION = 1 shl 1
        const val FLAG_TRUSTED = 1 shl 10 // hidden, API 29+
        const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11 // hidden, API 31+
        const val FLAG_ALWAYS_UNLOCKED = 1 shl 12 // hidden, API 30+
        const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
        const val FLAG_SUPPORTS_TOUCH = 1 shl 6
        const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        const val FLAG_SYSTEM_DECORATIONS = 1 shl 9 // hidden: launcher, keyboard and the like may show there (needs trusted)
        const val FLAG_OWN_FOCUS = 1 shl 14 // hidden, API 34+: its own focus, keys go to the app there
        const val BASE_FLAGS = FLAG_PUBLIC or FLAG_PRESENTATION or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or FLAG_DESTROY_CONTENT_ON_REMOVAL
        const val FULL_FLAGS = BASE_FLAGS or FLAG_TRUSTED or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED
        fun ownFocus() = if (Build.VERSION.SDK_INT >= 34) FLAG_OWN_FOCUS else 0
    }
}
