// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.material.icons.rounded.Route
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.route.NaviSession
import app.idmate.mate.navi.search.Places
import app.idmate.mate.navi.route.Preview
import org.maplibre.spatialk.geojson.Position

// What Mate Navi's screen works with: the panel shown (NaviStep), what a chosen place is for (Purpose), a route of the preview (RouteOption).

/** Where the destination choice stands. */
internal sealed interface NaviStep {
    data object None : NaviStep
    data object Lists : NaviStep
    data object Menu : NaviStep
    /** O217: a place held on the map - navigate there, or (while guiding) stop there on the way. */
    data class Pick(val at: Position, val charger: Charger? = null, val fromPreview: Places.Place? = null) : NaviStep
    /** O209: the stops ahead and the destination, from the menu while guiding. */
    data object Plan : NaviStep
    data object Recent : NaviStep
    data object Search : NaviStep
    /** The route settings (O188); [back] is where the panel came from - a preview is planned again on return. */
    data class Options(val back: NaviStep) : NaviStep
    data class List(val category: Places.Category) : NaviStep
    /** [place] is always the destination. Back still returns to the list the last pick came from. */
    data class Preview(val place: Places.Place, val sourceCategory: String = place.category) : NaviStep
}
/** What a place chosen in the lists is for: a new trip, another destination, or a stop on the way. */
internal enum class Purpose { NEW, CHANGE, STOP }
/** A route of the preview to choose (O180). */
internal class RouteOption(val kind: NaviSession.Kind, val route: uniffi.ferrostar.Route, val preview: Preview)
