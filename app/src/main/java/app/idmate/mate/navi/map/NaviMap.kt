// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.util.Log
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.idmate.mate.core.GeoMath
import app.idmate.mate.navi.charge.NaviChargers
import app.idmate.mate.navi.charge.NetworkLogos
import app.idmate.mate.navi.guide.NaviRest
import app.idmate.mate.navi.route.Preview
import app.idmate.mate.navi.traffic.NaviClosures
import app.idmate.mate.navi.traffic.NaviTraffic
import app.idmate.mate.navi.traffic.NaviTrafficSigns
import app.idmate.mate.theme.Mate
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.map.MapOptions
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.style.StyleState
import org.maplibre.spatialk.geojson.Position

/** Mate Navi's map with everything drawn on it: the route, jams and works, chargers, rest stops, closures, pins (from MateNaviScreen, System E-061). */
@Composable
internal fun BoxScope.NaviMap(st: NaviScreenState, style: BaseStyle, styleState: StyleState, options: MapOptions, night: Boolean, planningMap: Boolean, trafficShown: Boolean,
    jamJson: Triple<String, String, String>?, worksLineJson: String?, jamLabels: List<Pair<Position, String>>, aheadNow: List<NaviTraffic.Ahead>) {
    with<NaviScreenState, Unit>(st) {
        val altDensity = androidx.compose.ui.platform.LocalDensity.current.density
        androidx.compose.runtime.DisposableEffect(Unit) { app.idmate.mate.core.Memory.alive("navi map", true); onDispose { app.idmate.mate.core.Memory.alive("navi map", false) } }
        MaplibreMap(modifier = Modifier.fillMaxSize().observeMapGestures(mapFollow), baseStyle = style, cameraState = camera, styleState = styleState, options = options,
            // O217: "lange auf das gewünschte Ziel in der Map drücken" - a pin there and the choice, as Google offers it
            // L-092: a station of the alternatives tapped on the map - the nearest within a finger's width
            onMapClick = { pos, _ ->
                if (altMarks.isEmpty()) {
                    // System L-096 (22.11.2026: "auf der Map direkt anklicken kann und sagen kann, ich möchte über diese Station
                    // fahren … als festen Ladepunkt"): a charger tapped where the map shows them (zoom 10 and nearer)
                    val mPerPx = 156_543.0 * Math.cos(Math.toRadians(pos.latitude)) / Math.pow(2.0, camera.position.zoom) / altDensity
                    // the chargers shown (L-099: from zoom 7 while planning, 10 otherwise)
                    val ch = if (camera.position.zoom < (if (planningMap) 7.0 else 10.0)) null
                        else chargerOthers.filter { GeoMath.metres(it.at, pos) < 40 * mPerPx }.minByOrNull { GeoMath.metres(it.at, pos) }
                    if (ch == null) org.maplibre.compose.util.ClickResult.Pass else {
                        Log.i(TAG, "map: charger tapped")
                        val p = NaviStep.Pick(ch.at, ch, (panel as? NaviStep.Preview)?.place)
                        if (panel == NaviStep.Plan || panel is NaviStep.Preview) sidePick = p else panel = p
                        org.maplibre.compose.util.ClickResult.Consume
                    }
                } else {
                    val mPerPx = 156_543.0 * Math.cos(Math.toRadians(pos.latitude)) / Math.pow(2.0, camera.position.zoom) / altDensity
                    val hit = altMarks.minByOrNull { GeoMath.metres(it.charger.at, pos) }
                        ?.takeIf { GeoMath.metres(it.charger.at, pos) < 36 * mPerPx }
                    if (hit == null) org.maplibre.compose.util.ClickResult.Pass else {
                        altPicked = hit; planLook = hit.charger.at; mapFollow.pause(android.os.SystemClock.uptimeMillis())
                        Log.i(TAG, "trip plan: alternative tapped on the map")
                        org.maplibre.compose.util.ClickResult.Consume
                    }
                }
            },
            onMapLongClick = { pos, _ ->
                Log.i(TAG, "map held: a place picked")
                val p = NaviStep.Pick(pos, null, (panel as? NaviStep.Preview)?.place)
                if (panel == NaviStep.Plan || panel is NaviStep.Preview) sidePick = p else panel = p
                org.maplibre.compose.util.ClickResult.Consume
            }) {
            // Navi L-047: while guiding the other roads step back (by night, I-116) - a veil in the land's colour over the base map, under
            // its labels and the route. It lies in the style itself (withVeil), empty, and only gets its extent here:
            // anchored from Compose below a label layer it brought Mate down at every start of a guidance (21.11.2026,
            // "Die App stürzt beim Navigieren oder beim Berechnen der Route ab": "Layer ID 'gewaessername' not found in
            // base style" - the map takes the style's layers when it has loaded, and the anchor came before). A style not
            // loaded yet has no such source: then nothing happens, and it is set once the source is there.
            // A new style (night, traffic, offline) leaves the old source's native side gone for a moment ("invalid native
            // peer", found at the desk head unit on switching to night while guiding): tried again until the new style's
            // source takes it, for a few seconds at most.
            // Keyed on whether the source is there, not on its object: styleState.sources wraps every source anew whenever
            // any source is added or removed (route, signs, markers), and keyed on that wrapper the veil was set again and
            // again - the map flickered, standing most (I-074, 22.11.2026: "Das map flackern ist bei .3 nur im stand
            // vorhanden", "Es lief letzte Woche vor 2.1").
            val veilThere = styleState.sources[VEIL_ID] is org.maplibre.compose.sources.GeoJsonSource
            LaunchedEffect(veilThere, guiding, style) {
                val data = GeoJsonData.JsonString(if (guiding) VEIL_WORLD else VEIL_NONE)
                repeat(20) {
                    val now = styleState.sources[VEIL_ID] as? org.maplibre.compose.sources.GeoJsonSource
                    if (now != null && runCatching { now.setData(data) }.isSuccess) return@LaunchedEffect
                    kotlinx.coroutines.delay(250)
                }
                Log.w(TAG, "guiding veil: the style's source did not take it")
            }
            // F5: the other routes of the preview, under the chosen one (only while choosing)
            if (panel is NaviStep.Preview) altJson?.let { json ->
                val altData = remember(json) { GeoJsonData.JsonString(json) }
                val alt = rememberGeoJsonSource(altData)
                LineLayer(id = "route-alt-edge", source = alt, color = const(Mate.routeAltEdge), width = const(9.dp),
                    cap = const(LineCap.Round), join = const(LineJoin.Round))
                LineLayer(id = "route-alt", source = alt, color = const(Mate.routeAlt), width = const(5.dp),
                    cap = const(LineCap.Round), join = const(LineJoin.Round))
            }
            routeJson?.let { json ->
                // the data made once per route: a new object per recomposition reloaded the source - the line flickered
                val lineData = remember(json) { GeoJsonData.JsonString(json) }
                val line = rememberGeoJsonSource(lineData)
                // Navi L-078: the faster route beside the guided one while the driver looks at it. Always there (empty when
                // not looked at: a layer added later went under the others), under the guided line - it shows only where
                // the two run apart
                val look = fasterLook?.diff
                val otherData = remember(look) { GeoJsonData.JsonString(look?.let { app.idmate.mate.navi.route.NaviRoute(app.idmate.mate.navi.route.NaviRoute.smooth(it.otherLine)).geoJson() } ?: EMPTY_FC) }
                val other = rememberGeoJsonSource(otherData)
                LineLayer(id = "route-other-edge", source = other, color = const(Mate.routeEdge), width = const(15.dp),
                    cap = const(LineCap.Round), join = const(LineJoin.Round))
                LineLayer(id = "route-other", source = other, color = const(app.idmate.mate.navi.traffic.FASTER_LINE), width = const(9.dp),
                    cap = const(LineCap.Round), join = const(LineJoin.Round))
                // a dark edge under the line keeps it apart from the streets (UI-07), round ends and joins (UI-03)
                // a little wider while guiding (17.11.2026: "die Routenlinie bei der Navigation ein bisschen breiter")
                LineLayer(id = "route-edge", source = line, color = const(Mate.routeEdge), width = const(if (guiding) 15.dp else 13.dp),
                    cap = const(LineCap.Round), join = const(LineJoin.Round))
                LineLayer(id = "route", source = line, color = const(Mate.route), width = const(if (guiding) 11.dp else 9.dp),
                    cap = const(LineCap.Round), join = const(LineJoin.Round))
                // in the same block as the line, so they lie on it (added later on their own they went under it)
                // jams on the route as Google colours them: slow orange, jam red, standing dark red (17.11.2026)
                jamJson?.let { (slow, jam, stand) ->
                    listOf(Triple("route-slow", slow, "verkehr_zaeh"), Triple("route-jam", jam, "verkehr_stau"), Triple("route-stand", stand, "verkehr_steht")).forEach { (id, json, color) ->
                        val data = remember(json) { GeoJsonData.JsonString(json) }
                        val src = rememberGeoJsonSource(data)
                        // the map's own traffic colours (by day and night), so road and route agree
                        val c = remember(color, night) { Mate.karte(context, color, night) ?: Mate.warn }
                        LineLayer(id = id, source = src, color = const(c), width = const(9.dp), cap = const(LineCap.Round), join = const(LineJoin.Round))
                    }
            }
                // road works along the route: orange and white dashes on the line where they run (I-070)
                run {
                    val data = remember(worksLineJson) { GeoJsonData.JsonString(worksLineJson ?: EMPTY_FC) }
                    val src = rememberGeoJsonSource(data)
                    LineLayer(id = "route-works-base", source = src, color = const(androidx.compose.ui.graphics.Color.White), width = const(6.dp))
                    LineLayer(id = "route-works", source = src, color = const(androidx.compose.ui.graphics.Color(0xFFFF8F00)), width = const(6.dp),
                        dasharray = const(listOf(2, 2)))
                }
                // O237: the delay of each jam ahead as a small sign on the line; always the same layers, empty when unused
                for (k in 0 until JAM_LABELS) {
                    val l = jamLabels.getOrNull(k)
                    val data = remember(l?.first) { GeoJsonData.JsonString(l?.let { NaviPins.geoJson(listOf(it.first)) } ?: EMPTY_FC) }
                    val img = remember(l?.second, night) { jamSign(l?.second ?: "", night) }
                    org.maplibre.compose.layers.SymbolLayer(id = "jam-time-$k", source = rememberGeoJsonSource(data),
                        iconImage = org.maplibre.compose.expressions.dsl.image(img), iconAllowOverlap = const(true),
                        iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport))
                }
                // Navi L-078 ("welche davon dann schneller wäre und welche langsamer"): each of the two roads named in its
                // middle - what the new one saves on green, "Aktuelle Route" on grey; the same layers, empty when unused
                val fasterText = fasterLook?.takeIf { look != null }?.let {
                    if (it.round != null) androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.traffic_far_round)
                    else androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.traffic_faster_min, it.minutes) }.orEmpty()
                val currentText = if (look != null) androidx.compose.ui.res.stringResource(net.prototux.aare.R.string.traffic_compare_now) else ""
                listOf(Triple("route-other-sign", look?.mid, fasterText to SIGN_FASTER), Triple("route-ours-sign", look?.oursMid, currentText to SIGN_CURRENT)).forEach { (id, at, sign) ->
                    val data = remember(at) { GeoJsonData.JsonString(at?.let { NaviPins.geoJson(listOf(it)) } ?: EMPTY_FC) }
                    val img = remember(sign) { pillSign(sign.first, sign.second) }
                    org.maplibre.compose.layers.SymbolLayer(id = id, source = rememberGeoJsonSource(data),
                        iconImage = org.maplibre.compose.expressions.dsl.image(img), iconAllowOverlap = const(true), iconIgnorePlacement = const(true),
                        iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport))
                }
            }
            // rest stops under the chargers, only nearer in (F5)
            restJson?.let { (servicesJson, areasJson) ->
                val servicesData = remember(servicesJson) { GeoJsonData.JsonString(servicesJson) }
                val areasData = remember(areasJson) { GeoJsonData.JsonString(areasJson) }
                val servicesImage = remember { NaviRest.image(CHARGER_PX, services = true) }
                val areasImage = remember { NaviRest.image(CHARGER_PX, services = false) }
                org.maplibre.compose.layers.SymbolLayer(id = "rest-areas", source = rememberGeoJsonSource(areasData), minZoom = 12f,
                    iconImage = org.maplibre.compose.expressions.dsl.image(areasImage),
                    iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport))
                org.maplibre.compose.layers.SymbolLayer(id = "rest-services", source = rememberGeoJsonSource(servicesData), minZoom = 11f,
                    iconImage = org.maplibre.compose.expressions.dsl.image(servicesImage),
                    iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport))
            }
            // F2: closed roads as small red crosses in a red ring along them (O214: "lieber kleine X rot mit roten Rand"),
            // only those that touched the planned routes (O220: "nur anzeigen wenn dadurch die Route ... beeinflusst wird")
            // a "closed" stretch the route still runs through is no closure for it (19.11.2026: "Ist eine Autobahnbaustelle,
            // also statt 3 Spuren 2 Spuren ... Es wäre allerdings logischer, wenn er sowas ... als normale Baustelle anzeigt.
            // Ich habe überall die Xe auf der Route") - TomTom marks a carriageway of road works closed while the traffic
            // goes on narrowed or switched over: drawn with the road works sign; closed stretches beside the route keep the X
            val routeNow = remember(drawnLine, planned, panel is NaviStep.Preview) {
                if (panel is NaviStep.Preview) planned?.let { raw(it) }.orEmpty() else drawnLine
            }
            val (worksLines, closedOnly) = remember(closedLines, routeNow) {
                closedLines.partition { l -> routeNow.size > 1 && NaviClosures.onClosures(routeNow, listOf(l)) > 0 } }
            fun lineJson(ls: List<List<Position>>) = ls.takeIf { it.isNotEmpty() }?.let {
                org.json.JSONObject().put("type", "FeatureCollection").put("features", org.json.JSONArray(it.map { l ->
                    org.json.JSONObject().put("type", "Feature").put("properties", org.json.JSONObject()).put("geometry",
                        org.json.JSONObject().put("type", "LineString").put("coordinates", org.json.JSONArray(l.map { p -> org.json.JSONArray().put(p.longitude).put(p.latitude) })))
                })).toString() }
            val closedJson = remember(closedOnly) { lineJson(closedOnly) }
            val worksJson = remember(worksLines) { lineJson(worksLines) }
            if (trafficShown && closedJson != null) {
                val closedData = remember(closedJson) { GeoJsonData.JsonString(closedJson) }
                val closedImage = remember(night) { NaviTrafficSigns.closedImage(CLOSED_PX, night) }
                org.maplibre.compose.layers.SymbolLayer(id = "verkehr-gesperrt", source = rememberGeoJsonSource(closedData), minZoom = 10f,
                    placement = const(org.maplibre.compose.expressions.value.SymbolPlacement.Line), spacing = const(120.dp),
                    iconImage = org.maplibre.compose.expressions.dsl.image(closedImage),
                    iconRotationAlignment = const(org.maplibre.compose.expressions.value.IconRotationAlignment.Viewport),
                    iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport))
            }
            // Navi E-035, I-070: the road works TomTom gives on the guided route ahead, as a sign where they begin - also those
            // it calls a closure the route runs through (works with the traffic switched over), no longer planned round
            val worksAheadJson = remember(aheadNow, guiding) {
                if (!guiding) null else aheadNow.filter { NaviTraffic.onOurWay(it) && NaviTraffic.shownKind(it) == 9 }
                    .takeIf { it.isNotEmpty() }?.let { l -> org.json.JSONObject().put("type", "FeatureCollection").put("features", org.json.JSONArray(l.map { a ->
                        org.json.JSONObject().put("type", "Feature").put("properties", org.json.JSONObject()).put("geometry",
                            org.json.JSONObject().put("type", "Point").put("coordinates", org.json.JSONArray().put(a.incident.start.longitude).put(a.incident.start.latitude)))
                    })).toString() }
            }
            if (trafficShown && worksAheadJson != null) {
                val aheadData = remember(worksAheadJson) { GeoJsonData.JsonString(worksAheadJson) }
                val signImage = NaviTrafficSigns.rememberSignImage(9, WORKS_PX)
                org.maplibre.compose.layers.SymbolLayer(id = "verkehr-baustelle-voraus", source = rememberGeoJsonSource(aheadData), minZoom = 9f,
                    iconImage = org.maplibre.compose.expressions.dsl.image(signImage), iconAllowOverlap = const(true),
                    iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport))
            }
            if (trafficShown && worksJson != null) {
                val worksData = remember(worksJson) { GeoJsonData.JsonString(worksJson) }
                val worksImage = NaviTrafficSigns.rememberSignImage(9, WORKS_PX)
                org.maplibre.compose.layers.SymbolLayer(id = "verkehr-baustelle", source = rememberGeoJsonSource(worksData), minZoom = 10f,
                    placement = const(org.maplibre.compose.expressions.value.SymbolPlacement.Line), spacing = const(260.dp),
                    iconImage = org.maplibre.compose.expressions.dsl.image(worksImage),
                    iconRotationAlignment = const(org.maplibre.compose.expressions.value.IconRotationAlignment.Viewport),
                    iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport))
            }
            chargerJson?.let { (stopsJson, _) ->
                // the others with their network's logo (System L-099, N-037), the bolt without one; only nearer in while driving,
                // from further out while planning
                val ctxLogo = LocalContext.current
                val logoPx = (26 * altDensity).toInt()
                val plateCol = Mate.logoPlate.toArgb(); val edgeCol = Mate.text.copy(alpha = 0.6f).toArgb()
                val byNet = remember(chargerOthers) { chargerOthers.groupBy { it.network?.takeIf { n -> NetworkLogos.of(n) != null } ?: "" } }
                byNet.forEach { (net, list) ->
                    val img = remember(net, logoPx, plateCol, edgeCol) { NetworkLogos.bitmap(ctxLogo, net, logoPx, plateCol, edgeCol) ?: NaviChargers.image(CHARGER_PX, stop = false) }
                    val json = remember(list) { NaviChargers.geoJson(list.map { it.at }) }
                    org.maplibre.compose.layers.SymbolLayer(id = "chargers-${net.ifEmpty { "other" }}", source = rememberGeoJsonSource(remember(json) { GeoJsonData.JsonString(json) }),
                        minZoom = if (planningMap) 7f else 10f,
                        iconImage = org.maplibre.compose.expressions.dsl.image(img),
                        iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport))
                }
                val stopsData = remember(stopsJson) { GeoJsonData.JsonString(stopsJson) }
                val stopImage = remember { NaviChargers.image(STOP_PX, stop = true) }
                org.maplibre.compose.layers.SymbolLayer(id = "charge-stops", source = rememberGeoJsonSource(stopsData),
                    iconImage = org.maplibre.compose.expressions.dsl.image(stopImage),
                    iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport),
                    iconAllowOverlap = const(true), iconIgnorePlacement = const(true))
            }
            // L-092: the alternatives of a stop, all of them, each with its network's logo (22.11.2026: "statt graue Symbole
            // die Ladestation Anbietersymbole"), the bolt without one; the tapped one larger
            if (altMarks.isNotEmpty()) {
                val ctxMap = LocalContext.current
                val logoPx = (34 * altDensity).toInt()
                val plate = Mate.logoPlate.toArgb(); val edge = Mate.text.copy(alpha = 0.85f).toArgb()
                val groups = remember(altMarks) { altMarks.groupBy { it.charger.network?.takeIf { n -> NetworkLogos.of(n) != null } ?: "" } }
                groups.forEach { (net, list) ->
                    val img = remember(net, logoPx, plate, edge) { NetworkLogos.bitmap(ctxMap, net, logoPx, plate, edge) ?: NaviChargers.image(STOP_PX, stop = false) }
                    val json = remember(list) { NaviPins.geoJson(list.map { it.charger.at }) }
                    org.maplibre.compose.layers.SymbolLayer(id = "alt-chargers-${net.ifEmpty { "other" }}", source = rememberGeoJsonSource(remember(json) { GeoJsonData.JsonString(json) }),
                        iconImage = org.maplibre.compose.expressions.dsl.image(img),
                        iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport),
                        iconAllowOverlap = const(true), iconIgnorePlacement = const(true))
                }
                altPicked?.let { o ->
                    val net = o.charger.network?.takeIf { n -> NetworkLogos.of(n) != null } ?: ""
                    val pickedEdge = Mate.accent.toArgb()
                    val img = remember(net, logoPx, plate, pickedEdge) { NetworkLogos.bitmap(ctxMap, net, (logoPx * 1.5f).toInt(), plate, pickedEdge) ?: NaviChargers.image(STOP_PX, stop = true) }
                    val one = remember(o) { GeoJsonData.JsonString(NaviPins.geoJson(listOf(o.charger.at))) }
                    org.maplibre.compose.layers.SymbolLayer(id = "alt-picked", source = rememberGeoJsonSource(one),
                        iconImage = org.maplibre.compose.expressions.dsl.image(img),
                        iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport),
                        iconAllowOverlap = const(true), iconIgnorePlacement = const(true))
                }
            }
            // O217: the pin of the place held on the map
            (panel as? NaviStep.Pick)?.let { pick ->
                val pickData = remember(pick) { GeoJsonData.JsonString(NaviPins.geoJson(listOf(pick.at))) }
                val pickImage = remember { NaviPins.image(PIN_PX) }
                org.maplibre.compose.layers.SymbolLayer(id = "pick", source = rememberGeoJsonSource(pickData),
                    iconImage = org.maplibre.compose.expressions.dsl.image(pickImage),
                    iconAnchor = const(org.maplibre.compose.expressions.value.SymbolAnchor.Bottom),
                    iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport),
                    iconAllowOverlap = const(true), iconIgnorePlacement = const(true))
            }
            if (pins.isNotEmpty() && panel == NaviStep.Recent) {
                val pinData = remember(pins) { GeoJsonData.JsonString(NaviPins.geoJson(pins)) }
                val pinSource = rememberGeoJsonSource(pinData)
                val pinImage = remember { NaviPins.image(PIN_PX) }
                // stuck in the map: anchored at the point by the needle's tip, standing upright however the map is tilted
                org.maplibre.compose.layers.SymbolLayer(id = "pins", source = pinSource,
                    iconImage = org.maplibre.compose.expressions.dsl.image(pinImage),
                    iconAnchor = const(org.maplibre.compose.expressions.value.SymbolAnchor.Bottom),
                    iconPitchAlignment = const(org.maplibre.compose.expressions.value.IconPitchAlignment.Viewport),
                    iconAllowOverlap = const(true), iconIgnorePlacement = const(true))
            }
        }
    }
}
