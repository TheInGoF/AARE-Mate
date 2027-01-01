// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux.navi

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.guide.NaviRest
import app.idmate.mate.navi.guide.NaviSpeaker
import app.idmate.mate.navi.map.NaviPins
import app.idmate.mate.navi.map.NaviStep
import app.idmate.mate.navi.map.NaviSteps
import app.idmate.mate.navi.map.Purpose
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.RouteOptions
import app.idmate.mate.navi.route.optionsReplanNeeded
import app.idmate.mate.navi.search.NaviCategories
import app.idmate.mate.navi.search.Places
import app.idmate.mate.navi.route.Preview
import net.prototux.aare.Settings
import org.maplibre.spatialk.geojson.Position

/*
 * System L-147 (06.12.2026: "Funktionstests anhand von Mockup-Daten und Mockup-Map"): Mate Navi's sample drive - made-up
 * places in a made-up town, a guided trip with two charging stops, chargers and rest stops ahead - and the stand-in for the
 * screen state behind the panel steps (NaviSteps): it plans nothing, it writes down what it was asked.
 */

/** The sample data of the navigation's click paths. */
internal object NaviSample {
    /** where the car stands - far from anyone's own places */
    val car = Position(longitude = 12.50, latitude = 50.70)
    private fun at(lat: Double, lon: Double = 12.50) = Position(longitude = lon, latitude = lat)

    const val HOME = "Musterweg 5"
    const val PINNED = "Bäckerei am Markt"
    const val WORK_LIST = "Arbeit"
    const val OFFICE = "Büro Musterstraße"
    const val RECENT = "Stadtpark Musterstadt"
    const val DESTINATION = "Musterstadt"
    const val REST = "Rastplatz Musterwald"

    val ionity = Charger(at(51.20), 350, 6, "IONITY")
    val enbw = Charger(at(51.90), 300, 8, "EnBW")
    /** the other charger near the first stop, offered as its alternative */
    val tesla = Charger(at(51.05), 250, 12, "Tesla")

    fun book(): Places.Book {
        val now = System.currentTimeMillis(); val day = 24 * 3600_000L
        return Places.Book(listOf(Places.Category("w", WORK_LIST, "work")), listOf(
            Places.Place("h", "", HOME, "Musterweg 5, Musterdorf", 50.71, 12.52, listOf(now - day), home = true),
            Places.Place("p", "", PINNED, "Markt 3, Musterdorf", 50.72, 12.52, listOf(now - 2 * day), pinned = true),
            Places.Place("o", "w", OFFICE, "Musterstraße 12, Musterstadt", 50.80, 12.40, listOf(now - day, now - 3 * day)),
            Places.Place("l", "w", "Lager Nord", "Industriestraße 8, Musterstadt", 50.82, 12.38)))
    }

    /** the destinations of late ("Letzte Ziele") */
    fun pins(): List<NaviPins.Pin> = listOf(
        NaviPins.Pin(at(50.75, 12.45), RECENT, System.currentTimeMillis() - 3600_000L),
        NaviPins.Pin(at(50.60, 12.70), "Freibad Musterdorf", System.currentTimeMillis() - 30 * 3600_000L))

    /** what the category tiles find: chargers and rest stops, the nearest first */
    fun found(kind: NaviCategories.Kind): List<NaviCategories.Found> = when (kind) {
        NaviCategories.Kind.CHARGER -> listOf(
            NaviCategories.Found(ionity.at, 4_200.0, charger = ionity),
            NaviCategories.Found(tesla.at, 9_800.0, charger = tesla))
        NaviCategories.Kind.REST -> listOf(
            NaviCategories.Found(at(51.00), 12_000.0, rest = NaviRest.Stop(at(51.00), services = false, toilets = true, name = REST)),
            NaviCategories.Found(at(51.30), 31_000.0, rest = NaviRest.Stop(at(51.30), services = true, toilets = true, name = "Autohof Musterberg")))
    }

    /** the route to a place chosen, as the preview shows it */
    fun preview(name: String) = Preview(name, 301.0, 215.0, 52.3, 24.0, false)

    /** the guided trip's destination */
    val destination = Places.Place("d", "", DESTINATION, "Hauptstraße 1, Musterstadt", 52.30, 12.50)

    /** the alternative for the first charging stop: 18 km earlier */
    val alternative = NaviTripPlan.Option(tesla, -18_000.0, 16.0)
}

/**
 * The screen state as the panel steps see it, with the sample drive: what the steps start happens here at once (a place
 * chosen is in the preview, "Navigation starten" guides to it), and [log] says what was asked - "plan", "go", "stop",
 * "end", "replan", "drop", "level", "swap".
 */
internal class FakeNaviSteps(private val context: Context) : NaviSteps {
    val log = ArrayList<String>()
    override var panel: NaviStep by mutableStateOf(NaviStep.None)
    override var purpose: Purpose by mutableStateOf(Purpose.NEW)
    override var guiding: Boolean by mutableStateOf(false)
    override var book: Places.Book by mutableStateOf(NaviSample.book())
    override val pins: List<Position> get() = NaviSample.pins().map { it.at }
    var target: Places.Place? by mutableStateOf(null)
    override val targetName: String? get() = target?.name
    /** the trip lost with the connection, offered as "Fortsetzen" */
    var resume: Places.Place? by mutableStateOf(null)
    val ownStops = mutableStateListOf<Places.Place>()
    val chargeStops = mutableStateListOf(NaviSample.ionity, NaviSample.enbw)
    val levels = mutableStateMapOf<Charger, Double?>()
    /** the controls on the map, shown by a tap on it */
    var controlsShown by mutableStateOf(false)
    var voice by mutableStateOf(NaviSpeaker.Mode.LOUD)
    /** Navi L-027: the limit shown, and the card to correct it. */
    var sign by mutableStateOf(100)
    var signCard by mutableStateOf(false)
    /** the guided route planned anew for changed route options, how often */
    var replans by mutableIntStateOf(0)
    // the trip plan's own state: the row shown on the map, the alternatives asked for and the one tapped
    var selected: Position? by mutableStateOf(null)
    var altFor: Charger? by mutableStateOf(null)
    var altPicked: NaviTripPlan.Option? by mutableStateOf(null)

    /** A trip to the sample's destination under way, with its two charging stops. */
    fun guide() { target = NaviSample.destination; guiding = true; panel = NaviStep.None }

    override fun openLists(p: Purpose) { book = NaviSample.book(); purpose = p; panel = NaviStep.Lists }
    override fun openSearch(p: Purpose) { book = NaviSample.book(); purpose = p; panel = NaviStep.Search }
    override fun showRecent() { panel = NaviStep.Recent }
    override fun pickPlace(place: Places.Place) { log += "plan:${purpose.name.lowercase()}:${place.name}"; panel = NaviStep.Preview(place) }

    /** "Navigation starten" in the preview: a stop goes into the trip, else the trip goes to the place. */
    fun start(place: Places.Place) {
        if (guiding && purpose == Purpose.STOP) { ownStops += place; log += "stop:${place.name}" }
        else { target = place; guiding = true; log += "go:${place.name}" }
        panel = NaviStep.None
    }

    override fun end() { log += "end"; guiding = false; target = null; ownStops.clear(); panel = NaviStep.None }

    override fun applyOptions(before: RouteOptions): Boolean {
        val now = RouteOptions.of(Settings(context))
        val replan = optionsReplanNeeded(before, now, guiding)
        if (replan) { replans++; log += "replan:${now.describe()}" }
        return replan
    }

    // as the screen does it (NaviPanels' steps): a preview is planned again, else back; X closes
    override fun optionsLeft(back: NaviStep, closed: Boolean) {
        when {
            !closed && back is NaviStep.Preview -> pickPlace(back.place)
            !closed -> panel = back
            else -> panel = NaviStep.None
        }
    }

    fun dropCharge(c: Charger?) { log += "drop:${c?.operator ?: "all"}"; if (c == null) chargeStops.clear() else chargeStops.remove(c) }
    fun swap(old: Charger, new: Charger) { log += "swap:${old.operator}>${new.operator}"; chargeStops[chargeStops.indexOf(old)] = new; altFor = null; altPicked = null }

    /** The trip plan's rows: the own stops, the charging stops, the destination. */
    fun rows(): List<NaviTripPlan.Row> {
        val now = System.currentTimeMillis()
        val own = ownStops.mapIndexed { i, p ->
            NaviTripPlan.Row(NaviTripPlan.Kind.OWN, p.name, now + (20 + i * 5) * 60_000L, 25_000.0 + i * 5_000, at = Position(longitude = p.lon, latitude = p.lat)) }
        val charge = chargeStops.mapIndexed { i, c ->
            NaviTripPlan.Row(NaviTripPlan.Kind.CHARGE, NaviTripPlan.chargerName(c), now + (95 + i * 130) * 60_000L, 168_000.0 + i * 184_000,
                12.0, 70.0, 22.0, c.network, c.at, c) }
        return own + charge + NaviTripPlan.Row(NaviTripPlan.Kind.DESTINATION, target?.name.orEmpty(), now + 330 * 60_000L, 470_000.0, 21.0)
    }
}
