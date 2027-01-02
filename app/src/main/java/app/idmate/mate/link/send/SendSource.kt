// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import app.idmate.mate.link.Telemetry
import kotlin.math.abs
import kotlin.math.roundToInt

/** A value Mate can pass on: its name in the telegrams of the car's sources and in the stick's telegram to IDmate. */
enum class SendValue(val field: String, val key: String, val required: Boolean) {
    // what IDmate needs for trips, charges and the live view - always sent
    SOC("soc", "s", true), SPEED("speed", "v", true), POSITION("lat", "la", true), ODOMETER("odometer", "od", true),
    POWER("power", "p", true), CHARGING("charging", "c", true), BATTERY_TEMP("t_batt", "bt", true), OUTSIDE("t_ext", "et", true),
    RANGE("range", "r", true),
    // IDmate can keep these too; sent when wanted, as soon as a source tells them
    VOLTAGE("voltage", "u", false), CURRENT("current", "i", false), ENERGY_LEFT("soe", "se", false), CAPACITY("capacity", "ca", false),
    COUNTER("kwh_total", "kw", false), HVAC("hvac", "hk", false), CABIN("t_cabin", "ct", false),
}

/** Puts together the car as it is now from what its own sources told: the stick first, then Mate's own questions through an ELM module, without both Android Auto. Never IDmate's own values. */
internal class SendSource(private val telemetry: Telemetry, private val gap: () -> Double?, private val learn: (Double) -> Unit) {
    fun now(nowMs: Long, optional: Set<SendValue> = emptySet()): CarNow? {
        fun at(src: String) = listOf("speed", "soc", "charging", "power").mapNotNull { telemetry.from(src, it)?.tsMs }.maxOrNull()
            ?.takeIf { nowMs - it in -CLOCK_MS..STICK_MS }
        val car = telemetry.from(CAR, "speed")?.takeIf { nowMs - it.tsMs in -5_000..CAR_MS }
        // the two that read the car's bus give the same values in the same way
        val bus = listOf(STICK, OBD).firstOrNull { at(it) != null }
        val ts = bus?.let(::at) ?: car?.tsMs ?: return null
        fun value(field: String, within: Long = STICK_MS): Double? =
            bus?.let { telemetry.from(it, field) }?.takeIf { abs(ts - it.tsMs) <= within }?.let { (it.v as? Number)?.toDouble() }
        fun sign(field: String): Boolean? = bus?.let { telemetry.from(it, field) }?.takeIf { abs(ts - it.tsMs) <= STICK_MS }?.v as? Boolean
        val speed = value("speed") ?: (car?.v as? Number)?.toDouble()
        val near = if ((speed ?: 0.0) >= RowCapture.DRIVING) 3_000L else 60_000L
        val (lat, lon) = (if (bus == STICK) place(STICK, ts, near) else null) ?: place(CAR, nowMs, CAR_MS) ?: (null to null)
        return CarNow(ts / 1000, speed, lat, lon,
            heading = if (bus == STICK) null else (telemetry.from(CAR, "heading")?.takeIf { nowMs - it.tsMs <= CAR_MS }?.v as? Number)?.toDouble(),
            charging = sign("charging"), dc = sign("dc"), soc = value("soc"), power = value("power"), range = value("range"),
            odometer = odometer(bus, ts, nowMs), outside = value("t_ext"), battery = value("t_batt"),
            more = optional.filter { !it.required }.mapNotNull { o -> (value(o.field) ?: asked(o.field, ts))?.let { o.key to it } }.toMap())
    }

    /** A chosen value the stick does not tell over its live data, asked of it or of the car by Mate: some only once a minute. */
    private fun asked(field: String, ts: Long) = telemetry.from(OBD, field)?.takeIf { abs(ts - it.tsMs) <= ASKED_MS }?.let { (it.v as? Number)?.toDouble() }

    private fun place(src: String, at: Long, within: Long): Pair<Double, Double>? {
        val la = telemetry.from(src, "lat") ?: return null
        val lo = telemetry.from(src, "lon") ?: return null
        if (abs(at - la.tsMs) > within || la.tsMs != lo.tsMs) return null
        val a = (la.v as? Number)?.toDouble() ?: return null; val b = (lo.v as? Number)?.toDouble() ?: return null
        return if (a in -90.0..90.0 && b in -180.0..180.0 && (a != 0.0 || b != 0.0)) a to b else null
    }

    /** The bus's kilometres. The dashboard shows a few more: the difference is learned while both are there, without it nothing is guessed. */
    private fun odometer(source: String?, ts: Long, nowMs: Long): Double? {
        val bus = source?.let { telemetry.from(it, "odometer") }?.takeIf { abs(ts - it.tsMs) <= 900_000 }?.let { (it.v as? Number)?.toDouble() }
        val shown = telemetry.from(CAR, "odometer")?.takeIf { nowMs - it.tsMs <= CAR_MS }?.let { (it.v as? Number)?.toDouble() }
        if (bus != null) {
            if (shown != null && abs(shown - bus) < 1000) {
                val d = shown - bus; val before = gap()
                if (before == null || abs(d - before) >= 1.5) learn(d.roundToInt().toDouble())
            }
            return bus
        }
        val d = gap() ?: return null
        return shown?.minus(d)?.takeIf { it >= 0 }
    }

    companion object {
        const val STICK = "stick"
        const val OBD = "obd"
        const val CAR = "car"
        /** A standing car is told every 30 s over Bluetooth. */
        const val STICK_MS = 45_000L
        const val CAR_MS = 5_000L
        private const val ASKED_MS = 90_000L
        private const val CLOCK_MS = 120_000L
    }
}
