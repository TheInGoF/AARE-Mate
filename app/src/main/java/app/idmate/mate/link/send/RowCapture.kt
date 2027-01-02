// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/** The car as it is now, null where nothing is known. Kilometres are the ones of the car's bus (without IDmate's correction). */
internal data class CarNow(
    val ts: Long,
    val speed: Double?,
    val lat: Double? = null, val lon: Double? = null, val heading: Double? = null,
    val charging: Boolean? = null, val dc: Boolean? = null,
    val soc: Double? = null, val power: Double? = null, val range: Double? = null, val odometer: Double? = null,
    val outside: Double? = null, val battery: Double? = null,
    /** Values beyond what IDmate needs, under the stick's short names ([SendValue]). */
    val more: Map<String, Double> = emptyMap(),
) {
    fun row(): SendRow {
        val m = linkedMapOf<String, Double>()
        fun put(k: String, v: Double?) { if (v != null) m[k] = v }
        if (lat != null && lon != null) { put("la", lat); put("lo", lon) }
        if ((speed ?: 0.0) >= RowCapture.DRIVING) put("hd", heading)
        put("s", soc); put("p", power); put("v", speed)
        if (charging == true) { m["c"] = 1.0; if (dc == true) m["dc"] = 1.0 }
        put("bt", battery); put("et", outside); put("r", range); put("od", odometer)
        m += more
        return SendRow(ts, m)
    }
}

/**
 * Picks the moments worth a row by the stick's rules (IDTelemetry mod_telemetry.cpp): driving at every bend, after 100 to
 * 350 m and at least once a minute; charging every 15 s (DC) or 60 s (AC). Besides, one row when the car has come to stand
 * and one when the plug is out - IDmate sees the end of a trip or a charge by them, should the stick be silent.
 */
internal class RowCapture {
    private var last: CarNow? = null
    private var now: CarNow? = null
    private var bendAt = Long.MIN_VALUE / 2
    private var stoodSince: Long? = null
    private var course: Double? = null
    private var courseFrom: CarNow? = null

    /** The next state of the car; the row to keep, or null. A state that is not newer than the one before says nothing. */
    fun feed(state: CarNow): SendRow? {
        val before = now
        if (before != null && state.ts <= before.ts) return null
        // nothing came for a while: the drive before ended unseen, this is a new beginning
        if (before != null && state.ts - before.ts > GONE_S) { last = null; stoodSince = null; course = null; courseFrom = null }
        val st = state.copy(heading = state.heading ?: bearing(state))
        now = st
        val v = st.speed ?: return if (st.charging == true) charging(st) else null
        stoodSince = if (v > 0) null else stoodSince ?: st.ts
        val l = last ?: return if (v > 0 || st.charging == true) keep(st) else null
        val since = st.ts - l.ts
        if (v >= DRIVING) {
            val a = st.heading; val b = l.heading
            val turned = if (a != null && b != null) abs((a - b + 540) % 360 - 180) else 0.0
            if (turned >= BEND && st.ts - bendAt >= 2) { bendAt = st.ts; return keep(st) }
            val far = if (v > 110) 350 else if (v > 80) 200 else if (v > 50) 150 else 100
            return if (meters(l, st) >= far || since >= 60) keep(st) else null
        }
        if (st.charging == true) return charging(st)
        if (l.charging == true) return keep(st)
        val stood = stoodSince
        return if ((l.speed ?: 0.0) > 0 && stood != null && st.ts - stood >= STANDS_S) keep(st) else null
    }

    /** No more states come (the car sleeps, the stick is gone): the last one standing, if its row is still missing. */
    fun end(): SendRow? {
        val n = now; val l = last
        now = null; last = null; stoodSince = null; course = null; courseFrom = null
        return if (n != null && l != null && n.ts > l.ts && n.speed == 0.0 && (l.speed ?: 0.0) > 0) n.row() else null
    }

    private fun charging(st: CarNow): SendRow? {
        val l = last ?: return keep(st)
        return if (l.charging != true || st.ts - l.ts >= (if (st.dc == true) 15 else 60)) keep(st) else null
    }

    private fun keep(st: CarNow): SendRow { last = st; return st.row() }

    /** The stick does not tell the heading over Bluetooth: the way since the last position at least 15 m back. */
    private fun bearing(st: CarNow): Double? {
        if (st.lat == null || st.lon == null) return course
        val from = courseFrom
        if (from == null) { courseFrom = st; return course }
        if (meters(from, st) < 15) return course
        val y = (st.lon - from.lon!!) * cos(Math.toRadians(st.lat))
        course = (Math.toDegrees(kotlin.math.atan2(y, st.lat - from.lat!!)) + 360) % 360
        courseFrom = st
        return course
    }

    private fun meters(a: CarNow, b: CarNow): Double {
        if (a.lat == null || a.lon == null || b.lat == null || b.lon == null) return 0.0
        return hypot(b.lat - a.lat, (b.lon - a.lon) * cos(Math.toRadians(b.lat))) * 111_320.0
    }

    companion object {
        const val DRIVING = 3.0
        const val BEND = 12.0
        const val STANDS_S = 10L
        /** The stick tells a standing car every 30 s: silent for longer than this, it is gone. */
        const val GONE_S = 120L
    }
}
