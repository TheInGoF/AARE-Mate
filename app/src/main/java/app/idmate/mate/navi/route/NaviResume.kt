// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import app.idmate.mate.core.GeoMath
import android.content.Context
import androidx.core.content.edit
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeRolling
import app.idmate.mate.navi.charge.ChargeSpeed
import app.idmate.mate.navi.charge.Charger
import app.idmate.mate.navi.charge.ChargerIndex
import app.idmate.mate.navi.charge.NaviChargeAskRules
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.navi.search.Places
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.spatialk.geojson.Position

/**
 * The trip being guided, kept over a lost connection (16.11.2026, the night run: at a charging stop the car is switched
 * off, the projection ends and the route was gone - Google Maps and ABRP offer to go on). Saved when a real trip starts,
 * dropped on arrival and when the driver ends it; offered for [VALID_MS] after. Since Navi L-055 the charging stops and
 * the route's line are kept too, so a trip going on soon after keeps its plan.
 */
internal object NaviResume {
    /**
     * [kind] the route's kind, [stops] the charging stops of the plan, [line] the route as it ran (thinned) - kept since
     * Navi L-055 (27.11.2026: "wenn die Route einfach fortgeführt werden kann und er nicht eine neue Route und Berechnung
     * berechnet … Problem ist natürlich jetzt unser App-Update"): the trip goes on over the same stops after a stop or an
     * update of the app, with one request for the way from where the car is. Empty from a save before.
     */
    class Saved(val place: Places.Place, val own: List<Pair<Position, String>>, val atMillis: Long,
                val kind: String? = null, val stops: List<ChargePlanner.Stop> = emptyList(), val line: List<Position> = emptyList(),
                /** Navi L-056: the speeds recommended per stretch, kept with the trip */
                val speeds: ChargeSpeed.Legs? = null,
                /** Navi L-077 (c): the destination's least level the trip was planned with (NaviKeep.arriveLeast), null: the reserve */
                val arriveLeast: Double? = null,
                /** Navi L-077 (e): what the car took against the model on this trip so far (ChargeRolling.learned) */
                val learned: ChargeRolling.Learned? = null,
                /** Navi L-077: the driver's answers to the questions on the way ("15 Min. Ruhe", each "Weiter so") */
                val asked: NaviChargeAskRules.Saved? = null,
                /** Navi L-082: what a trip from IDmate was planned with, for this trip only; null: as set in Mate */
                val rules: TripRules? = null) {
        /** The charging stops still ahead of [here]: along the saved line beyond the car, not the one it stands at. */
        fun stopsAhead(here: Position): List<ChargePlanner.Stop> {
            if (stops.isEmpty()) return emptyList()
            if (line.size < 2) return stops.filter { GeoMath.metres(it.charger.at, here) > AT_STOP_M }
            val along = alongOf(line)
            val me = NaviStops.position(line, here).sample(along)
            val places = NaviStops.positions(line, stops.map { it.charger.at })
            return stops.filterIndexed { i, stop ->
                GeoMath.metres(stop.charger.at, here) > AT_STOP_M && places[i].sample(along) > me + PASSED_M
            }
        }
    }

    /** A stop this near the car is the one it stands at (it charged there); passed by this much along the line, behind it. */
    const val AT_STOP_M = 400.0
    const val PASSED_M = 200.0
    /** The line kept with a point at least this far from the one before. */
    const val LINE_STEP_M = 150.0

    private fun alongOf(l: List<Position>): DoubleArray = DoubleArray(l.size).also { m -> for (i in 1 until l.size) m[i] = m[i - 1] + GeoMath.metres(l[i - 1], l[i]) }

    /** [l] with a point every [LINE_STEP_M] or so (and its end). */
    fun thin(l: List<Position>): List<Position> {
        if (l.size < 3) return l
        val out = arrayListOf(l.first())
        for (i in 1 until l.size - 1) if (GeoMath.metres(out.last(), l[i]) >= LINE_STEP_M) out += l[i]
        out += l.last()
        return out
    }

    private fun prefs(c: Context) = c.getSharedPreferences("navi_resume", Context.MODE_PRIVATE)

    fun save(c: Context, place: Places.Place, own: List<Pair<Position, String>>, nowMillis: Long = System.currentTimeMillis(),
             kind: String? = null, stops: List<ChargePlanner.Stop> = emptyList(), line: List<Position> = emptyList(),
             speeds: ChargeSpeed.Legs? = null, arriveLeast: Double? = null, learned: ChargeRolling.Learned? = null,
             asked: NaviChargeAskRules.Saved? = null, rules: TripRules? = null) {
        val j = JSONObject().put("at", nowMillis).put("place", JSONObject().put("id", place.id).put("category", place.category)
            .put("name", place.name).put("address", place.address).put("lat", place.lat).put("lon", place.lon))
            .put("own", JSONArray(own.map { (p, n) -> JSONObject().put("lat", p.latitude).put("lon", p.longitude).put("name", n) }))
        if (kind != null) j.put("kind", kind)
        if (stops.isNotEmpty()) j.put("stops", JSONArray(stops.map { s -> JSONObject().put("lat", s.charger.at.latitude).put("lon", s.charger.at.longitude)
            .put("kw", s.charger.kw).put("points", s.charger.points).put("operator", s.charger.operator).put("atM", s.atM)
            .put("arrive", s.arrivePercent).put("leave", s.leavePercent).put("minutes", s.chargeMinutes).put("over", s.overLimit) }))
        if (speeds != null) j.put("speeds", JSONObject().put("end", speeds.toEnd).put("chargers", JSONArray(speeds.toCharger.map { (p, k) ->
            JSONObject().put("lat", p.latitude).put("lon", p.longitude).put("kmh", k) })))
        if (arriveLeast != null) j.put("arriveLeast", arriveLeast)
        if (learned != null) j.put("learned", JSONObject().put("taken", learned.takenPercent).put("model", learned.modelPercent).put("km", learned.km))
        if (asked != null && (asked.quietUntilMs > 0 || asked.kept.isNotEmpty())) j.put("asked", JSONObject().put("quietUntil", asked.quietUntilMs)
            .put("kept", JSONArray(asked.kept.map { (p, arrive) -> JSONObject().put("kind", p.kind.name).put("at", p.at).put("arrive", arrive) })))
        if (rules != null) j.put("rules", rules.toJson())
        if (line.size >= 2) j.put("line", JSONArray(thin(line).flatMap { listOf(Math.round(it.latitude * 1e5) / 1e5, Math.round(it.longitude * 1e5) / 1e5) }))
        prefs(c).edit { putString("trip", j.toString()) }
    }

    fun load(c: Context, nowMillis: Long = System.currentTimeMillis()): Saved? = runCatching {
        val j = JSONObject(prefs(c).getString("trip", null) ?: return null)
        val at = j.getLong("at")
        if (nowMillis - at > VALID_MS) { clear(c); return null }
        val p = j.getJSONObject("place")
        val own = j.optJSONArray("own")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let {
            Position(longitude = it.getDouble("lon"), latitude = it.getDouble("lat")) to it.optString("name") } } }.orEmpty()
        val stops = j.optJSONArray("stops")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            ChargePlanner.Stop(Charger(Position(longitude = o.getDouble("lon"), latitude = o.getDouble("lat")), o.getInt("kw"), o.optInt("points"),
                o.optString("operator")), o.optDouble("atM"), o.optDouble("arrive"), o.optDouble("leave"), o.optDouble("minutes"), o.optBoolean("over")) } } }.orEmpty()
        val line = j.optJSONArray("line")?.let { a -> (0 until a.length() / 2).map { i -> Position(longitude = a.getDouble(2 * i + 1), latitude = a.getDouble(2 * i)) } }.orEmpty()
        val speeds = j.optJSONObject("speeds")?.let { o -> ChargeSpeed.Legs(o.optJSONArray("chargers")?.let { a -> (0 until a.length()).map { i ->
            a.getJSONObject(i).let { Position(longitude = it.getDouble("lon"), latitude = it.getDouble("lat")) to it.getInt("kmh") } } }.orEmpty(),
            o.getInt("end")) }
        val least = if (j.has("arriveLeast")) j.optDouble("arriveLeast").takeIf { !it.isNaN() } else null
        val learned = j.optJSONObject("learned")?.let { o -> ChargeRolling.Learned(o.optDouble("taken"), o.optDouble("model"), o.optDouble("km")) }
            ?.takeIf { !it.takenPercent.isNaN() && !it.modelPercent.isNaN() && !it.km.isNaN() }
        val asked = j.optJSONObject("asked")?.let { o -> NaviChargeAskRules.Saved(o.optLong("quietUntil"), o.optJSONArray("kept")?.let { a ->
            (0 until a.length()).mapNotNull { i -> a.getJSONObject(i).let { k ->
                val kind = runCatching { NaviChargeAskRules.Kind.valueOf(k.optString("kind")) }.getOrNull()
                val arrive = k.optDouble("arrive")
                if (kind == null || arrive.isNaN()) null else NaviChargeAskRules.Problem(kind, k.optString("at")) to arrive } }.toMap() }.orEmpty()) }
        val place = Places.Place(p.optString("id"), p.optString("category"), p.optString("name"), p.optString("address"), p.getDouble("lat"), p.getDouble("lon"))
        Saved(place, own, at, j.optString("kind").ifBlank { null }, stops, line, speeds, least, learned, asked,
            j.optJSONObject("rules")?.let { TripRules.read(it, place) })
    }.getOrNull()

    fun clear(c: Context) { prefs(c).edit { remove("trip") }; clearKept(c) }

    /**
     * Navi I-090: the trip as it is kept now, for [held] (a copy loaded before): the same object while nothing changed, null
     * once it was cleared (ended by the driver, arrived), the newer one when it was saved again since.
     */
    fun current(c: Context, held: Saved?, nowMillis: Long = System.currentTimeMillis()): Saved? {
        val now = load(c, nowMillis) ?: return null
        return if (held != null && now.atMillis == held.atMillis) held else now
    }
    /** Navi I-082: the way on and the charge target kept at a charging stop - done with once the car left it, or a new trip began. */
    fun clearKept(c: Context) { prefs(c).edit { remove("way"); remove("target") }; runCatching { wayFile(c).delete() } }

    /**
     * Navi I-082 (29.11.2026: "wenn ich die Route fortsetze, dass einfach sofort alles da ist, statt sich erst darauf zu
     * berufen, was der Server so antwortet"): the way on from a charging stop, asked for while the car stands there -
     * Valhalla's answer as it came ([NaviSession.routeOf]), where it starts, what each waypoint is (I-081) and the
     * charger it starts at. Kept with the trip; the trip goes on from it without a request.
     */
    class Way(val from: Position, val atMillis: Long, val kind: String?, val vias: List<NaviSession.Via>, val bytes: ByteArray) {
        /** Usable for a car at [here]: it starts where the car stands and is not too old. */
        fun usableAt(here: Position, nowMillis: Long = System.currentTimeMillis()) =
            GeoMath.metres(from, here) <= WAY_NEAR_M && nowMillis - atMillis in 0..WAY_VALID_MS
        /** Over the same stops as [stops] (the chargers still ahead) - a plan changed since is asked for anew. */
        fun over(stops: List<ChargePlanner.Stop>): Boolean {
            val mine = vias.filter { it.charger }.map { it.at }
            return mine.size == stops.size && mine.indices.all { i ->
                GeoMath.metres(stops[i].charger.at, mine[i]) < NaviTripPlan.OWN_AT_CHARGER_M
            }
        }
    }
    private fun wayFile(c: Context) = java.io.File(c.filesDir, "navi_way_on.json")

    fun saveWay(c: Context, from: Position, kind: String?, vias: List<NaviSession.Via>, bytes: ByteArray, nowMillis: Long = System.currentTimeMillis()) {
        runCatching {
            wayFile(c).writeBytes(bytes)
            prefs(c).edit { putString("way", JSONObject().put("at", nowMillis).put("lat", from.latitude).put("lon", from.longitude).put("kind", kind)
                .put("vias", JSONArray(vias.map { JSONObject().put("lat", it.at.latitude).put("lon", it.at.longitude).put("charger", it.charger) })).toString()) }
        }
    }

    fun loadWay(c: Context): Way? = runCatching {
        val j = JSONObject(prefs(c).getString("way", null) ?: return null)
        val f = wayFile(c).takeIf { it.exists() } ?: return null
        val vias = j.optJSONArray("vias")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let {
            NaviSession.Via(Position(longitude = it.getDouble("lon"), latitude = it.getDouble("lat")), it.optBoolean("charger")) } } }.orEmpty()
        Way(Position(longitude = j.getDouble("lon"), latitude = j.getDouble("lat")), j.getLong("at"), j.optString("kind").ifBlank { null }, vias, f.readBytes())
    }.getOrNull()

    /**
     * Navi I-082 ("mit wie viel Prozent ich dort abfahren sollte, um mit der Route weiterzumachen"): the charge target last
     * worked out at a charging stop ([NaviKeep.ChargeTarget]) and the charger - shown at once when the car comes back on
     * there, before the trip is guided again; the minutes from the level then.
     */
    class Target(val at: Position, val kw: Int, val percent: Double, val arrivePercent: Double, val toCharger: Boolean, val toName: String?,
                 val kmh: Int?, val beyondMax: Boolean, val atMillis: Long) {
        fun now(soc: Double?, minutes: (Double, Double) -> Double): NaviKeep.ChargeTarget {
            val ready = soc != null && soc >= percent
            return NaviKeep.ChargeTarget(percent, if (ready || soc == null) 0.0 else minutes(soc, percent),
                if (ready) arrivePercent + (soc - percent) else arrivePercent, toCharger, toName, kmh, beyondMax, ready)
        }
    }

    fun saveTarget(c: Context, at: Position, kw: Int, t: NaviKeep.ChargeTarget, soc: Double, nowMillis: Long = System.currentTimeMillis()) {
        // the level at the end when charged to the target (one found reached says the level from the level now)
        val arrive = if (t.ready) t.arrivePercent - (soc - t.percent) else t.arrivePercent
        prefs(c).edit { putString("target", JSONObject().put("lat", at.latitude).put("lon", at.longitude).put("kw", kw).put("percent", t.percent)
            .put("arrive", arrive).put("toCharger", t.toCharger).put("toName", t.toName).put("kmh", t.kmh ?: -1).put("beyond", t.beyondMax)
            .put("at", nowMillis).toString()) }
    }

    fun loadTarget(c: Context, nowMillis: Long = System.currentTimeMillis()): Target? = runCatching {
        val j = JSONObject(prefs(c).getString("target", null) ?: return null)
        val at = j.getLong("at")
        if (nowMillis - at !in 0..VALID_MS) return null
        Target(Position(longitude = j.getDouble("lon"), latitude = j.getDouble("lat")), j.optInt("kw"), j.getDouble("percent"), j.getDouble("arrive"),
            j.optBoolean("toCharger"), j.optString("toName").ifBlank { null }, j.optInt("kmh", -1).takeIf { it > 0 }, j.optBoolean("beyond"), at)
    }.getOrNull()

    /** The way kept starts this close to the car (it stands at the charger it was asked from). */
    const val WAY_NEAR_M = 300.0
    /** A way kept is taken for this long (a charging stop, a night at a hotel's charger). */
    const val WAY_VALID_MS = 12 * 60 * 60 * 1000L

    const val VALID_MS = 12 * 60 * 60 * 1000L
}
