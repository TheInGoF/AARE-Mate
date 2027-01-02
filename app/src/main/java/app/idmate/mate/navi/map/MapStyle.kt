// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import app.idmate.mate.navi.route.NaviServer
import app.idmate.mate.navi.traffic.NaviFlowTiles
import app.idmate.mate.navi.traffic.TomTomBudget
import app.idmate.mate.theme.Mate
import org.maplibre.compose.expressions.dsl.const

// Mate Navi's map style: the base style with the guiding veil and the traffic layer, the jam signs, whether the net is there.

/** The guiding veil (L-047): its source and layer in the style, under the first label layer (withVeil, NaviStyleTest). */
internal const val VEIL_ID = "fuehrung-schleier"
internal const val VEIL_NONE = """{"type":"FeatureCollection","features":[]}"""
/** The whole world (Web Mercator's latitudes) - while guiding. */
internal const val VEIL_WORLD = """{"type":"Feature","properties":{},"geometry":{"type":"Polygon","coordinates":[[[-180,-85.05],[180,-85.05],[180,85.05],[-180,85.05],[-180,-85.05]]]}}"""
/**
 * How strongly the other roads step back while guiding (L-047): the land's colour over the base map. By night only
 * (Navi I-116, 23.12.2026: "ich habe eine abgedunkelte Map, obwohl es ja jetzt eigentlich Tagansicht ist ... wäre cool,
 * wenn die Map in vollen Tagfarben erstrahlt"): the veil's colour is the dark land's - over the day map it greyed all of it.
 */
internal fun guideVeil(night: Boolean): Float = if (night) 0.35f else 0f
/** O237: the jam's sign, "+4 min" in white on the map's jam red, as Google's; nothing for an empty [text]. */
internal fun jamSign(text: String, night: Boolean) = pillSign(text, if (night) 0xFFB3261E.toInt() else 0xFFD93025.toInt())
/** Navi L-078: the signs of the two roads compared - the faster one's saving on green, the guided one's name on grey. */
internal const val SIGN_FASTER = 0xFF1E8E3E.toInt()
internal const val SIGN_CURRENT = 0xFF4A5862.toInt()
/** A sign on the map: [text] in white on [fill] with a white edge; nothing for an empty [text]. */
internal fun pillSign(text: String, fill: Int): androidx.compose.ui.graphics.ImageBitmap {
    if (text.isEmpty()) return android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 30f; typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD) }
    val w = p.measureText(text) + 28f; val h = 46f
    val bmp = android.graphics.Bitmap.createBitmap(w.toInt() + 4, h.toInt() + 4, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    p.color = android.graphics.Color.WHITE
    c.drawRoundRect(0f, 0f, w + 4, h + 4, (h + 4) / 2, (h + 4) / 2, p)
    p.color = fill
    c.drawRoundRect(2f, 2f, w + 2, h + 2, h / 2, h / 2, p)
    p.color = android.graphics.Color.WHITE
    c.drawText(text, 16f, 2f + h / 2 - (p.descent() + p.ascent()) / 2, p)
    return bmp.asImageBitmap()
}
internal const val OSM_CREDIT = "© OpenStreetMap"
private val STYLE_KEY = Regex("""\{k:([a-z_]+)\}""")
@Volatile private var styleText: String? = null
/** The style's text from the assets, read once. */
private fun styleAsset(context: Context): String = styleText
    ?: context.assets.open("navi/map-style-v4.json").bufferedReader().use { it.readText() }.also { styleText = it }
/** The style's text and its colours' resources looked up ahead of the first map, off the screen's thread (System I-153). */
internal fun warmMapStyle(context: Context) {
    val keys = STYLE_KEY.findAll(styleAsset(context)).map { it.groupValues[1] }.toSet() + setOf("verkehr_steht", "verkehr_stau", "verkehr_zaeh", "verkehr_kontur")
    for (k in keys) { Mate.karte(context, k, true); Mate.karte(context, k, false) }
}
/**
 * IDmate's map (Roundtrip, Protomaps schema v4 - the map server's tiles): assets/navi/map-style-v4.json, generated with its
 * colours from IDmate's mapstyle.js and maprules.js (projekt/werkzeuge/navi-stil.mjs); the colours themselves in
 * res/values/mate_colors.xml, by day and by night as the car says. Lettering in Noto Sans from assets/navi/glyphs.
 */
internal fun mapStyle(context: Context, night: Boolean, offline: RegionPacks.LocalMap? = null): String {
    val styled = STYLE_KEY.replace(styleAsset(context).replace("{TILES}", NaviServer.tiles(context))) { m ->
        Mate.karte(context, m.groupValues[1], night)?.let(::hex) ?: "#FF00FF"
    }
    // the land's colour for the guiding veil, from the context (Mate's colours may not be set up yet, e.g. in the phone app)
    val land = String.format("#%06X", context.getColor(net.prototux.aare.R.color.mate_map_land) and 0xFFFFFF)
    if (offline == null) return withVeil(if (net.prototux.aare.Settings(context).trafficShown && !TomTomBudget.exhausted(context, TomTomBudget.Kind.TILES)) withTraffic(context, styled, night) else styled, land, guideVeil(night))
    // without the net: the same style on the region packages on the device - all of them at once, through Mate's own
    // tile service (OfflineTiles), so the regions meet without gaps
    val o = org.json.JSONObject(styled)
    o.getJSONObject("sources").getJSONObject("pm").apply { put("tiles", org.json.JSONArray().put(OfflineTiles.url(context))) }
    return withVeil(o.toString(), land, guideVeil(night))
}
/**
 * The guiding veil (L-047) in [style] itself: an empty GeoJSON source and a fill in the land's colour right under the
 * first label layer (over the traffic, as before), as strong as [opacity] (none by day, [guideVeil]). Mate Navi gives it
 * the world's extent while guiding.
 */
internal fun withVeil(style: String, land: String, opacity: Float): String = runCatching {
    val o = org.json.JSONObject(style)
    o.getJSONObject("sources").put(VEIL_ID, org.json.JSONObject("""{"type":"geojson","data":$VEIL_NONE}"""))
    val layers = o.getJSONArray("layers")
    val veil = org.json.JSONObject("""{"id":"$VEIL_ID","type":"fill","source":"$VEIL_ID","paint":{"fill-color":"$land","fill-opacity":$opacity}}""")
    val at = (0 until layers.length()).firstOrNull { layers.getJSONObject(it).optString("type") == "symbol" } ?: layers.length()
    val out = org.json.JSONArray()
    for (i in 0 until layers.length()) { if (i == at) out.put(veil); out.put(layers.get(i)) }
    if (at == layers.length()) out.put(veil)
    o.put("layers", out)
    o.toString()
}.getOrDefault(style)
/**
 * Navi I-092: the road's grade in the flow tiles as a style expression - 2 standing, 1 jam, 0 slow, -1 as on any day - by
 * the road's kind, with the very steps the route line uses ([NaviFlowTiles.grade]: a town road with its traffic lights
 * is slow only when clearly below its everyday state). The kind from the tile's word for the road (road_type, in newer
 * tiles road_category); a road without one counts as a main road.
 */
internal fun trafficGrade(): String {
    fun words(of: Set<String>) = of.joinToString(",", "[", "]") { "\"$it\"" }    // plain lower-case words, nothing to escape
    val level = """["to-number",["get","traffic_level"],1]"""
    val kind = """["match",["downcase",["to-string",["coalesce",["get","road_type"],["get","road_category"],""]]],""" +
        """${words(NaviFlowTiles.FAST_TYPES)},${NaviFlowTiles.FAST},${words(NaviFlowTiles.TOWN_TYPES)},${NaviFlowTiles.TOWN},${NaviFlowTiles.MAIN}]"""
    fun below(steps: DoubleArray) = """["<",$level,["match",$kind,${NaviFlowTiles.FAST},${steps[NaviFlowTiles.FAST]},""" +
        """${NaviFlowTiles.TOWN},${steps[NaviFlowTiles.TOWN]},${steps[NaviFlowTiles.MAIN]}]]"""
    return """["case",${below(NaviFlowTiles.STANDING)},2,${below(NaviFlowTiles.JAM)},1,${below(NaviFlowTiles.SLOW)},0,-1]"""
}

/**
 * F2: the traffic on the roads from TomTom's flow tiles through the map server's gate (handover: the gate passes
 * TomTom's own paths on, /verkehr/traffic/map/4/tile/flow/relative/{z}/{x}/{y}.pbf, layer "Traffic flow", traffic_level
 * 0 standing ... 1 free): only what is slow, as Google colours it - orange, red, dark red. Closed roads are not a colour
 * (dark red is standing traffic): small red crosses in a red ring along them, drawn by the screen (wish 17.11.2026). Under
 * the labels, beside the road for each direction; tiles of zoom 10-12 only, drawn larger beyond (each tile is a TomTom
 * call - the month's budget, TomTomBudget); none once the budget is used up.
 */
private fun withTraffic(context: Context, style: String, night: Boolean): String = runCatching {
    val base = net.prototux.aare.Settings(context).mapServer.trimEnd('/').ifBlank { return style }
    fun c(k: String) = Mate.karte(context, k, night)?.let(::hex) ?: "#FF00FF"
    val o = org.json.JSONObject(style)
    o.getJSONObject("sources").put("verkehr", org.json.JSONObject().put("type", "vector").put("minzoom", 10).put("maxzoom", 12)
        .put("tiles", org.json.JSONArray().put("$base/verkehr/traffic/map/4/tile/flow/relative/{z}/{x}/{y}.pbf")))
    val grade = trafficGrade()
    val layer = org.json.JSONObject("""{"id":"verkehr","type":"line","source":"verkehr","source-layer":"Traffic flow","minzoom":10,
        "filter":["all",["!",["has","road_closure"]],[">=",$grade,0]],
        "layout":{"line-cap":"round","line-join":"round"},
        "paint":{"line-color":["match",$grade,2,"${c("verkehr_steht")}",1,"${c("verkehr_stau")}","${c("verkehr_zaeh")}"],
          "line-width":["interpolate",["linear"],["zoom"],9,1.5,13,3,16,6], "line-opacity":0.45,
          "line-offset":["interpolate",["linear"],["zoom"],9,0.5,13,2,16,4]}}""")
    // under it a light edge a little wider (the map's main roads are reddish themselves)
    val edge = org.json.JSONObject(layer.toString()).put("id", "verkehr-kontur").apply {
        getJSONObject("paint").put("line-color", c("verkehr_kontur"))
            .put("line-width", org.json.JSONArray("""["interpolate",["linear"],["zoom"],9,3,13,5.5,16,9]"""))
    }
    val layers = o.getJSONArray("layers")
    val at = (0 until layers.length()).firstOrNull { layers.getJSONObject(it).optString("type") == "symbol" } ?: layers.length()
    val out = org.json.JSONArray()
    for (i in 0 until layers.length()) { if (i == at) { out.put(edge); out.put(layer) }; out.put(layers.get(i)) }
    if (at == layers.length()) { out.put(edge); out.put(layer) }
    o.put("layers", out); o.toString()
}.getOrElse { android.util.Log.w("MateNavi", "traffic layer: $it"); style }
/** Whether the device has the net now: a real network under it - Tailscale's VPN stays "connected and validated" with Wi-Fi and mobile data gone (16.11.2026). */
internal fun deviceOnline(context: Context): Boolean {
    // test builds: "offline" (debug_navi_offline) also picks the packages on the device as the map's source
    if (net.prototux.aare.BuildConfig.TEST_HOOKS && NaviDebug.offline) return false
    val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
    @Suppress("DEPRECATION")
    return cm.allNetworks.any { n -> cm.getNetworkCapabilities(n)?.let {
        it.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) && !it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)
    } == true }
}
/** Whether the device has the net now (a validated connection), followed while the screen shows. */
@Composable
internal fun rememberOnline(context: Context): Boolean {
    val cm = remember { context.getSystemService(android.net.ConnectivityManager::class.java) }
    fun now() = deviceOnline(context)
    var online by remember { mutableStateOf(now()) }
    DisposableEffect(cm) {
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: android.net.Network, c: android.net.NetworkCapabilities) { online = now() }
            override fun onLost(n: android.net.Network) { online = now() }
        }
        cm.registerNetworkCallback(android.net.NetworkRequest.Builder().build(), cb)
        onDispose { cm.unregisterNetworkCallback(cb) }
    }
    return online
}
private fun hex(c: Color) = String.format("#%06X", c.toArgb() and 0xFFFFFF)
