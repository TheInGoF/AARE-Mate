// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.route.TripRules

// Navi L-082: what a trip from IDmate was planned with, on Mate Navi's screen - which trip it belongs to, and what the
// driver changes on it. Mate's own settings are not touched here.

/** Whether the preview (or a panel opened from it) is what the driver looks at, not the trip guided. */
private val NaviScreenState.previewing: Boolean get() = !guiding || when (val p = panel) {
    is NaviStep.Preview -> true
    is NaviStep.Options -> p.back is NaviStep.Preview
    is NaviStep.Pick -> p.fromPreview != null
    else -> false
}

/** What the trip on the screen was planned with in IDmate: the one previewed, else the one guided; null: as set in Mate. */
internal val NaviScreenState.rulesShown: TripRules? get() = if (previewing) planRules else NaviKeep.tripRules.value

/** The driver changes the trip from IDmate that is on the screen: [change] holds for this trip, also after a restart of Mate. */
internal fun NaviScreenState.changeTrip(change: (TripRules) -> TripRules) {
    val before = rulesShown ?: return
    val after = change(before)
    if (after == before) return
    net.prototux.aare.DiagLog.add("navigation: IDmate's trip changed by the driver, for this trip only - now ${after.describe()}", area = "NAVI")
    if (previewing) { planRules = after; return }
    NaviKeep.tripRules.value = after
    if (after.atDestination != before.atDestination) { NaviKeep.arriveLeast = after.atDestination; NaviKeep.arriveWanted = after.atDestination }
    NaviKeep.rolling?.let { it.rules = ChargePlanner.Rules.of(net.prototux.aare.Settings(context)) }
    saveTrip()
}
