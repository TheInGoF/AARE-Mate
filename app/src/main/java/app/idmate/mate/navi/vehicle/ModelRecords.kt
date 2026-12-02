// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.vehicle

import android.content.Context
import app.idmate.mate.debug.ModelBook
import app.idmate.mate.link.DashData
import app.idmate.mate.navi.charge.ChargeRolling
import app.idmate.mate.navi.guide.NaviKeep
import org.json.JSONArray
import org.json.JSONObject

/**
 * System L-128: what the learned models see, written down with its circumstances ([ModelBook]) - so that a miss of the
 * forecast or an odd heating rate can be traced to its cause. Every key carries its unit; times are UTC to the minute.
 * Nothing here changes what the planning does, and nothing thrown here reaches it.
 */
internal object ModelRecords {
    private fun r(v: Double, digits: Int = 2): Any = if (v.isNaN() || v.isInfinite()) JSONObject.NULL else
        java.math.BigDecimal(v).setScale(digits, java.math.RoundingMode.HALF_UP).toDouble()
    private fun orNull(v: Any?): Any = v ?: JSONObject.NULL

    /** The car as the forecast was made with: which model, and the figures that decide what it says. */
    fun car(car: EnergyModel.Car): JSONObject = JSONObject()
        .put("capacity_wh", car.capacityWh).put("outside_c", r(car.outsideCelsius.toDouble(), 1)).put("gtx", car.gtx)
        .put("model", if (car.curve != null) "curve of IDmate" else "built-in physics")
        .put("recent_factor", r(car.recentFactor, 3)).put("trips_kwh100", orNull(car.consumptionKwh100?.let { r(it, 1) }))
        .put("curve_kmh_kwh100", orNull(car.curve?.let { c -> JSONArray().apply { c.forEach { (v, k) -> put(JSONArray().put(r(v, 0)).put(r(k, 1))) } } }))

    /**
     * A stretch driven between two charges: the level at its ends, what the car took against what the model said, and
     * what the forecast stood on - the hit list keeps only "missed by x % over y km" of it.
     */
    fun stretch(context: Context, s: ChargeRolling.Stretch, car: EnergyModel.Car) {
        runCatching {
            val now = System.currentTimeMillis()
            val levelAt = DashData.socAtMs(context)
            ModelBook.add(ModelBook.STRETCHES, JSONObject()
                .put("at_utc", ModelBook.utc(now)).put("end", if (s.charged) "charged" else "arrived")
                .put("km", r(s.km, 1)).put("level_from_pct", r(s.fromPercent, 1)).put("level_to_pct", r(s.toPercent, 1))
                .put("taken_pct", r(s.takenPercent)).put("model_pct", r(s.modelPercent)).put("missed_pct", r(s.takenPercent - s.modelPercent))
                .put("pace_pct", r(s.pacePercent)).put("scale", r(s.scale, 3)).put("in_hit_list", s.km >= ChargeBuffer.MIN_KM)
                .put("car", car(car))
                .put("outside_c_at_end", orNull(DashData.outsideCelsius(context)?.let { r(it, 1) }))
                .put("rain_known", NaviRain.active).put("weather_known", NaviKeep.weather != null).put("heights_known", NaviKeep.heights != null)
                .put("level_source", orNull(DashData.sourceOf(context, "soc")))
                .put("level_age_s", if (levelAt > 0) (now - levelAt) / 1000 else JSONObject.NULL))
        }
    }

    /**
     * A rise of the battery's temperature read by the watch: from where to where in how long, at which outside
     * temperature and from which source - and whether the rate was learned from, or why not.
     */
    fun heating(context: Context, rise: NaviPreheat.Watch.Rise?, rate: Double, outsideC: Double?, source: String?, heatingSeen: Boolean) {
        runCatching {
            val outcome = when {
                !heatingSeen -> "no heating seen (the drive's own warming)"
                outsideC == null -> "no outside temperature"
                rate !in NaviPreheat.MIN_RATE..NaviPreheat.MAX_RATE -> "not a heater's rate"
                else -> "learned"
            }
            ModelBook.add(ModelBook.HEATINGS, JSONObject()
                .put("at_utc", ModelBook.utc(System.currentTimeMillis())).put("rate_k_per_min", r(rate, 3))
                .put("battery_from_c", orNull(rise?.let { r(it.fromC, 1) })).put("battery_to_c", orNull(rise?.let { r(it.toC, 1) }))
                .put("minutes", orNull(rise?.let { r(it.minutes, 1) }))
                .put("outside_c", orNull(outsideC?.let { r(it, 1) })).put("band_c", orNull(outsideC?.let { NaviPreheat.Rates().bandOf(it) }))
                .put("source", orNull(source)).put("outcome", outcome))
        }
    }
}
