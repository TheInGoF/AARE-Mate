// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.vehicle

import android.content.Context
import app.idmate.mate.debug.ModelBook
import app.idmate.mate.link.DashData
import app.idmate.mate.link.ReadApiCall
import app.idmate.mate.navi.charge.NaviPace
import app.idmate.mate.navi.route.NaviWayTime
import app.idmate.mate.trips.TripStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * System L-128 (02.12.2026: "die Modelldaten downloadbar machen, und ein LLM soll dann die Datenanalyse nachvollziehen
 * und selber logische Schlussfolgerungen machen können. Damit schärfen wir das Modell"): the model data as one JSON
 * file, saved from the page "Mein Fahrzeug". It holds what the three models say (consumption and range, charging power,
 * warming the battery) worked out with the planning's own functions, what was learned on the tablet and what it was
 * learned from ([ModelBook]), the consumption model as IDmate served it, the log's lines on the plans - and, fetched
 * with the vehicle's access, IDmate's own part: every trip with what the model says for it (model_data on the server).
 *
 * Made to be worked through by an analyst - a program or a person: every key carries its unit, times are UTC to the
 * minute, tables are {"columns": [...], "rows": [[...]]}, and "about" says how each figure comes about and what is not
 * learned at all. No positions, names, addresses, tokens or server addresses.
 */
internal object ModelExport {
    const val FORMAT = "mate-model-data/1"
    private const val LOG_LINES = 400
    /** The server builds its part from a year of trips and its time series: the first call after a drive takes a while. */
    private const val SERVER_WAIT_MS = 120_000
    private const val SERVER_MAX_BYTES = 8 * 1024 * 1024
    private val TEMPS_C = listOf(-10.0, 0.0, 10.0, 20.0, 30.0)
    private val BATTERY_C = listOf(-5.0, 0.0, 5.0, 10.0, 15.0, 20.0, 25.0)

    /** All the export reads, so [build] can be worked out without a device (and tested). */
    class Input(val nowMs: Long, val version: String, val car: EnergyModel.Car, val levelKnown: Boolean, val variant: String, val useIdmateCurve: Boolean,
                val rates: NaviPreheat.Rates, val hits: List<ChargeBuffer.Sample>, val cruiseKmh: Double?, val townSurcharge: Double,
                val served: JSONObject?, val records: Map<String, List<JSONObject>>, val log: List<String>, val batteryC: Double?,
                /** System I-160: the tablet's own trip and charge book (it holds the charges of before the records began). */
                val trips: List<TripStore.TripRow> = emptyList(), val charges: List<TripStore.ChargeRow> = emptyList(),
                /** The consumption model was fetched for this file (none was held: away from the car, or longer than an hour ago). */
                val modelFetchedNow: Boolean = false)

    /** The kinds of records the file shows (charges are not kept one by one on the tablet: the book and the server have them). */
    private val RECORDS = listOf(ModelBook.STRETCHES, ModelBook.HEATINGS, ModelBook.MODELS)
    private const val BOOK_ROWS = 300

    fun collect(context: Context, version: String, scrub: (String) -> String): Input {
        val s = net.prototux.aare.Settings(context)
        NaviWayTime.load(context)
        // System I-160: without a model held (away from the car, or an hour since) the one IDmate serves now is fetched -
        // the file's tables shall show the model the planning takes on the road, not the built-in physics
        val fetched = DashData.energy(context) == null && runCatching {
            ReadApiCall.call(context, "/energy-model")?.takeIf { it.contains("\"energy_model\"") }?.let { raw ->
                DashData.energyModelFetched(context, raw); ModelBook.telegram(raw); true } ?: false
        }.getOrDefault(false)
        ModelBook.flush()
        val book = runCatching { TripStore.get(context) }.getOrNull()
        val log = net.prototux.aare.DiagLog.lines.value.map(net.prototux.aare.DiagLog::parse)
            .filter { it.area == "CHARGE" || it.text.startsWith("eta:") || it.text.startsWith("trip:") || it.text.startsWith("traffic flow") }
            .takeLast(LOG_LINES).map { "${it.stamp}${it.area} ${scrub(it.text)}" }
        val car = CarDataService.car(context)
        return Input(System.currentTimeMillis(), version, car ?: CarDataService.modelAt(context, 50.0), car != null, s.evVariant, s.evUseIdmateCurve,
            NaviPreheat.Rates.of(context), ChargeBuffer.of(context).samples, NaviPace.cruise(context), NaviWayTime.surcharge,
            ModelBook.telegramKept(), RECORDS.associateWith { ModelBook.read(it) }, log, DashData.batteryCelsius(context),
            runCatching { book?.trips(BOOK_ROWS) }.getOrNull().orEmpty(), runCatching { book?.charges(BOOK_ROWS) }.getOrNull().orEmpty(), fetched)
    }

    private fun r(v: Double, digits: Int = 2): Any = if (v.isNaN() || v.isInfinite()) JSONObject.NULL else
        java.math.BigDecimal(v).setScale(digits, java.math.RoundingMode.HALF_UP).toDouble()
    private fun table(columns: List<String>, rows: List<List<Any?>>) = JSONObject().put("columns", JSONArray(columns))
        .put("rows", JSONArray().apply { rows.forEach { row -> put(JSONArray().apply { row.forEach { put(it ?: JSONObject.NULL) } }) } })
    private fun part(make: () -> Any): Any = runCatching(make).getOrElse { JSONObject().put("error", "${it.javaClass.simpleName}: ${it.message}") }

    private fun about() = JSONObject()
        .put("purpose", "Everything the tablet's vehicle models say and rest on, to recompute them and to find where a model is wrong and why.")
        .put("conventions", JSONObject()
            .put("time", "UTC to the minute, e.g. 2026-12-02T07:41Z; the log's lines carry the tablet's own clock (day/month hour:minute:second)")
            .put("units", "in every key: _km, _kmh, _kwh100 (kWh per 100 km), _wh, _kw, _c, _pct, _min, _s, _k_per_min")
            .put("tables", "{columns: [...], rows: [[...]]}; null = not known")
            .put("percent", "level and its differences in percent of the usable battery (car.capacity_wh)")
            .put("privacy", "no positions, names, addresses, tokens or server addresses"))
        .put("models", JSONObject()
            .put("consumption", "car.model says which: 'curve of IDmate' = kWh/100 km by the trip's average speed at the outside temperature " +
                "of the moment it was served (model_served), times car.recent_factor (what the last hours took against it, 0.8..1.3); " +
                "'built-in physics' = rolling and air drag of the car scaled by its trips' average (0.85..1.10). Along a route Mate adds " +
                "climb, wind, the change of the outside temperature and rain per piece. IDmate fits the curve: see server.about.")
            .put("charging", "The charge curve and temperature factors use valid IDmate measurements where available and built-in values elsewhere. " +
                "The trip planning counts with the warm curve only; the share is used for the warming advice and the page.")
            .put("preheating", "learned: the heater's warming rate per band of outside temperature (learned.heating_rates, from records.heatings). " +
                "Built in: heater power and the targets weighed (tables.preheating).")
            .put("accuracy", "learned: per stretch between two charges the percent the car took more than the model said (learned.hit_list); " +
                "since this version each stretch is also kept with its circumstances (records.stretches).")
            .put("arrival_time", "learned: a share more than the route service's time on town roads (learned.town_surcharge), from clock " +
                "time against the service's time of each guided drive."))
        .put("checks", JSONArray()
            .put(JSONObject().put("id", "M1").put("question", "Is a stretch's miss a matter of speed, cold, the model in use or the level's reading?")
                .put("use", "records.stretches: missed_pct against km, pace_pct, car.outside_c, car.model, car.recent_factor, level_age_s"))
            .put(JSONObject().put("id", "M2").put("question", "Is the model too optimistic or too pessimistic overall?")
                .put("use", "learned.hit_list.mean_missed_pct_per_100km (signed) and rms; records.stretches.scale"))
            .put(JSONObject().put("id", "M3").put("question", "Is the heating rate plausible, and from which rises does it come?")
                .put("use", "records.heatings (outcome, minutes, battery_from_c/to_c, outside_c) against learned.heating_rates"))
            .put(JSONObject().put("id", "M4").put("question", "Does the tablet say what the server's model says?")
                .put("use", "tables.consumption against server.data.consumption.served_to_the_app and its model; model_served.age_min"))
            .put(JSONObject().put("id", "M5").put("question", "Does the built-in charging curve fit the real charges?")
                .put("use", "tables.charging against server.data.charging.charges (per percent: kw, batt_c)"))
            .put(JSONObject().put("id", "M6").put("question", "Is the arrival said right, and does the town surcharge fit?")
                .put("use", "log lines starting with 'eta:' (said, drove, the route service's time, town roads) and learned.town_surcharge")))

    /** The file's own part (without the server's): pure, from [i] alone. */
    fun build(i: Input): JSONObject {
        val car = i.car
        val o = JSONObject().put("format", FORMAT).put("made_utc", ModelBook.utc(i.nowMs)).put("mate", i.version).put("about", about())
        o.put("settings", JSONObject().put("variant", i.variant).put("use_idmate_curve", i.useIdmateCurve))
        o.put("car", part { ModelRecords.car(car).put("level_known", i.levelKnown).put("level_pct", if (i.levelKnown) r(car.socPercent, 1) else JSONObject.NULL)
            .put("battery_c", i.batteryC?.let { r(it, 1) } ?: JSONObject.NULL)
            .put("note", "the car the planning reckons with now; without a level of late the page takes 50 % and the models need none") })
        o.put("model_served", part { i.served?.let { s -> JSONObject(s.toString()).put("age_min", r((i.nowMs - s.optLong("received_ms")) / 60_000.0, 0))
            .put("fetched_for_this_file", i.modelFetchedNow).apply { remove("received_ms") } }
            ?: JSONObject().put("note", "no consumption model of IDmate at hand (no access, or the server could not be reached): the tables " +
                "below show the built-in physics, not what the planning takes with IDmate's curve") })
        o.put("learned", part { learned(i) })
        o.put("tables", part { tables(i) })
        o.put("constants", part { constants() })
        o.put("records", part { JSONObject().apply {
            i.records.forEach { (k, v) -> put(k, JSONArray(v)) }
            put("note", "kept from Mate 2.5.41 on, newest last: a stretch driven between two charges, a rise of the battery's temperature, " +
                "the consumption model whenever what lasts of it changed. Empty until the car has driven with it. Charges are not here: " +
                "see book.charges (the tablet's own) and server.data.charging (the server's book of the year, and the fast charges one by one).")
        } })
        o.put("book", part { book(i) })
        o.put("log", part { JSONObject().put("lines", JSONArray(i.log)).put("note", "the diagnosis log's lines on charging plans, the hit list, " +
            "the battery's warming, arrival times and the traffic flow; names and private values taken out") })
        o.put("summary", part { JSONObject()
            .put("model", if (car.curve != null) "curve of IDmate" else "built-in physics")
            .put("hit_list_stretches", i.hits.size).put("heating_rates", i.rates.learnedCount())
            .put("records", JSONObject().apply { i.records.forEach { (k, v) -> put(k, v.size) } })
            .put("book_trips", i.trips.size).put("book_charges", i.charges.size).put("log_lines", i.log.size)
            .put("where_the_charges_are", "book.charges (the tablet's own charge book) and server.data.charging: book.charges (every charge " +
                "of the year), charges (the fast charges one by one, per percent of level)") })
        return o
    }

    /** The tablet's own trip and charge book, newest first - without where (no positions, no names of places). */
    private fun book(i: Input): JSONObject {
        fun min(a: Long, b: Long) = if (b > a) r((b - a) / 60_000.0, 0) else JSONObject.NULL
        fun n(v: Double?, digits: Int = 1): Any = v?.let { r(it, digits) } ?: JSONObject.NULL
        return JSONObject()
            .put("trips", table(listOf("start_utc", "min", "km", "level_from_pct", "level_to_pct", "kwh", "kwh100", "max_kmh"), i.trips.map { t ->
                listOf(ModelBook.utc(t.startMs), min(t.startMs, t.endMs), n(t.distanceKm), n(t.socStart), n(t.socEnd), n(t.energyKwh, 2), n(t.consumption), n(t.maxKmh, 0)) }))
            .put("charges", table(listOf("start_utc", "min", "dc", "level_from_pct", "level_to_pct", "kwh", "max_kw", "source", "cut"), i.charges.map { c ->
                listOf(ModelBook.utc(c.startMs), min(c.startMs, c.endMs), c.dc ?: JSONObject.NULL, n(c.socStart), n(c.socEnd), n(c.energyKwh, 2), n(c.maxKw),
                    c.source.name, c.cut) }))
            .put("note", "what the tablet itself saw while connected to the car, the newest $BOOK_ROWS of each. A charge of source STICK was " +
                "watched (energy and peak power from the stick's power); one of source LEVEL was found afterwards from the level alone - no " +
                "energy, no power, and its start is the end of the trip before, so its minutes are not the charging time. cut: the car went " +
                "away while it still charged. The server's book (server.data.charging.book) is the fuller one.")
    }

    private fun learned(i: Input): JSONObject {
        val counted = i.hits.filter { it.km >= ChargeBuffer.MIN_KM }
        val per = counted.map { it.missedPercent / it.km * 100.0 }
        val hit = JSONObject()
            .put("samples", table(listOf("missed_pct", "km"), i.hits.map { listOf(r(it.missedPercent), r(it.km, 1)) }))
            .put("counted", counted.size).put("needed", ChargeBuffer.MIN_SAMPLES)
            .put("mean_missed_pct_per_100km", if (per.isEmpty()) JSONObject.NULL else r(per.average()))
            .put("rms_missed_pct_per_100km", if (per.isEmpty()) JSONObject.NULL else r(Math.sqrt(per.sumOf { it * it } / per.size)))
            .put("note", "missed_pct > 0: the car took more than the model said. The rms sets the +- of the arrival tile from " +
                "${ChargeBuffer.MIN_SAMPLES} stretches of ${ChargeBuffer.MIN_KM.toInt()} km or more; the plan gets no buffer from it.")
        val bands = JSONArray()
        i.rates.bands().toSortedMap().forEach { (band, l) ->
            val sorted = l.sorted()
            bands.put(JSONObject().put("outside_from_c", band).put("outside_to_c", band + NaviPreheat.Rates.BAND_C).put("n", l.size)
                .put("rates_k_per_min", JSONArray(l.map { r(it) }))
                .put("median_k_per_min", r(if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2))
                .put("used_k_per_min", r(i.rates.at(band + 0.5))))
        }
        return JSONObject().put("hit_list", hit)
            .put("heating_rates", JSONObject().put("bands", bands).put("at_the_outside_temperature_now_k_per_min", r(i.rates.at(i.car.outsideCelsius.toDouble())))
                .put("note", "the rate used is the median of a band's last ${NaviPreheat.Rates.KEEP}; missing bands interpolate between neighbours or use the nearest at the edges; sparse bands are capped before interpolation"))
            .put("cruise_kmh", i.cruiseKmh?.let { r(it, 1) } ?: JSONObject.NULL)
            .put("town_surcharge", JSONObject().put("share", r(i.townSurcharge, 4)).put("start", NaviWayTime.START)
                .put("note", "the route service's time x (1 + share x weight), weight 1 up to ${NaviWayTime.TOWN_KMH.toInt()} km/h of a step, " +
                    "0 from ${NaviWayTime.OPEN_KMH.toInt()} km/h"))
    }

    private fun tables(i: Input): JSONObject {
        val car = i.car
        val now = car.outsideCelsius.toDouble()
        val consumption = table(listOf("kmh", "kwh100_now", "range_km_full_battery_now", "head_wind_20kmh_pct") + TEMPS_C.map { "kwh100_at_${it.toInt()}c" },
            VehicleModels.SPEEDS.map { v ->
                val k = VehicleModels.kwh100(car, v)
                listOf<Any?>(v, r(k), r(VehicleModels.rangeKm(car, k), 0), r(VehicleModels.windPercent(car, v), 1)) + TEMPS_C.map { r(VehicleModels.kwh100(car, v, it)) }
            })
        val charging = table(listOf("level_pct") + BATTERY_C.map { "kw_battery_${it.toInt()}c" },
            VehicleModels.LEVELS.map { p -> listOf<Any?>(p) + BATTERY_C.map { r(VehicleModels.chargeKw(car, VehicleModels.CHARGER_KW, p, it), 1) } })
        val minutes = table(listOf("battery_c", "minutes_${VehicleModels.FROM_PCT.toInt()}_to_${VehicleModels.TO_PCT.toInt()}_pct", "power_share"),
            BATTERY_C.map { listOf(it, r(VehicleModels.chargeMinutes(car, it), 1), r(NaviPreheat.powerShare(it, car.shareTable), 3)) })
        val preheating = JSONArray()
        for (b in BATTERY_C.filter { it < NaviPreheat.TARGET_C }) {
            val rate = i.rates.at(now)
            val h = VehicleModels.heat(car, b, rate)
            preheating.put(JSONObject().put("battery_c", b).put("rate_k_per_min", r(rate))
                .put("weighed", table(listOf("target_c", "heat_min", "heat_kwh", "saves_min"), h.weighed.map { listOf(it.targetC, r(it.minutes, 1), r(it.kwh), r(it.saves, 1)) }))
                .put("mates_pick_c", h.pick?.targetC ?: JSONObject.NULL))
        }
        return JSONObject()
            .put("consumption", consumption.put("note", "worked out with the planning's own functions for the car above; outside now ${r(now, 1)} C"))
            .put("charging", charging.put("note", "kW into the battery at a ${VehicleModels.CHARGER_KW} kW charger: effective curve x effective share by battery temperature"))
            .put("charging_time", minutes)
            .put("preheating", JSONObject().put("examples", preheating).put("note", "a charge from ${VehicleModels.HEAT_FROM_PCT.toInt()} to " +
                "${VehicleModels.TO_PCT.toInt()} % at ${VehicleModels.CHARGER_KW} kW: each target with the minutes and kWh of warming and the minutes it saves all told"))
    }

    private fun constants() = JSONObject()
        .put("hit_list", JSONObject().put("MIN_SAMPLES", ChargeBuffer.MIN_SAMPLES).put("MIN_KM", ChargeBuffer.MIN_KM))
        .put("preheating", JSONObject().put("MIN_RATE_K_PER_MIN", NaviPreheat.MIN_RATE).put("MAX_RATE_K_PER_MIN", NaviPreheat.MAX_RATE)
            .put("TARGET_C", NaviPreheat.TARGET_C).put("BAND_C", NaviPreheat.Rates.BAND_C).put("KEEP_PER_BAND", NaviPreheat.Rates.KEEP)
            .put("WATCH_RISE_C", NaviPreheat.Watch.RISE_C).put("WATCH_WINDOW_MIN", NaviPreheat.Watch.WINDOW_MIN).put("WATCH_MIN_SPAN_MIN", NaviPreheat.Watch.MIN_SPAN_MIN))
        .put("arrival_time", JSONObject().put("TOWN_KMH", NaviWayTime.TOWN_KMH).put("OPEN_KMH", NaviWayTime.OPEN_KMH).put("START", NaviWayTime.START)
            .put("LEAST", NaviWayTime.LEAST).put("MOST", NaviWayTime.MOST))

    /**
     * IDmate's part, as the server sent it (not parsed here: it can be large), or null with the reason why it is
     * missing. Blocks, up to two minutes - off the main thread.
     */
    fun server(context: Context): Pair<String?, String> = runCatching {
        val raw = ReadApiCall.call(context, "/model-data", maxBytes = SERVER_MAX_BYTES, readTimeoutMs = SERVER_WAIT_MS)
        when {
            raw == null -> null to "no IDmate access set up, or the server is older than 1.2.364 and knows no model data"
            !raw.trimStart().startsWith("{") -> null to "the server's answer was not the model data"
            else -> raw to "from IDmate"
        }
    }.getOrElse { null to "IDmate could not be reached: ${it.javaClass.simpleName}" }

    /** The file: [mate]'s part with the server's put in as it came ("server"), or the reason it is missing ("server_missing"). */
    fun write(out: java.io.OutputStream, mate: JSONObject, serverRaw: String?, serverNote: String) {
        // System I-160: the server's own summary beside the tablet's at the top - a reader of the top alone saw "no charges"
        val top = JSONObject(mate.toString())
        if (serverRaw == null) top.put("server_missing", serverNote)
        else runCatching { JSONObject(serverRaw).optJSONObject("data")?.optJSONObject("summary") }.getOrNull()
            ?.let { top.optJSONObject("summary")?.put("server", it) }
        val own = top.toString()
        val w = out.bufferedWriter(Charsets.UTF_8)
        if (serverRaw == null) w.write(own)
        else { w.write(own.substring(0, own.length - 1)); w.write(",\"server\":"); w.write(serverRaw.trim()); w.write("}") }
        w.flush()
    }
}
