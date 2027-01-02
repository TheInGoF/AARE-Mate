// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.obd

import java.io.IOException
import java.util.Locale

/** The car on the bus: what its control units hold, in the bytes of the bus (the formulas of the stick turned round). */
internal class FakeCar {
    var asleep = false
    var volts = 390.0; var amps = -25.0; var speed = 87; var soc = 70; var odometer = 12_345; var range = 301
    var charging = false; var dc = false
    val asked = mutableListOf<String>()

    private fun hex(vararg b: Int) = b.joinToString("") { "%02X".format(Locale.ROOT, it and 0xFF) }
    fun answer(ecu: String, command: String): String? {
        asked += command
        if (asleep) return null
        val v = (volts * 4).toInt(); val i = Math.round(-amps * 100).toInt() + 150_000
        return when ("$ecu $command") {
            "17FC007B 221E3B" -> hex(v shr 8, v)
            "17FC007B 221E3D" -> hex(i shr 24, i shr 16, i shr 8, i)
            "17FC007B 22F40D" -> hex(speed)
            "17FC007B 227448" -> hex((if (charging) 4 else 0) or (if (dc) 2 else 0))
            "17FC007B 222A0B" -> hex(130)                              // 25 °C
            "17FC007B 22028C" -> hex(Math.round((soc + 6.1947) / 0.4425).toInt())
            "17FC007B 221E32" -> (8_583_071).let { n -> hex(0, 0, 0, 0, 0, 0, 0, 0, n shr 24, n shr 16, n shr 8, n) }   // 1000 kWh
            "17FC0076 22295A" -> hex(odometer shr 16, odometer shr 8, odometer)
            "17FC0076 220364" -> hex(0, 12)                            // 1.2 kW
            "710 222AB6" -> hex(range shr 8, range)
            "710 222AB8" -> hex(0, 0, 0x08, 0x84)                      // 54.5 kWh
            "710 222AB2" -> hex(0x06, 0x40)                            // 80 kWh
            "746 222609" -> hex(110)                                   // 5 °C
            "746 222613" -> hex(0x01, 0x40)                            // 22 °C
            else -> null
        }?.let { command.replaceFirst("22", "62") + it }
    }
}

/**
 * An ELM327 as bought: a translator that knows nothing of sleeping cars. Long answers come in numbered lines, and only when
 * the "go on" was set to the right address. [old] = a cheap copy without the newer lines.
 */
internal class FakeElm(val car: FakeCar, private val old: Boolean = false, override val own: Boolean = false, private val what: String = "ELM327 v1.5") : ElmPort {
    val lines = mutableListOf<String>()
    @Volatile var closed = false
    private var echo = true; private var spaces = true; private var feed = true
    private var header = "7DF"; private var priority = "18"; private var filter = ""; private var flow = ""; private var flowOn = false; private var protocol = "0"
    private var reply: String? = null

    override fun write(text: String) {
        if (closed) throw IOException("closed")
        val c = text.trim(); lines += c
        val end = if (feed) "\r\n" else "\r"
        val a = when {
            c.isEmpty() -> ""
            c.startsWith("AT") -> at(c.drop(2))
            else -> car(c)
        }
        reply = (if (echo) c + "\r" else "") + a.split("\n").joinToString(end) + end + end
    }

    private fun at(c: String): String {
        when {
            c == "Z" -> { echo = true; spaces = true; feed = true; flowOn = false; return "\n\n$what" }
            c == "I" -> return what
            c == "E0" -> echo = false
            c == "L0" -> feed = false
            c == "S0" -> spaces = false
            c.startsWith("TP") -> { if (old) return "?"; protocol = c.drop(2) }
            c.startsWith("SP") -> protocol = c.drop(2)
            c.startsWith("SH") -> header = c.drop(2)
            c.startsWith("CP") -> priority = c.drop(2)
            c.startsWith("CRA") -> filter = c.drop(3)
            c.startsWith("FCSH") -> { if (old) return "?"; flow = c.drop(4) }
            c == "FCSM1" -> flowOn = true
        }
        return "OK"
    }

    private fun car(c: String): String {
        val ecu = if (protocol == "7") priority + header else header
        val a = car.answer(ecu, c) ?: return "NO DATA"
        if (filter != Ecu.entries.first { it.ask == ecu }.answer) return "NO DATA"
        fun line(s: String) = if (spaces) s.chunked(2).joinToString(" ") + " " else s
        val bytes = a.length / 2
        if (bytes <= 7) return line(a)
        if (!flowOn || flow != ecu) return "%03X\n0:${line(a.take(12))}".format(Locale.ROOT, bytes)   // the car waits for the "go on"
        return "%03X\n0:${line(a.take(12))}\n".format(Locale.ROOT, bytes) +
            a.drop(12).chunked(14).mapIndexed { i, p -> "${i + 1}:${line(p.padEnd(14, 'A'))}" }.joinToString("\n")
    }

    override fun answer(ms: Long): String? { if (closed) throw IOException("closed"); return reply.also { reply = null } }
    override fun close() { closed = true }
}
