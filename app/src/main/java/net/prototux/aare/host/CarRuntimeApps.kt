// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import app.idmate.mate.shell.DrivingApps
import app.idmate.mate.shell.TvApps
import app.idmate.mate.theme.Mate
import kotlinx.coroutines.launch
import net.prototux.aare.DiagLog
import net.prototux.aare.R
import net.prototux.aare.host.CarRuntime.AppScan
import net.prototux.aare.host.CarRuntime.Companion.BROWSER_ID
import net.prototux.aare.host.CarRuntime.Companion.CAR_DATA_ID
import net.prototux.aare.host.CarRuntime.Companion.DEBUG_ID
import net.prototux.aare.host.CarRuntime.Companion.EXIT_ID
import net.prototux.aare.host.CarRuntime.Companion.MATE_EQ_ID
import net.prototux.aare.host.CarRuntime.Companion.MATE_TRACK_ID
import net.prototux.aare.host.CarRuntime.Companion.MATE_NAVI_ID
import net.prototux.aare.host.CarRuntime.Companion.NOTIFICATIONS_ID
import net.prototux.aare.host.CarRuntime.Companion.PHONE_ID
import net.prototux.aare.host.CarRuntime.Companion.PHONE_SCREEN_ID
import net.prototux.aare.host.CarRuntime.Companion.SETTINGS_ID
import net.prototux.aare.host.CarRuntime.Companion.carId
import net.prototux.aare.host.CarRuntime.Companion.mediaId
import net.prototux.aare.host.CarRuntime.Companion.messagingId
import net.prototux.aare.host.CarRuntime.Companion.projectedId
import net.prototux.aare.host.CarRuntime.Companion.standaloneId
import net.prototux.aare.launch.AppLauncher
import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind

/** Rescans car apps (package manager work and icons on a background thread). */
internal fun CarRuntime.refreshApps() {
    scope.launch {
        val scan = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val pm = context.packageManager
            val cinema = settings.standaloneApps && AppLauncher.available()
            fun entry(pkg: String): CarAppEntry? {
                val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return null
                val icon = runCatching { pm.getApplicationIcon(info).toBitmap(128, 128) }.getOrNull()
                return CarAppEntry(standaloneId(pkg), pkg, TvApps.label(context, info), icon, CarAppKind.STANDALONE)
            }
            AppScan(CarAppCatalog.query(context), AndroidAutoApps.messagingApps(context),
                net.prototux.aare.host.projected.ProjectedAppCatalog.query(context),
                // the cinema's apps only when they can be shown at all
                if (cinema) settings.standaloneAppPackages.mapNotNull { entry(it) } else emptyList(), cinema,
                // System L-114: the apps allowed for the drive (Claude) whenever phone apps can be shown, chosen or not
                if (AppLauncher.available()) DrivingApps.ALLOWED.mapNotNull { entry(it) } else emptyList())
        }
        lastScan = scan
        applyApps(scan)
        resumeTrip()
        // I-013: which apps with Android Auto support are missing in the list and why - into the diagnosis log,
        // once and again when it changes (a new app, an app that refused Mate)
        val listed = ui.apps.map { it.packageName }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val lines = AndroidAutoApps.report(context, listed)
                val prefs = context.getSharedPreferences("mate_apps", Context.MODE_PRIVATE)
                val all = lines.joinToString("\n")
                if (all != prefs.getString("report", "")) {
                    prefs.edit().putString("report", all).apply()
                    if (lines.isEmpty()) net.prototux.aare.DiagLog.add("apps: every app with Android Auto support is in the list")
                    else lines.forEach { net.prototux.aare.DiagLog.add(it) }
                }
            }.onFailure { android.util.Log.w("MateApps", "report failed", it) }
        }
    }
}

/** The car's app list from the last scan; a scan anew when there is none or its cinema apps are missing now. */
internal fun CarRuntime.rebuildApps() {
    val scan = lastScan
    if (scan == null || (!scan.cinema && settings.standaloneApps && AppLauncher.available())) refreshApps() else applyApps(scan)
}

internal fun CarRuntime.applyApps(scan: AppScan) {
    val hidden = settings.hiddenApps
    val assistantPkg = assistantPackage()
    carApps.clear()
    val entries = ArrayList<CarAppEntry>()
    for (app in scan.found) {
        val id = carId(app)
        carApps[id] = app
        if (app.packageName in hidden) continue
        val kind = when {
            app.isNavigation -> CarAppKind.NAVIGATION
            app.packageName == assistantPkg -> CarAppKind.ASSISTANT
            else -> CarAppKind.TEMPLATED
        }
        entries += CarAppEntry(id, app.packageName, app.label, app.icon, kind)
    }
    for (m in media.apps.value) {
        if (m.packageName in hidden) continue
        // An app that has a car UI of its own is shown once. A navigation app as that; a music app (Spotify,
        // YouTube Music bring a templated car screen besides their media service) as a media app: the media
        // service is the way that works with this host, and it gets this app's own music screens.
        // (Not our own package: the built-in music and the built-in dashboard are two things of one app.)
        val twin = if (m.packageName == context.packageName) -1 else entries.indexOfFirst { it.packageName == m.packageName }
        if (twin >= 0) {
            if (entries[twin].kind != CarAppKind.TEMPLATED) continue
            entries.removeAt(twin)
        }
        entries += CarAppEntry(mediaId(m.packageName), m.packageName, m.label, m.icon, CarAppKind.MEDIA)
    }
    // Built in, like Android Auto's: calls and the car-side settings.
    entries += CarAppEntry(PHONE_ID, context.packageName, context.getString(R.string.setup_app_entry_phone), builtinIcon(R.drawable.ic_car_phone), CarAppKind.PHONE)
    entries += CarAppEntry(SETTINGS_ID, context.packageName, context.getString(R.string.setup_app_entry_settings), builtinIcon(R.drawable.ic_car_settings), CarAppKind.SETTINGS)
    entries += CarAppEntry(NOTIFICATIONS_ID, context.packageName, context.getString(R.string.setup_app_entry_notifications), builtinIcon(R.drawable.ic_car_notifications), CarAppKind.NOTIFICATIONS)
    // tests in the car (19.11.2026: "dass wir eine Debug-App bauen, die ich in den Apps öffnen kann"): audio first;
    // only while switched on in the phone's settings (System N-039, on from the start)
    if (settings.debugApp) entries += CarAppEntry(DEBUG_ID, context.packageName, context.getString(R.string.debug_app_label), builtinIcon(R.drawable.ic_car_debug), CarAppKind.DEBUG)
    if (settings.phoneScreen && phoneScreenAllowed) {
        entries += CarAppEntry(PHONE_SCREEN_ID, context.packageName, context.getString(R.string.phone_section_title), builtinIcon(R.drawable.ic_phone_screen), CarAppKind.PHONE_SCREEN)
    }
    // Apps that draw their own car screen through Google's private projection (Google Maps): a navigation
    // app like the others. Works where the system lets this host pass the app's check (see docs/maps-projection.md).
    projectedApps = scan.projected.associateBy { it.packageName }
    val projected = scan.projected.filter { it.packageName !in hidden }
    for (p in projected) entries += CarAppEntry(projectedId(p.packageName), p.packageName, p.label, p.icon, CarAppKind.PROJECTED)
    // Ordinary phone apps the user allowed onto the car screen (parked only; needs Shizuku).
    // why the cinema has none, in the log once per change (19.11.2026: "ich sehe auch nicht die Kino-App")
    // which of Shizuku's steps is missing (19.11.2026: parked for sure, "cinema: no apps - Shizuku or root not available")
    val shizuku = net.prototux.aare.audio.CaptureMethods
    val (cinemaWhy, cinemaText) = when {
        !settings.standaloneApps -> "phone apps on the car screen are switched off" to R.string.cinema_missing_off
        settings.standaloneAppPackages.isEmpty() -> "no phone app chosen for the car screen" to R.string.cinema_missing_none
        AppLauncher.available() -> null to 0
        shizuku.shizukuNeedsPermission() -> "Shizuku runs but has not allowed Mate" to R.string.cinema_missing_permission
        shizuku.shizukuInstalled(context) -> "Shizuku is installed but not started (it has to be started after every restart of the tablet)" to R.string.cinema_missing_start
        else -> "Shizuku is not installed" to R.string.cinema_missing_install
    }
    ui.cinemaMissing = if (cinemaText != 0) context.getString(cinemaText) else null
    if (cinemaWhy != lastCinemaWhy) {
        lastCinemaWhy = cinemaWhy
        net.prototux.aare.DiagLog.add("cinema: " + (cinemaWhy?.let { "no apps - $it" } ?: "${settings.standaloneAppPackages.size} phone app(s) chosen, shown while parked"),
            if (cinemaWhy != null && cinemaText != R.string.cinema_missing_off) net.prototux.aare.DiagLog.Level.WARN else null, "CAR")
    }
    if (settings.standaloneApps && AppLauncher.available()) {
        entries += scan.standalone.filter { e -> e.packageName !in hidden && projected.none { it.packageName == e.packageName } }
    }
    // System L-114: Claude as a whole app in the Apps (its Android Auto messages entry gives way to it)
    for (d in scan.driving) {
        if (d.packageName in hidden || entries.any { it.packageName == d.packageName && it.kind == CarAppKind.STANDALONE }) continue
        entries.removeAll { it.packageName == d.packageName && it.kind == CarAppKind.MESSAGING }
        entries += d
    }
    if (settings.browser) {
        entries += CarAppEntry(BROWSER_ID, context.packageName, context.getString(R.string.browser_app_label), builtinIcon(R.drawable.ic_car_browser), CarAppKind.BROWSER)
    }
    // Mate's own navigation (O34), built in like the music: a navigation app the user picks in the navigation area.
    entries += CarAppEntry(MATE_NAVI_ID, context.packageName, context.getString(R.string.mate_navi_label), builtinIcon(R.drawable.ic_car_mate_navi), CarAppKind.MATE_NAVI)
    // System L-118: Mate EQ, the sound's presets and bands on the car screen
    entries += CarAppEntry(MATE_EQ_ID, context.packageName, context.getString(R.string.mate_eq_label), builtinIcon(R.drawable.ic_car_mate_eq), CarAppKind.MATE_EQ)
    entries += CarAppEntry(MATE_TRACK_ID, context.packageName, context.getString(R.string.track_label), builtinIcon(R.drawable.ic_car_mate_track), CarAppKind.MATE_TRACK)
    if (settings.carDataApp) {
        entries += CarAppEntry(CAR_DATA_ID, context.packageName, context.getString(R.string.car_data_app_label), builtinIcon(R.drawable.ic_car_data), CarAppKind.CAR_DATA)
    }
    for (m in scan.messaging) {
        if (m.packageName in hidden || entries.any { it.packageName == m.packageName }) continue
        entries += CarAppEntry(messagingId(m.packageName), m.packageName, m.label, m.icon, CarAppKind.MESSAGING)
    }
    // The order chosen on the phone first, then alphabetical.
    val order = settings.appOrder.withIndex().associate { (i, k) -> k to i }
    entries.sortWith(compareBy<CarAppEntry>({ order[orderKey(it)] ?: Int.MAX_VALUE }, { it.label.lowercase() }))
    // Not an app, so outside the user's order: always last, like Android Auto's "Exit".
    if (exitToCar != null) {
        entries += CarAppEntry(EXIT_ID, context.packageName, context.getString(R.string.dash_menu_exit_to_car),
            builtinIcon(R.drawable.ic_car_exit), CarAppKind.EXIT)
    }
    ui.apps.clear()
    // Mate's own logos in the driver's contrast colour (System L-138)
    ui.apps.addAll(entries.map { if (it.packageName == context.packageName) CarAppEntry(it.id, it.packageName, it.label, Mate.logo(it.icon), it.kind) else it })
    // Restore the last navigation and media apps, so the dashboard isn't empty. Not a navigation app that
    // finished itself: its map card would stay blank instead of offering the picker.
    if (ui.activeNavAppId == null) {
        val nav = entries.filter { it.kind == CarAppKind.NAVIGATION && it.id !in finished }
        ui.activeNavAppId = (nav.firstOrNull { it.packageName == settings.lastNavApp } ?: nav.singleOrNull())?.id
    }
    if (ui.activeMediaAppId == null) {
        ui.activeMediaAppId = entries.firstOrNull { it.kind == CarAppKind.MEDIA && it.packageName == settings.lastMediaApp }?.id
    }
}

/** How [Settings.appOrder] names an entry: its package, or its id for AARE's own apps. */
internal fun CarRuntime.orderKey(e: CarAppEntry) = if (e.packageName == context.packageName) e.id else e.packageName

internal fun CarRuntime.builtinIcon(res: Int) = ContextCompat.getDrawable(context, res)?.toBitmap(128, 128)
