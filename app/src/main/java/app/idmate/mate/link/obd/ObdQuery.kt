// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.obd

import app.idmate.mate.link.send.SendValue

/** One of the car's control units: the address it is asked at and the one it answers from (29 bit: 8 digits, 11 bit: 3). */
internal enum class Ecu(val ask: String, val answer: String) {
    DRIVE("17FC007B", "17FE007B"), GATEWAY_HV("17FC0076", "17FE0076"), GATEWAY("710", "77A"), CLIMATE("746", "7B0");
    val long get() = ask.length == 8
}

/**
 * What Mate reads from the car itself (System L-163): the stick's table and formulas (IDTelemetry mod_telemetry.cpp). Only
 * reading (service 22) - nothing else is ever asked of the car ([ElmTalk.read] takes nothing but an entry of this table).
 * [value] = the optional value it is asked for; null = needed for what IDmate always gets.
 */
internal enum class ObdQuery(val ecu: Ecu, val did: Int, val everyMs: Long, val value: SendValue? = null) {
    VOLTAGE(Ecu.DRIVE, 0x1E3B, 5_000),
    CURRENT(Ecu.DRIVE, 0x1E3D, 5_000),
    SPEED(Ecu.DRIVE, 0xF40D, 5_000),
    CHARGING(Ecu.DRIVE, 0x7448, 15_000),
    BATTERY_TEMP(Ecu.DRIVE, 0x2A0B, 15_000),
    SOC(Ecu.DRIVE, 0x028C, 30_000),
    COUNTER(Ecu.DRIVE, 0x1E32, 60_000, SendValue.COUNTER),
    ODOMETER(Ecu.GATEWAY_HV, 0x295A, 60_000),
    HVAC(Ecu.GATEWAY_HV, 0x0364, 30_000, SendValue.HVAC),
    RANGE(Ecu.GATEWAY, 0x2AB6, 15_000),
    ENERGY_LEFT(Ecu.GATEWAY, 0x2AB8, 30_000, SendValue.ENERGY_LEFT),
    CAPACITY(Ecu.GATEWAY, 0x2AB2, 60_000, SendValue.CAPACITY),
    OUTSIDE(Ecu.CLIMATE, 0x2609, 15_000),
    CABIN(Ecu.CLIMATE, 0x2613, 30_000, SendValue.CABIN);

    val command get() = "22%04X".format(java.util.Locale.ROOT, did)

    /** The values in the answer [d] (the bytes after 62 and the number), under the telegrams' names; nothing where it is not plausible. */
    fun decode(d: ByteArray): Map<String, Any> {
        fun u(i: Int) = d[i].toInt() and 0xFF
        fun u16(i: Int) = u(i) shl 8 or u(i + 1)
        fun s16(i: Int) = u16(i).toShort().toInt()
        fun s32(i: Int) = u16(i) shl 16 or u16(i + 2)
        fun one(name: String, bytes: Int, range: ClosedFloatingPointRange<Double>, v: () -> Double): Map<String, Any> =
            if (d.size < bytes) emptyMap() else v().let { if (it in range) mapOf(name to Math.round(it * 1000) / 1000.0) else emptyMap() }
        return when (this) {
            VOLTAGE -> one("voltage", 2, 300.0..500.0) { u16(0) / 4.0 }
            CURRENT -> one("current", 4, -2000.0..2000.0) { -(s32(0) - 150_000) / 100.0 }
            SPEED -> one("speed", 1, 0.0..200.0) { u(0).toDouble() }
            CHARGING -> if (d.isEmpty()) emptyMap() else mapOf("charging" to (u(0) and 0x04 != 0), "dc" to (u(0) and 0x06 == 0x06))
            BATTERY_TEMP -> one("t_batt", 1, -40.0..80.0) { u(0) / 2.0 - 40 }
            SOC -> one("soc", 1, -5.0..105.0) { u(0) * 0.4425 - 6.1947 }
            COUNTER -> one("kwh_total", 12, 0.001..1_000_000.0) { s32(8) / 8583.07123641215 }
            ODOMETER -> one("odometer", 3, 1.0..999_999.0) { (u16(0) shl 8 or u(2)).toDouble() }
            HVAC -> one("hvac", 2, -2.0..30.0) { s16(0) / 10.0 }
            RANGE -> one("range", 2, 0.0..600.0) { u16(0).toDouble() }
            ENERGY_LEFT -> one("soe", 4, 0.0..120.0) { u16(2) * 25 / 1000.0 }
            CAPACITY -> one("capacity", 2, 1.0..200.0) { s16(0) * 50 / 1000.0 }
            OUTSIDE -> one("t_ext", 1, -40.0..80.0) { u(0) / 2.0 - 50 }
            CABIN -> one("t_cabin", 2, -40.0..80.0) { s16(0) / 10.0 - 10 }
        }
    }

    companion object {
        /**
         * What to ask. A module that only translates: everything needed and the [chosen] values. Mate's own stick
         * ([own]) tells the rest itself over its live data, so of it only the chosen ones - its answers for the level and the
         * kilometres are also corrected for the phone app and must not get to IDmate as the car's.
         */
        fun wanted(own: Boolean, chosen: Set<SendValue>): List<ObdQuery> = entries.filter { q ->
            when {
                q.value != null -> q.value in chosen
                !own -> true
                q == VOLTAGE -> SendValue.VOLTAGE in chosen
                q == CURRENT -> SendValue.CURRENT in chosen
                else -> false
            }
        }
    }
}
