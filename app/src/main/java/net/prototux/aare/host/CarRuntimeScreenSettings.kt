// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host

import app.idmate.mate.sound.CarSound
import app.idmate.mate.theme.Mate
import net.prototux.aare.DiagLog
import net.prototux.aare.Settings
import net.prototux.aare.appTrim
import net.prototux.aare.size

/** Night by the sun at the car's place; without a position yet, at the place the clock's time zone suggests. */
internal fun CarRuntime.sunNight(): Boolean {
    val now = System.currentTimeMillis()
    val at = carLocation
    return if (at != null) app.idmate.mate.core.SunNight.isNight(at.latitude, at.longitude, now)
    else app.idmate.mate.core.SunNight.isNightByClock(now, java.util.TimeZone.getDefault().getOffset(now))
}

/** The sun moves: looked at again once a minute, with the car's positions. Main thread. */
internal fun CarRuntime.sunTick() {
    val now = android.os.SystemClock.elapsedRealtime()
    if (now - sunCheckedAt < 60_000L) return
    sunCheckedAt = now
    if (settings.carTheme == Settings.THEME_SUN || (settings.carTheme == Settings.THEME_AUTO && carNight == null)) applyScreenSettings()
}

/** The car's day/night signal changed. */
internal fun CarRuntime.carNightMode(night: Boolean) {
    if (carNight != night) DiagLog.add("car day/night signal: ${if (night) "night" else "day"}")
    carNight = night
    applyScreenSettings()
}

/** Applies the theme and size settings (also when they change during a drive). */
internal fun CarRuntime.applyScreenSettings() {
    // System I-168: a car that sends no day/night signal is not night all day - the sun decides then; and the
    // driver can pick the sun over a signal that only repeats the look set on the car's own screen
    val theme = settings.carTheme
    val night = when (theme) {
        Settings.THEME_DARK -> true
        Settings.THEME_LIGHT -> false
        Settings.THEME_SUN -> sunNight()
        else -> carNight ?: sunNight()
    }
    val why = when { theme == Settings.THEME_DARK || theme == Settings.THEME_LIGHT -> "set"; theme == Settings.THEME_AUTO && carNight != null -> "car signal"; else -> "sun" }
    if (ui.night != night || why != nightWhy) {
        DiagLog.add("day/night: ${if (night) "night" else "day"} ($why${if (theme == Settings.THEME_AUTO && carNight == null) ", no signal from the car" else ""})")
        nightWhy = why
    }
    // System L-140: the tablet's own design with it, where wanted - once per change
    // not at once (System I-169): a tunnel's minute of night does not rebuild every app on the tablet - what the car
    // screen shows must hold for [TABLET_NIGHT_MS]; switched off, the next switching on sets it again
    main.removeCallbacks(tabletNightRun)
    if (!settings.tabletFollowsNight) tabletNight = null
    else if (tabletNight != night) { tabletNightWanted = night; main.postDelayed(tabletNightRun, if (tabletNight == null) 0L else TABLET_NIGHT_MS) }
    if (ui.night != night) {
        ui.night = night
        configurationChanged()
    }
    Mate.night = night       // System L-139: Mate's own surfaces light by day
    net.prototux.aare.host.projected.ProjectedHost.night = night
    size = settings.size(ui.headUnitName)
    appTrim = settings.appTrim(ui.headUnitName)
    // two layers (System L-007): the car's measurement and the preset of what plays
    CarSound.apply(context, ui.headUnitName)
    // Passenger mode lifts the driving restrictions (keyboard, list lengths, phone screen).
    ui.drivingRestricted = carDriving && !settings.ignoreDriving
    ui.driverOnRight = rightHandDrive
}
