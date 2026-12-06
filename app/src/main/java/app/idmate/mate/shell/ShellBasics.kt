// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.unit.dp
import app.idmate.mate.link.IdmateCarService
import app.idmate.mate.theme.Mate
import net.prototux.aare.ui.car.CarAppEntry

// What the shell is built on (from IdmateShell): the packages it knows by name, the built-in dashboard's id, the
// controls' measures and the colours.

/** The separate IDmate app (github.com/IDmate-app), a dashboard for any Android Auto host: no part of this app, never taken for navigation. */
internal const val IDMATE_PACKAGE = "de.fredersdorf.idmate.auto"

/**
 * The built-in dashboard: the car app this app hosts itself ([IdmateCarService]). It fills the dashboard area.
 * Its id is "car:" and the service's short component name. The class lived in net.prototux.aare.dash up to 2.5.37
 * (System L-126 moved it to app.idmate.mate.link); with AARE's app id the id was "net.prototux.aare/.dash.IdmateCarService",
 * with Mate's own app id (2.1, 21.11.2026: "Was ist mit dem Dashboard passiert?") the class name was written out in full.
 * Saved views are rewritten at the first start after the move (MovedComponents); the old names are still known here.
 */
private val DASH_SERVICES = setOf(IdmateCarService::class.java.name, "net.prototux.aare.dash.IdmateCarService")
internal fun isDash(app: CarAppEntry): Boolean = isDashId(app.id)

/** System L-115, I-154: the split kept on comes back with a navigation app only - never with the dashboard or anything else. */
internal fun splitAgain(kept: Boolean, app: CarAppEntry, naviList: List<CarAppEntry>): Boolean =
    kept && !isDash(app) && naviList.any { it.id == app.id }

/**
 * System I-176: the navigation side of the split - the navigation app opened last ([opened], an id) while it is still in
 * the list and has not refused this host, else the chosen one.
 */
internal fun splitNaviEntry(opened: String?, naviList: List<CarAppEntry>, chosen: CarAppEntry?,
    refused: Collection<String> = net.prototux.aare.host.HostRejections.packages): CarAppEntry? =
    naviList.firstOrNull { it.id == opened && it.packageName !in refused } ?: chosen
internal fun isDashId(id: String): Boolean {
    val component = id.removePrefix("car:")
    val cls = component.substringAfter('/')
    return (if (cls.startsWith(".")) component.substringBefore('/') + cls else cls) in DASH_SERVICES
}

/** Google's Android Auto announces car apps of its own (settings, games…): under AARE they lead nowhere. */
internal const val GOOGLE_AUTO_PACKAGE = "com.google.android.projection.gearhead"

/** A Better Routeplanner: preferred for the navigation area. */
internal const val ABRP_PACKAGE = "com.iternio.abrpapp"
internal const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"

/** Media services that are no music apps: the Bluetooth sink and the assistant's news. */
internal val NO_MUSIC_PACKAGES = setOf(GOOGLE_AUTO_PACKAGE, "com.android.bluetooth", "com.google.android.googlequicksearchbox")

/** The floating controls: as little of the screen as a finger still hits safely. */
internal val ControlsHeight = 56.dp
internal val ControlsMargin = 10.dp

/** The patch behind the controls: black at 70 %. */
internal val Dim get() = Mate.scrim

// The colours come from one place: Mate (res/values/mate_colors.xml). These are short names for use in this file.
internal val Ink get() = Mate.bg
internal val Panel get() = Mate.surface
internal val PanelHigh get() = Mate.surfaceHigh
internal val Line get() = Mate.line
internal val TextDim get() = Mate.textDim
internal val Teal get() = Mate.accent

internal fun idmateColors() = (if (Mate.night) darkColorScheme() else androidx.compose.material3.lightColorScheme()).copy(
    background = Ink,
    surface = Panel,
    surfaceContainer = Panel,
    surfaceContainerHigh = PanelHigh,
    surfaceContainerHighest = Line,
    surfaceContainerLowest = Mate.bgLow,
    primary = Teal,
    onPrimary = Mate.onAccent,
    primaryContainer = Mate.accentContainer,
    onPrimaryContainer = Mate.onAccentContainer,
    secondaryContainer = PanelHigh,
    onSecondaryContainer = Mate.text,
    onSurface = Mate.text,
    onSurfaceVariant = TextDim,
    outline = Line,
)
