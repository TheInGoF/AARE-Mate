// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.obd

import app.idmate.mate.link.Telemetry
import app.idmate.mate.link.send.SendSource
import app.idmate.mate.link.send.SendValue
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** System L-163: Mate asks the car through an ELM module - the lines, the values, and above all when it must not ask. */
@RunWith(RobolectricTestRunner::class)
class ObdLinkTest {
    private val car = FakeCar()
    private val telemetry = Telemetry()
    private val ports = CopyOnWriteArrayList<FakeElm>()
    private var link: ObdLink? = null
    @After fun end() { link?.stop() }

    private fun run(own: Boolean = false, chosen: Set<SendValue> = emptySet(), make: () -> FakeElm = { FakeElm(car, own = own) }): ObdLink =
        ObdLink(telemetry, own, { make().also { ports += it } }, { chosen }, {}, {}).also { link = it; Thread(it).apply { isDaemon = true }.start() }
    private fun until(what: String, ms: Long = 5_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(10) }
    }
    private fun stick(vararg v: Pair<String, Any>) = telemetry.accept(org.json.JSONObject().put("v", 1).put("src", "stick").put("ts", Instant.now().toString())
        .put("type", "status").put("data", org.json.JSONObject(v.toMap())).toString())

    @Test fun theAnswersAreReadAsTheStickReadsThem() {
        for (old in listOf(false, true)) {
            val talk = ElmTalk(FakeElm(car, old)) { true }.apply { begin() }
            val got = ObdQuery.entries.associateWith { q -> talk.read(q)?.let(q::decode).orEmpty() }
            assertEquals(mapOf("voltage" to 390.0), got[ObdQuery.VOLTAGE]); assertEquals(mapOf("current" to -25.0), got[ObdQuery.CURRENT])
            assertEquals(mapOf("speed" to 87.0), got[ObdQuery.SPEED]); assertEquals(mapOf("charging" to false, "dc" to false), got[ObdQuery.CHARGING])
            assertEquals(mapOf("t_batt" to 25.0), got[ObdQuery.BATTERY_TEMP]); assertEquals(70.0, got.getValue(ObdQuery.SOC)["soc"] as Double, 0.3)
            assertEquals(mapOf("odometer" to 12345.0), got[ObdQuery.ODOMETER]); assertEquals(mapOf("range" to 301.0), got[ObdQuery.RANGE])
            assertEquals(mapOf("t_ext" to 5.0), got[ObdQuery.OUTSIDE]); assertEquals(mapOf("t_cabin" to 22.0), got[ObdQuery.CABIN])
            assertEquals(mapOf("soe" to 54.5), got[ObdQuery.ENERGY_LEFT]); assertEquals(mapOf("capacity" to 80.0), got[ObdQuery.CAPACITY])
            assertEquals(mapOf("hvac" to 1.2), got[ObdQuery.HVAC])
            // the only long answer: a cheap copy cannot ask it to go on, then there is no value - never a wrong one
            if (old) assertEquals(emptyMap<String, Any>(), got[ObdQuery.COUNTER]) else assertEquals(1000.0, got.getValue(ObdQuery.COUNTER)["kwh_total"] as Double, 0.01)
        }
    }

    @Test fun whatIsNoAnswerIsNoValue() {
        fun p(s: String) = ElmTalk.parse(s, 0x1E3B)
        assertArrayEquals(byteArrayOf(6, 24), p("621E3B0618\r\r")); assertArrayEquals(byteArrayOf(6, 24), p("221E3B\r62 1E 3B 06 18 \r\n\r\n"))
        assertArrayEquals("first told to wait", byteArrayOf(6, 24), p("7F2278\r621E3B0618"))
        for (s in listOf("", "NO DATA", "?", "CAN ERROR", "UNABLE TO CONNECT", "STOPPED", "SEARCHING...", "7F2231", "621E3D0618", "621E3B061", "BUFFER FULL")) assertNull(s, p(s))
        // the own stick's long answers come in one line
        assertEquals(12, ElmTalk.parse("621E32" + "00".repeat(12), 0x1E32)!!.size)
        assertEquals(12, ElmTalk.parse("00F\r0:621E32000000\r1:00000000000000\r2:0000AAAAAAAAAA", 0x1E32)!!.size)
        assertNull("a part missing", ElmTalk.parse("00F\r0:621E32000000\r2:0000AAAAAAAAAA", 0x1E32))
        assertNull("cut off", ElmTalk.parse("00F\r0:621E32000000", 0x1E32))
        assertEquals("not plausible", emptyMap<String, Any>(), ObdQuery.VOLTAGE.decode(byteArrayOf(0, 0)))
        ObdQuery.entries.forEach { assertEquals("too short", emptyMap<String, Any>(), it.decode(ByteArray(0))) }
    }

    @Test fun theModuleIsTriedWithoutTheCar() {
        val elm = FakeElm(car)
        assertEquals("ELM327 v1.5" to false, ObdLink.test { elm })
        assertTrue(car.asked.isEmpty()); assertTrue(elm.closed); assertTrue(elm.lines.all { it.isEmpty() || it.startsWith("AT") })
        assertTrue(runCatching { ObdLink.test { FakeElm(car, what = "HEADSET") } }.exceptionOrNull() is NoElm)
    }

    @Test fun theValuesArriveAndGetToTheSender() {
        run(); until("values") { telemetry.from("obd", "t_ext") != null }
        assertEquals(-9.75, telemetry.from("obd", "power")!!.v as Double, 0.001)
        val now = SendSource(telemetry, { null }, {}).now(System.currentTimeMillis())!!
        assertEquals(87.0, now.speed!!, 0.0); assertEquals(12345.0, now.odometer!!, 0.0); assertEquals(-9.75, now.power!!, 0.001); assertEquals(false, now.charging)
        assertEquals(ObdLink.State.ASKING, link!!.state)
        assertTrue("optional values only when chosen", car.asked.none { it in listOf("221E32", "220364", "222AB8", "222AB2", "222613") })
        assertTrue("only reading", car.asked.all { it.matches(Regex("22[0-9A-F]{4}")) })
    }

    @Test fun afterTheEndNothingGoesOut() {
        run(); until("asked") { car.asked.size > 3 }
        link!!.stop()
        val n = car.asked.size; val p = ports.size
        Thread.sleep(6_000)                                     // longer than the next questions would take
        assertTrue("at most the one under way", car.asked.size <= n + 1)
        assertEquals("no new line", p, ports.size); assertTrue(ports.all { it.closed })
    }

    @Test fun everyQuestionIsHeldBackOnceTheSessionIsOver() {
        var there = true
        val talk = ElmTalk(FakeElm(car)) { there }.apply { begin() }
        talk.read(ObdQuery.SPEED); assertEquals(1, car.asked.size)
        there = false
        for (q in ObdQuery.entries) assertTrue(runCatching { talk.read(q) }.exceptionOrNull() is NotNow)
        assertEquals(1, car.asked.size)
    }

    @Test fun besideTheStickAModuleRests() {
        stick("speed" to 50, "soc" to 60)
        run(); Thread.sleep(600)
        assertEquals(ObdLink.State.STICK, link!!.state); assertTrue(ports.isEmpty()); assertTrue(car.asked.isEmpty())
    }

    @Test fun theOwnStickIsAskedForTheChosenValuesAlone() {
        run(own = true, chosen = setOf(SendValue.VOLTAGE, SendValue.CAPACITY)); Thread.sleep(600)
        assertTrue("not without its live data: it would answer with made-up values", car.asked.isEmpty())
        assertEquals(ObdLink.State.STICK_MISSING, link!!.state)
        stick("speed" to 50, "soc" to 60.0, "odometer" to 777)
        until("asked") { telemetry.from("obd", "capacity") != null }
        assertEquals(setOf("221E3B", "222AB2"), car.asked.toSet())
        assertNull(telemetry.from("obd", "soc")); assertNull(telemetry.from("obd", "power"))
        val now = SendSource(telemetry, { null }, {}).now(System.currentTimeMillis(), setOf(SendValue.VOLTAGE, SendValue.CAPACITY))!!
        assertEquals("the stick's own", 777.0, now.odometer!!, 0.0); assertEquals(mapOf("u" to 390.0, "ca" to 80.0), now.more)
    }

    @Test fun aSilentCarIsLeftAlone() {
        car.asleep = true
        run(); until("silent", 8_000) { link!!.state == ObdLink.State.SILENT }
        val n = car.asked.size; Thread.sleep(6_000)
        assertEquals("quiet for a minute", n, car.asked.size); assertNull(telemetry.from("obd", "speed"))
    }

    @Test fun whatIsNoModuleIsSaid() {
        run { FakeElm(car, what = "HEADSET") }; until("no elm") { link!!.state == ObdLink.State.NO_ELM }
        assertTrue(car.asked.isEmpty()); assertFalse(ports.isEmpty())
    }
}
