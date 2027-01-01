// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import app.idmate.mate.dash.DashArea
import app.idmate.mate.navi.map.MateNaviScreen
import app.idmate.mate.shell.DebugScreen
import app.idmate.mate.shell.DrivingApps
import app.idmate.mate.shell.IdmateShell
import app.idmate.mate.shell.isDash
import app.idmate.mate.sound.MateEqScreen
import app.idmate.mate.track.TrackScreen
import net.prototux.aare.R
import net.prototux.aare.Settings
import net.prototux.aare.mirror.MirrorScreen
import net.prototux.aare.notify.MessagingScreen
import net.prototux.aare.ui.car.BrowserScreen
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarDataScreen
import net.prototux.aare.ui.car.CarScreen
import net.prototux.aare.ui.car.CarSettingsScreen
import net.prototux.aare.ui.car.NotificationsScreen
import net.prototux.aare.ui.car.PhoneScreen
import net.prototux.aare.ui.car.StandaloneAppScreen
import net.prototux.aare.ui.theme.CarTheme
import net.prototux.aare.ui.theme.LocalCarDimens

/**
 * What a projected app (Google Maps) reports: its first error to the driver as a notice, the area stays black
 * otherwise and the reason was only in the log. Called from the host's worker thread.
 */
internal fun CarRuntime.projectedListener(label: String) = object : net.prototux.aare.host.projected.ProjectedHost.Listener {
    private var told = false
    override fun onError(message: String) {
        val refused = net.prototux.aare.host.projected.ProjectedHost.isRefusal(message)
        main.post {
            if (told) return@post
            told = true
            notice(label, context.getString(if (refused) R.string.projected_error_refused else R.string.projected_error, label), durationMs = 8_000)
        }
    }
}

/** The whole car screen. */
@Composable
internal fun CarRuntime.Root(modifier: Modifier = Modifier) {
    val mediaApps by media.apps.collectAsState()
    // Mate's own size for this car: everything measured in dp and sp grows or shrinks with it
    val base = androidx.compose.ui.platform.LocalDensity.current
    val scaled = androidx.compose.ui.unit.Density(base.density * shellScale, base.fontScale)
    CarTheme(night = ui.night) {
        CompositionLocalProvider(LocalCarDimens provides LocalCarDimens.current, androidx.compose.ui.platform.LocalDensity provides scaled,
            net.prototux.aare.ui.theme.LocalDriverOnRight provides ui.driverOnRight) {
            IdmateShell(
                state = ui,
                actions = actions,
                appContent = { app, outer ->
                    // One ladder of text sizes for everything on the car screen (O151). The screens in an area are
                    // written in the car's own measure (ui/theme/CarTheme: text 22, headings 24, titles 28), Mate's
                    // bar and pop-ups in a smaller one that is drawn larger ([Settings.SHELL_BASE]) - so the area's
                    // content is taken back by that factor, and both come out alike. A foreign app's cards and
                    // lists follow the fine tuning besides, with its map (O146). The dashboard keeps Mate's measure.
                    val shell = androidx.compose.ui.platform.LocalDensity.current
                    val conn = if (isDash(app)) null else when (app.kind) {
                        CarAppKind.NAVIGATION, CarAppKind.TEMPLATED, CarAppKind.ASSISTANT -> shownConnection(app.id)
                        else -> null
                    }
                    val factor = when {
                        conn == null -> 1f / Settings.SHELL_BASE
                        conn.info.packageName == context.packageName -> 1f
                        else -> templateScale / Settings.SHELL_BASE
                    }
                    // the room the area leaves for the bar is measured out here, in the shell's measure
                    androidx.compose.foundation.layout.Box(outer) {
                        val inset = net.prototux.aare.host.templates.LocalCarBottomInset.current
                        val mod: Modifier = Modifier.fillMaxSize()
                        CompositionLocalProvider(
                            androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(shell.density * factor, shell.fontScale),
                            net.prototux.aare.host.templates.LocalCarBottomInset provides inset / factor,
                        ) {
                            // Mate's own dashboard: its views straight in the car screen, no car app in between (19.11.2026)
                            if (isDash(app)) DashArea(this@Root, mod)
                            else when (app.kind) {
                                CarAppKind.MEDIA -> {
                                    val m = mediaApps.firstOrNull { it.packageName == app.packageName }
                                    if (m != null) media.Screen(m, ui.drivingRestricted, mod)
                                }
                                CarAppKind.MESSAGING -> MessagingScreen(app, ui.drivingRestricted, this@Root, mod)
                                CarAppKind.PHONE_SCREEN -> MirrorScreen(this@Root, ui.drivingRestricted, mod)
                                // System L-114: an app the driver allowed for the drive (Claude) stays usable while the car moves
                                CarAppKind.STANDALONE -> StandaloneAppScreen(this@Root,
                                    !DrivingApps.allowed(app.packageName) && !ui.filmsFree && (ui.drivingRestricted || !ui.parkedForFilms), app.packageName, mod)
                                // from the last scan, kept per app across recompositions
                                CarAppKind.PROJECTED -> androidx.compose.runtime.remember(app.packageName) { projectedApps[app.packageName] }?.let { p ->
                                    // a new size starts the app afresh at that size
                                    androidx.compose.runtime.key(appDensityDpi) {
                                        net.prototux.aare.host.projected.ProjectedAppScreen(p, appDensityDpi, { info ->
                                            net.prototux.aare.host.projected.ProjectedHost(context, info.service, projectedListener(p.label))
                                        }, mod)
                                    }
                                }
                                CarAppKind.BROWSER -> BrowserScreen(this@Root, ui.drivingRestricted, settings.browserUrl, mod)
                                CarAppKind.CAR_DATA -> CarDataScreen(mod)
                                CarAppKind.MATE_NAVI -> MateNaviScreen(mod, ui.drivingRestricted, ui.headUnitName, ui.driverOnRight)
                                CarAppKind.MATE_EQ -> MateEqScreen(mod)
                                CarAppKind.MATE_TRACK -> TrackScreen(mod)
                                CarAppKind.PHONE -> PhoneScreen(this@Root, mod)
                                CarAppKind.SETTINGS -> CarSettingsScreen(settings, mod)
                                CarAppKind.NOTIFICATIONS -> NotificationsScreen(ui, mod)
                                CarAppKind.DEBUG -> DebugScreen(mod)
                                else -> shownConnection(app.id)?.let { CarAppScreen(it, this@Root, mod) }
                            }
                        }
                    }
                },
                overlay = { mod ->
                    val entry = ui.app(ui.assistantAppId)
                    val conn = entry?.let { shownConnection(it.id) }
                    if (entry != null && conn != null) {
                        AssistantBar(entry, conn, this, mod,
                            onClose = { ui.assistantAppId = null },
                            onExpand = { ui.assistantAppId = null; ui.screen = CarScreen.App(entry.id) })
                    }
                },
                modifier = modifier,
            )
        }
    }
}
