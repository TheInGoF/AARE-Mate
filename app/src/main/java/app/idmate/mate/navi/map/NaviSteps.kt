// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import androidx.compose.ui.platform.LocalResources
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.EditLocationAlt
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wc
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.idmate.mate.navi.route.NaviRouteOptions
import app.idmate.mate.navi.route.PlanHeader
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.route.TripRules
import app.idmate.mate.navi.search.NaviCategories
import app.idmate.mate.navi.search.NaviSearchStart
import app.idmate.mate.navi.search.Places
import app.idmate.mate.navi.search.placeIcon
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import org.maplibre.spatialk.geojson.Position

/**
 * What Mate Navi's panel steps need of the screen (System L-147: the steps tried with sample data in the click-path tests,
 * without map and route server): the panel shown, what a place is for, and the few things the steps start - the real
 * screen state behind it in the car (NaviScreenState.steps), a stand-in with a sample route in the tests.
 */
internal interface NaviSteps {
    var panel: NaviStep
    var purpose: Purpose
    val guiding: Boolean
    val book: Places.Book
    /** the last destinations as pins - the tile "Letzte Ziele" only with some */
    val pins: List<Position>
    /** the guided destination's name, the menu's title */
    val targetName: String?
    /** the tiles to choose from for [p] (the places read afresh) */
    fun openLists(p: Purpose)
    /** the search for [p] (the places read afresh) */
    fun openSearch(p: Purpose)
    /** the destinations of late, their pins in the picture */
    fun showRecent()
    /** a place chosen: planned for the purpose set, into the preview */
    fun pickPlace(place: Places.Place)
    fun end()
    /** Navi L-082: what the trip on the screen was planned with in IDmate; null: as set in Mate */
    val tripRules: TripRules? get() = null
    /** the driver changes it for this trip only */
    fun changeTrip(change: (TripRules) -> TripRules) {}
    /** System L-147 V2: the route options changed against [before] put into effect - while guiding the route planned anew; whether it is */
    fun applyOptions(before: RouteOptions): Boolean
    /** the route options left for [back] ([closed]: with X) */
    fun optionsLeft(back: NaviStep, closed: Boolean)
}

/** The heading of the lists and the search: what is chosen - a stop is easily taken for the destination otherwise (bauplan step 12). */
@Composable
internal fun naviPickTitle(purpose: Purpose, replacing: Boolean): String = androidx.compose.ui.res.stringResource(when (purpose) {
    Purpose.STOP -> if (replacing) R.string.mate_navi_destination_replace else R.string.mate_navi_destination_stop
    Purpose.CHANGE -> R.string.mate_navi_destination_change
    else -> R.string.mate_navi_destination })

/** System L-147 V2 / Navi I-111: the trip plan's header - a stop, another destination, the route options, the end; [narrowMore] the menu where it is narrow. */
internal fun NaviSteps.planHeader(narrowMore: Boolean = true) = PlanHeader(
    addStop = { openLists(Purpose.STOP) },
    changeDestination = { openLists(Purpose.CHANGE) },
    options = { panel = NaviStep.Options(NaviStep.Plan) },
    end = { end() },
    more = if (narrowMore) ({ panel = NaviStep.Menu }) else null)

/**
 * O228: full-screen tiles instead of a small panel - where to go (or where to stop on the way): the last destinations,
 * home and the pinned places, the chargers and rest stops (first on the way, as Google's "Hinzufügen"), Google's further
 * kinds, the driver's own lists and the route options. [title] says what is chosen.
 */
@Composable
internal fun NaviListsStep(s: NaviSteps, title: String, modifier: Modifier, driverOnRight: Boolean) {
    val resources = LocalResources.current
    val book = s.book
    val home = book.places.firstOrNull { it.home }
    val pinned = book.places.filter { it.pinned && !it.home }
    fun category(kind: NaviCategories.Kind) { NaviSearchStart.kept = ""; NaviSearchStart.category = kind; s.panel = NaviStep.Search }
    val tiles = buildList {
        if (s.pins.isNotEmpty()) add(MenuTile(Icons.Rounded.History, resources.getString(R.string.mate_navi_recent)) { s.showRecent() })
        val places = listOfNotNull(home?.let { h -> MenuTile(Icons.Rounded.Home, resources.getString(R.string.mate_navi_home)) { s.pickPlace(h) } }) +
            pinned.map { p -> MenuTile(Icons.Rounded.PushPin, p.name) { s.pickPlace(p) } }
        val kinds = listOf(
            MenuTile(Icons.Rounded.Bolt, resources.getString(R.string.mate_navi_cat_chargers)) { category(NaviCategories.Kind.CHARGER) },
            MenuTile(Icons.Rounded.Wc, resources.getString(R.string.mate_navi_cat_rest)) { category(NaviCategories.Kind.REST) },
            // Google's further kinds, the nearest by the map server's reverse search (O228)
            MenuTile(Icons.Rounded.Restaurant, resources.getString(R.string.mate_navi_cat_food)) { NaviSearchStart.tag = "amenity:restaurant"; s.panel = NaviStep.Search },
            MenuTile(Icons.Rounded.Coffee, resources.getString(R.string.mate_navi_cat_cafe)) { NaviSearchStart.tag = "amenity:cafe"; s.panel = NaviStep.Search },
            MenuTile(Icons.Rounded.ShoppingCart, resources.getString(R.string.mate_navi_cat_shop)) { NaviSearchStart.tag = "shop:supermarket"; s.panel = NaviStep.Search })
        // on the way the chargers and rest stops first (Google's "Hinzufügen"), else the own places
        if (s.purpose == Purpose.STOP) { addAll(kinds); addAll(places) } else { addAll(places); addAll(kinds) }
        book.categories.forEach { c -> add(MenuTile(placeIcon(c.icon), c.name) { s.panel = NaviStep.List(c) }) }
        if (s.purpose != Purpose.STOP) add(MenuTile(Icons.Rounded.Tune, resources.getString(R.string.navi_options)) { s.panel = NaviStep.Options(NaviStep.Lists) })
    }
    NaviMenu(title, tiles, modifier, onBack = if (s.guiding) ({ s.panel = NaviStep.Plan }) else null, onClose = { s.panel = NaviStep.None },
        driverOnRight = driverOnRight,
        onKeyboard = { s.panel = NaviStep.Search }, onMic = { NaviSearchStart.voice = true; s.panel = NaviStep.Search })
}

/**
 * O228: the route's own full-screen tiles while guiding. System L-147 V2: what the trip plan's header holds, kept for the
 * plan where it is too narrow for all of it ("Mehr").
 */
@Composable
internal fun NaviMenuStep(s: NaviSteps, modifier: Modifier, driverOnRight: Boolean) {
    val resources = LocalResources.current
    val tiles = listOf(
        MenuTile(Icons.Rounded.Route, resources.getString(R.string.mate_navi_plan)) { s.panel = NaviStep.Plan },
        MenuTile(Icons.Rounded.AddLocationAlt, resources.getString(R.string.mate_navi_menu_stop)) { s.openLists(Purpose.STOP) },
        MenuTile(Icons.Rounded.EditLocationAlt, resources.getString(R.string.mate_navi_menu_change)) { s.openLists(Purpose.CHANGE) },
        MenuTile(Icons.Rounded.Tune, resources.getString(R.string.navi_options)) { s.panel = NaviStep.Options(NaviStep.Menu) },
        MenuTile(Icons.Rounded.StopCircle, resources.getString(R.string.mate_navi_menu_end), Mate.danger) { s.end() })
    NaviMenu(s.targetName ?: resources.getString(R.string.mate_navi_menu), tiles, modifier, onBack = { s.panel = NaviStep.Plan }, onClose = { s.panel = NaviStep.None },
        driverOnRight = driverOnRight,
        onKeyboard = { s.openSearch(Purpose.CHANGE) },
        onMic = { NaviSearchStart.voice = true; s.openSearch(Purpose.CHANGE) })
}

/**
 * The route options (O188) as a panel. System L-147 V2 / Navi I-111: while guiding a change of what is avoided takes effect
 * at once - the route is planned anew a moment after the last switch (several in a row: once), at the latest when the
 * panel is left, and only when something really changed. From a preview the preview is planned anew on return instead.
 */
@Composable
internal fun NaviOptionsStep(s: NaviSteps, step: NaviStep.Options, modifier: Modifier) {
    val context = LocalContext.current
    fun now() = RouteOptions.of(net.prototux.aare.Settings(context), s.tripRules)
    val back = step.back
    // the options in effect: as the panel opened, then as last planned with
    var applied by remember(step) { mutableStateOf(now()) }
    var changes by remember(step) { mutableIntStateOf(0) }
    fun settle() { if (back !is NaviStep.Preview) { s.applyOptions(applied); applied = now() } }
    LaunchedEffect(changes) { if (changes > 0) { kotlinx.coroutines.delay(OPTIONS_SETTLE_MS); settle() } }
    // left some other way (the trip ended, another panel put in): what was changed still counts
    DisposableEffect(step) { onDispose { settle() } }
    NaviPanel(modifier) {
        NaviRouteOptions(onBack = { settle(); s.optionsLeft(back, closed = false) }, onClose = { settle(); s.optionsLeft(back, closed = true) },
            trip = s.tripRules, onTrip = { s.changeTrip(it) }, onChanged = { changes++ })
    }
}

/** System L-147 V2: a change of the route options while guiding takes effect this long after the last switch. */
internal const val OPTIONS_SETTLE_MS = 1_500L
