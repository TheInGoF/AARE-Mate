// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.util.Log
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.EditLocationAlt
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wc
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.charge.NaviChargers
import app.idmate.mate.navi.charge.TravelSpeed
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.guide.NaviRest
import app.idmate.mate.navi.route.IdmatePlan
import app.idmate.mate.navi.route.NaviResume
import app.idmate.mate.navi.route.NaviRouteOptions
import app.idmate.mate.navi.route.NaviStops
import app.idmate.mate.navi.route.NaviTripPlan
import app.idmate.mate.navi.route.NaviTripPlanPanel
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.navi.search.NaviCategories
import app.idmate.mate.navi.search.NaviDestinationButton
import app.idmate.mate.navi.search.NaviMapPick
import app.idmate.mate.navi.search.NaviPanel
import app.idmate.mate.navi.search.NaviPlaces
import app.idmate.mate.navi.search.NaviPreview
import app.idmate.mate.navi.search.NaviRecent
import app.idmate.mate.navi.search.NaviResumeButton
import app.idmate.mate.navi.search.NaviSearch
import app.idmate.mate.navi.search.NaviSearchPanel
import app.idmate.mate.navi.search.NaviSearchStart
import app.idmate.mate.navi.search.Places
import app.idmate.mate.navi.search.Preview
import app.idmate.mate.navi.search.placeIcon
import app.idmate.mate.navi.vehicle.CarDataService
import app.idmate.mate.theme.Mate
import kotlin.math.roundToLong
import kotlinx.coroutines.launch
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.spatialk.geojson.Position
import uniffi.ferrostar.TripState

/** The panels at the driver's side: destination button, lists, search, preview, trip plan, menus, a place picked on the map (from MateNaviScreen, System E-061). */
@Composable
internal fun BoxScope.NaviPanels(st: NaviScreenState, guided: uniffi.ferrostar.Route?, trip: TripState.Navigating?, here: uniffi.ferrostar.UserLocation?, stopMarks: List<NaviStops.Mark>,
    driving: Boolean, driverOnRight: Boolean) {
    with<NaviScreenState, Unit>(st) {
        // destination: the button while no trip runs, the panel at the driver's side over the map
        // the chosen route starts by itself after 15 s (O180); choosing another starts the count again, leaving stops it
        LaunchedEffect(panel, planned, holdStart) {
            countdown = 0
            if (panel !is NaviStep.Preview || planned == null || guiding || holdStart) return@LaunchedEffect
            for (i in 15 downTo 1) { countdown = i; kotlinx.coroutines.delay(1000) }
            countdown = 0
            start()
        }
        val panelMod = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 16.dp,
            bottom = net.prototux.aare.host.templates.LocalCarBottomInset.current + 12.dp).width(560.dp)
        // O228: the full-screen tile menus, over the map but under the bar at the bottom
        val hubMod = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 16.dp, end = 16.dp,
            bottom = net.prototux.aare.host.templates.LocalCarBottomInset.current + 12.dp)
        // the heading of the lists and the search says what is chosen - a stop is easily taken for the destination otherwise
        // (bauplan step 12)
        val pickTitle = androidx.compose.ui.res.stringResource(when (purpose) {
            Purpose.STOP -> if (replacingStop != null) net.prototux.aare.R.string.mate_navi_destination_replace else net.prototux.aare.R.string.mate_navi_destination_stop
            Purpose.CHANGE -> net.prototux.aare.R.string.mate_navi_destination_change
            else -> net.prototux.aare.R.string.mate_navi_destination })
        // the card of a place or charger picked on the map, as a panel of its own or beside the trip plan / preview (L-096)
        @Composable fun PickCard(pk: NaviStep.Pick, onDone: () -> Unit, onPicked: () -> Unit = {}) {
                // the address of the place, asked from the map server's search; "Ort auf der Karte" until then; a charger by its name
                var name by remember(pk) { mutableStateOf<String?>(pk.charger?.let { NaviTripPlan.chargerName(it, context.getString(net.prototux.aare.R.string.mate_navi_charger)) }) }
                LaunchedEffect(pk) { if (pk.charger == null) name = NaviSearch.address(context, pk.at) }
                val onMap = context.getString(net.prototux.aare.R.string.places_on_map)
                fun place() = Places.Place("map", "", name ?: onMap, "", pk.at.latitude, pk.at.longitude)
                val inPreview = pk.fromPreview
                NaviMapPick(name ?: onMap, (guiding && target != null) || inPreview != null,
                    onGo = { onPicked(); purpose = if (guiding) Purpose.CHANGE else Purpose.NEW; choose(place()) },
                    onStop = {
                        onPicked()
                        if (inPreview != null) {
                            // System L-096: a charger (or a place) put into the route being previewed - the own stops along
                            // the route in order, the charging planned around it
                            val all = pendingOwn + (pk.at to (name ?: onMap))
                            val line = routeOptions.getOrNull(chosen)?.let { raw(it.route) }
                            val ordered = line?.let { l -> NaviStops.inOrder(l, all.map { it.first }).map { p -> all.first { it.first == p } } } ?: all
                            purpose = Purpose.NEW; choose(inPreview, ordered)
                        } else { purpose = Purpose.STOP; choose(place()) }
                    },
                    onClose = { onDone() },
                    charger = pk.charger)
        }
        // L-096: the picked place beside the open trip plan or preview - both stay open
        sidePick?.takeIf { panel == NaviStep.Plan || panel is NaviStep.Preview }?.let { sp ->
            NaviPanel(Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 16.dp,
                bottom = net.prototux.aare.host.templates.LocalCarBottomInset.current + 12.dp).width(480.dp)) {
                PickCard(sp, onDone = { sidePick = null }, onPicked = { sidePick = null })
            }
        }
        LaunchedEffect(panel) { if (panel != NaviStep.Plan && panel !is NaviStep.Preview) sidePick = null }
        when (val st = panel) {
            NaviStep.None -> if (trip == null && done == null) androidx.compose.foundation.layout.Column(Modifier.align(Alignment.BottomStart)
                .padding(start = 20.dp, bottom = net.prototux.aare.host.templates.LocalCarBottomInset.current + 12.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                fromIdmate?.takeIf { !testDrive }?.let { p ->
                    NaviResumeButton(p.saved.place.name + if (p.stops > 0) " · " + context.resources.getQuantityString(
                        net.prototux.aare.R.plurals.mate_navi_idmate_stops, p.stops, p.stops) else "", Modifier,
                        onGo = {
                            if (carAt == null) net.prototux.aare.DiagLog.add("navigation: IDmate's trip waits for the car's position", area = "NAVI")
                            else {
                                net.prototux.aare.DiagLog.add("navigation: IDmate's trip taken over - ${p.stops} charging stop(s)", area = "NAVI")
                                scope.launch(kotlinx.coroutines.Dispatchers.IO) { IdmatePlan.taken(context, p.id) }
                                fromIdmate = null
                                continueTrip(p.saved)
                            }
                        },
                        onForget = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { IdmatePlan.taken(context, p.id) }; fromIdmate = null },
                        label = context.getString(net.prototux.aare.R.string.mate_navi_idmate_plan))
                }
                resume?.takeIf { !testDrive }?.let { r ->
                    NaviResumeButton(r.place.name.ifBlank { r.place.address },
                        // where it is, for the tests without a picture (a live position must not be photographed)
                        Modifier.onGloballyPositioned { c -> val b = c.boundsInRoot(); Log.i(TAG, "resume button at %.0f,%.0f".format(b.center.x, b.center.y)) },
                        onGo = { purpose = Purpose.NEW; choose(r.place, r.own); resumeWith(r, over = false) },
                        onForget = { NaviResume.clear(context); resume = null })
                }
                // L-009: back to the car, only when the driver moved the map away
                if (!following && !testDrive) RecenterButton {
                    following = true
                    lastPoint?.let { p -> returning = true; scope.launch {
                        runCatching { camera.animateTo(camera.position.copy(target = p, bearing = 0.0, tilt = 0.0), kotlin.time.Duration.parse("700ms")) }
                        returning = false } }
                }
                NaviDestinationButton(Modifier) {
                    book = Places.load(context); purpose = Purpose.NEW; panel = NaviStep.Lists }
            }
            // O228: the route's own full-screen tiles while guiding (the small menu before)
            NaviStep.Menu -> {
                val tiles = buildList {
                    add(MenuTile(androidx.compose.material.icons.Icons.Rounded.Route, context.getString(net.prototux.aare.R.string.mate_navi_plan)) { panel = NaviStep.Plan })
                    add(MenuTile(androidx.compose.material.icons.Icons.Rounded.AddLocationAlt, context.getString(net.prototux.aare.R.string.mate_navi_menu_stop)) {
                        book = Places.load(context); purpose = Purpose.STOP; panel = NaviStep.Lists })
                    add(MenuTile(androidx.compose.material.icons.Icons.Rounded.EditLocationAlt, context.getString(net.prototux.aare.R.string.mate_navi_menu_change)) {
                        book = Places.load(context); purpose = Purpose.CHANGE; panel = NaviStep.Lists })
                    add(MenuTile(androidx.compose.material.icons.Icons.Rounded.Tune, context.getString(net.prototux.aare.R.string.navi_options)) { panel = NaviStep.Options(NaviStep.Menu) })
                    add(MenuTile(androidx.compose.material.icons.Icons.Rounded.Close, context.getString(net.prototux.aare.R.string.mate_navi_menu_end), Mate.danger) { end() })
                }
                NaviMenu(target?.name ?: context.getString(net.prototux.aare.R.string.mate_navi_menu), tiles, hubMod, onBack = { panel = NaviStep.Plan }, onClose = { panel = NaviStep.None },
                    driverOnRight = driverOnRight,
                    onKeyboard = { book = Places.load(context); purpose = Purpose.CHANGE; panel = NaviStep.Search },
                    onMic = { purpose = Purpose.CHANGE; NaviSearchStart.voice = true; panel = NaviStep.Search })
            }
            is NaviStep.Pick -> NaviPanel(panelMod) { PickCard(st, onDone = { panel = st.fromPreview?.let { NaviStep.Preview(it) } ?: NaviStep.None }) }
            NaviStep.Plan -> NaviPanel(panelMod) {
                val r = guided; val t = trip
                // the trip ended under the open plan: closed
                if (r == null || t == null) { LaunchedEffect(Unit) { panel = NaviStep.None }; return@NaviPanel }
                val routeS = NaviWayTime.wholeS(r)       // Navi I-091: the times as Mate says them, in every display the same
                // once per 50 m is enough for the minutes and the kilometres
                val socKey = CarDataService.car(context)?.socPercent?.roundToLong()
                // Navi I-085: the times from the clock now too (standing, the distance does not move)
                val rows = remember(t.progress.distanceRemaining.roundToLong() / 50, stopMarks, chargeStops, ownStops, arrivalNow?.percent?.roundToLong(),
                    socKey, NaviKeep.stoppedAt.value, NaviKeep.chargeTarget.value?.percent?.roundToLong(), System.currentTimeMillis() / TIMES_MS,
                    NaviKeep.chargeTarget.value?.minutes?.roundToLong()) {
                    NaviTripPlan.rows(stopMarks, chargeStops, ownStops, r.distance - t.progress.distanceRemaining, routeS - NaviWayTime.leftS(t),
                        r.distance, routeS, System.currentTimeMillis(), target?.name.orEmpty(), arrivalNow?.percent, ferries = NaviTripPlan.ferries(r),
                        vias = session.viasOf(r), levelAt = levelsNow(t, r), waitS = waitHereS())
                        .let { NaviTripPlan.legSpeeds(it, NaviKeep.speedLegs.value) }
                }
                LaunchedEffect(Unit) { Log.i(TAG, "trip plan: " + rows.joinToString { "%s %s %.1f km".format(it.kind, it.name, it.metresLeft / 1000) }) }
                // the plan closed: back to the guidance at once (the trip went on meanwhile)
                androidx.compose.runtime.DisposableEffect(Unit) { onDispose {
                    altFor = null; altMarks = emptyList(); altPicked = null
                    if (planLook != null) { planLook = null; touchedAt = 0L } } }
                NaviTripPlanPanel(rows, onBack = null, onClose = { panel = NaviStep.None },
                    onAddStop = { book = Places.load(context); purpose = Purpose.STOP; panel = NaviStep.Lists },
                    onChangeDestination = { book = Places.load(context); purpose = Purpose.CHANGE; panel = NaviStep.Lists },
                    onMenu = { panel = NaviStep.Menu },
                    nowPercent = CarDataService.car(context)?.socPercent,
                    selected = planLook,
                    altFor = altFor, altCount = altMarks.size, altPicked = altPicked, altList = altMarks,
                    onAltPick = { o ->
                        altPicked = o; planLook = o.charger.at; following = false; touchedAt = android.os.SystemClock.uptimeMillis()
                        scope.launch { runCatching { camera.animateTo(CameraPosition(target = o.charger.at, zoom = PLAN_LOOK_ZOOM - 1, bearing = 0.0, tilt = 0.0,
                            padding = PaddingValues(start = 640.dp, top = 80.dp, end = 80.dp, bottom = 160.dp)), kotlin.time.Duration.parse("900ms")) } }
                    },
                    onAlternatives = { ch ->
                        val opts = guidedOptions(ch)
                        altFor = ch; altMarks = opts; altPicked = null
                        Log.i(TAG, "trip plan: ${opts.size} alternative(s) on the map")
                        val pts: List<Position> = opts.map { it.charger.at }.toMutableList().apply { add(ch.at) }
                        planLook = ch.at; following = false; touchedAt = android.os.SystemClock.uptimeMillis()
                        if (pts.size > 1) scope.launch { runCatching { camera.animateTo(org.maplibre.spatialk.geojson.BoundingBox(pts.minOf { it.longitude }, pts.minOf { it.latitude },
                            pts.maxOf { it.longitude }, pts.maxOf { it.latitude }), 0.0, 0.0, PaddingValues(start = 680.dp, top = 100.dp, end = 100.dp, bottom = 180.dp)) } }
                    },
                    onAltClose = { altFor = null; altMarks = emptyList(); altPicked = null },
                    onSwap = { old, c -> planLook = c.at; altFor = null; altMarks = emptyList(); altPicked = null; swapGuided(old, c) },
                    onPick = { row -> (row.charger?.at ?: row.at)?.let { p ->
                        planLook = p; following = false; touchedAt = android.os.SystemClock.uptimeMillis()
                        Log.i(TAG, "trip plan: showing ${row.kind} on the map")
                        scope.launch { runCatching { camera.animateTo(CameraPosition(target = p, zoom = PLAN_LOOK_ZOOM, bearing = 0.0, tilt = 0.0,
                            padding = PaddingValues(start = 640.dp, top = 80.dp, end = 80.dp, bottom = 160.dp)), kotlin.time.Duration.parse("1200ms")) } }
                    } },
                    // O222: the own stops in the new order - planned from here into the preview
                    onReorder = { order -> target?.let { tg -> Log.i(TAG, "stops reordered: ${order.size}"); purpose = Purpose.NEW; choose(tg, order) } },
                    // L-035: the route from here into the preview, where its charging stops can be taken out, in, or planned anew
                    onEdit = { order -> target?.let { tg -> Log.i(TAG, "trip plan: edit the route (${order.size} own stop(s) ahead)"); purpose = Purpose.NEW; choose(tg, order) } },
                    onDropCharge = { c -> panel = NaviStep.None; dropCharging(c) },
                    // Navi I-086 (29.11.2026: "Ich möchte ein Zwischenziel ändern können und nicht die komplette Route abbrechen"):
                    // an own stop taken out - the route from here over the ones left, into the preview as when moved
                    onDropOwn = { order -> target?.let { tg -> Log.i(TAG, "trip plan: own stop taken out (${order.size} left)"); purpose = Purpose.NEW; choose(tg, order) } },
                    // Navi L-064: a charging stop's level set once
                    onLevel = { ch, pct -> setStopLevel(ch, pct) }, levelFor = { NaviKeep.chargeTargetFor(it) },
                    // held: another place in its place, from the lists and the search
                    onReplaceOwn = { at -> Log.i(TAG, "trip plan: own stop to be replaced"); replacingStop = at
                        book = Places.load(context); purpose = Purpose.STOP; panel = NaviStep.Lists })
            }
            NaviStep.Search -> NaviPanel(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 16.dp,
                bottom = net.prototux.aare.host.templates.LocalCarBottomInset.current + 12.dp).fillMaxHeight()
                .fillMaxWidth(net.prototux.aare.media.KEYBOARD_SHARE)) {
                // the nearest first: around the car, before a trip around what the map shows
                // F6: the categories - ahead on the guided route, otherwise around
                val categories: (NaviCategories.Kind) -> List<NaviCategories.Found> = { kind ->
                    val r = guided?.takeIf { guiding }
                    val at = here?.let { Position(longitude = it.coordinates.lng, latitude = it.coordinates.lat) } ?: camera.position.target
                    val index = ChargerIndex.get(context)
                    NaviCategories.find(kind, at, r?.let { raw(it) }, r?.let { it.distance - (trip?.progress?.distanceRemaining ?: it.distance) } ?: 0.0,
                        { q, rad -> index.near(q, rad, NaviChargers.MIN_KW) }, { q, rad -> NaviRest.near(context, q, rad) })
                }
                NaviSearchPanel(here?.let { Position(longitude = it.coordinates.lng, latitude = it.coordinates.lat) } ?: camera.position.target, driving,
                    categories = categories, alongRoute = guiding, title = pickTitle,
                    onPick = { h -> choose(Places.Place("search", "", h.name, h.address, h.at.latitude, h.at.longitude)) },
                    onBack = { panel = NaviStep.Lists }, onClose = { panel = NaviStep.None })
            }
            NaviStep.Recent -> NaviPanel(panelMod) { NaviRecent(recentPins, onPick = { p ->
                    choose(Places.Place("recent", "", p.name.ifBlank { context.getString(net.prototux.aare.R.string.places_on_map) }, "", p.at.latitude, p.at.longitude)) },
                onBack = { panel = NaviStep.Lists }, onClose = { panel = NaviStep.None }) }
            // O228: full-screen tiles instead of a small panel - where to go (or where to stop on the way)
            NaviStep.Lists -> {
                val home = book.places.firstOrNull { it.home }
                val pinned = book.places.filter { it.pinned && !it.home }
                fun category(kind: NaviCategories.Kind) { NaviSearchStart.kept = ""; NaviSearchStart.category = kind; panel = NaviStep.Search }
                val tiles = buildList {
                    if (pins.isNotEmpty()) add(MenuTile(androidx.compose.material.icons.Icons.Rounded.History, context.getString(net.prototux.aare.R.string.mate_navi_recent)) {
                        panel = NaviStep.Recent
                        // the pins in the picture beside the panel
                        scope.launch {
                            val pad = 0.004
                            val b = org.maplibre.spatialk.geojson.BoundingBox(pins.minOf { it.longitude } - pad, pins.minOf { it.latitude } - pad,
                                pins.maxOf { it.longitude } + pad, pins.maxOf { it.latitude } + pad)
                            camera.animateTo(b, 0.0, 0.0, PaddingValues(start = 640.dp, top = 80.dp, end = 80.dp, bottom = 160.dp))
                        }
                    })
                    val places = listOfNotNull(home?.let { h -> MenuTile(androidx.compose.material.icons.Icons.Rounded.Home, context.getString(net.prototux.aare.R.string.mate_navi_home)) { choose(h) } }) +
                        pinned.map { p -> MenuTile(androidx.compose.material.icons.Icons.Rounded.PushPin, p.name) { choose(p) } }
                    val kinds = listOf(
                        MenuTile(androidx.compose.material.icons.Icons.Rounded.Bolt, context.getString(net.prototux.aare.R.string.mate_navi_cat_chargers)) {
                            category(NaviCategories.Kind.CHARGER) },
                        MenuTile(androidx.compose.material.icons.Icons.Rounded.Wc, context.getString(net.prototux.aare.R.string.mate_navi_cat_rest)) {
                            category(NaviCategories.Kind.REST) },
                        // Google's further kinds, the nearest by the map server's reverse search (O228)
                        MenuTile(androidx.compose.material.icons.Icons.Rounded.Restaurant, context.getString(net.prototux.aare.R.string.mate_navi_cat_food)) {
                            NaviSearchStart.tag = "amenity:restaurant"; panel = NaviStep.Search },
                        MenuTile(androidx.compose.material.icons.Icons.Rounded.Coffee, context.getString(net.prototux.aare.R.string.mate_navi_cat_cafe)) {
                            NaviSearchStart.tag = "amenity:cafe"; panel = NaviStep.Search },
                        MenuTile(androidx.compose.material.icons.Icons.Rounded.ShoppingCart, context.getString(net.prototux.aare.R.string.mate_navi_cat_shop)) {
                            NaviSearchStart.tag = "shop:supermarket"; panel = NaviStep.Search })
                    // on the way the chargers and rest stops first (Google's "Hinzufügen"), else the own places
                    if (purpose == Purpose.STOP) { addAll(kinds); addAll(places) } else { addAll(places); addAll(kinds) }
                    book.categories.forEach { c -> add(MenuTile(placeIcon(c.icon), c.name) { panel = NaviStep.List(c) }) }
                    if (purpose != Purpose.STOP) add(MenuTile(androidx.compose.material.icons.Icons.Rounded.Tune, context.getString(net.prototux.aare.R.string.navi_options)) {
                        panel = NaviStep.Options(NaviStep.Lists) })
                }
                NaviMenu(pickTitle, tiles, hubMod, onBack = if (guiding) ({ panel = NaviStep.Plan }) else null, onClose = { panel = NaviStep.None },
                    driverOnRight = driverOnRight,
                    onKeyboard = { panel = NaviStep.Search }, onMic = { NaviSearchStart.voice = true; panel = NaviStep.Search })
            }
            is NaviStep.List -> NaviPanel(panelMod) { NaviPlaces(book, book.categories.firstOrNull { it.id == st.category.id } ?: st.category,
                carAt ?: (if (testDrive) testFrom() else null), onPlace = { choose(it) },
                onOrder = { o -> book = Places.setOrder(context, st.category.id, o) },
                onBack = { panel = NaviStep.Lists }, onClose = { panel = NaviStep.None }) }
            is NaviStep.Options -> NaviPanel(panelMod) { NaviRouteOptions(onBack = {
                    val back = st.back
                    // a preview is planned again with what is avoided now, keeping the own stops it had (Navi I-052b)
                    if (back is NaviStep.Preview) choose(back.place, if (purpose == Purpose.STOP) null else pendingOwn) else panel = back
                }, onClose = { panel = NaviStep.None; dropPreview() }) }
            is NaviStep.Preview -> NaviPanel(panelMod) { NaviPreview(preview, planError, st.place.name, routeOptions.map { it.kind to it.preview }, chosen, countdown, note = detourNote, delays = routeDelays,
                // Navi L-069 (b): the driver's choice - stay on the route through the closed road, or the way round again
                noteAction = if (detourKept == null) null else (if (throughClosure) net.prototux.aare.R.string.detour_take_round else net.prototux.aare.R.string.detour_stay) to {
                    val go = !throughClosure
                    net.prototux.aare.DiagLog.add("closure: the driver chose ${if (go) "the route through it" else "the way round again"}", area = "NAVI")
                    choose(st.place, if (purpose == Purpose.STOP) null else pendingOwn, through = go) },
                // Navi L-076: asked instead of a stop planned for the reserve alone
                arriveAsk = routeOptions.getOrNull(chosen)?.let { arriveRelax[it.kind]?.second }?.let { pct ->
                    (Math.round(pct).toInt() to Math.round(app.idmate.mate.navi.charge.NaviCharge.reservePercent(context)).toInt()) to {
                        net.prototux.aare.DiagLog.add("charging: the driver wants the reserve at the destination - planned with a stop for it", area = "NAVI")
                        arriveFull = true
                        choose(st.place, if (purpose == Purpose.STOP) null else pendingOwn, through = throughClosure, keepArrive = true) } },
                alternatives = { ch ->
                    val o = routeOptions.getOrNull(chosen); val car = CarDataService.car(context)
                    val stop = o?.preview?.stops?.firstOrNull { it.charger === ch }
                    if (o == null || car == null || stop == null) emptyList() else
                        ChargePlanner.alternatives(ChargePlanner.track(o.route, car), stop, o.preview.stops.map { it.charger },
                            ChargerIndex.get(context)::near, ChargePlanner.Rules.of(net.prototux.aare.Settings(context)))
                },
                onStopOpened = { holdStart = true }, onReplaceStop = { old, c -> replaceStop(old, c) },
                onRemoveStop = { removeStop(it) }, onRestoreStop = { restoreStop(it) }, onRemoveAll = { removeAllStops() },
                onRecalc = { recalcStops() }, canPlan = CarDataService.car(context) != null,
                onReorder = { order -> reorderStops(order) },
                // Navi I-086: an own stop taken out in the preview - planned anew without it
                onRemoveOwn = { order -> pending?.let { dest -> Log.i(TAG, "preview: own stop taken out (${order.size} left)"); choose(dest, order) } },
                // Navi L-064: a charging stop's level set once - the stops planned anew with it
                onLevel = { ch, pct -> NaviKeep.setChargeTarget(ch, pct)
                    chargeLog("charging: level at ${NaviTripPlan.chargerName(ch)} set in the preview: " + (pct?.let { "%.0f %%".format(java.util.Locale.ROOT, it) } ?: "as planned"))
                    recalcStops() }, levelFor = { NaviKeep.chargeTargetFor(it) },
                onOptions = { panel = NaviStep.Options(st) }, onPick = { pick(it) }, onStart = { start() },
                onSpeed = { speedChooser = true }, style = styleNow.takeIf { TravelSpeed.today(context) == null },
                onStyle = { holdStart = true; pickStyle(it) },
                onBack = { panel = book.categories.firstOrNull { it.id == st.place.category }?.let { NaviStep.List(it) } ?: NaviStep.Lists; dropPreview() },
                onClose = { panel = NaviStep.None; dropPreview() }) }
        }
    }
}
