// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import app.idmate.mate.link.Telemetry
import app.idmate.mate.link.obd.ElmTalk
import app.idmate.mate.link.obd.FakeCar
import app.idmate.mate.link.obd.FakeElm
import app.idmate.mate.link.obd.ObdQuery
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Against a real broker and a real IDmate, only when MATE_JOINT names a folder: qr.json (the QR code's text), states.csv
 * (ts,speed,lat,lon,charging,dc,soc,power,odometer; an empty line: the stick is gone). Mate's own parts from the rows to the
 * receipt; what arrived is compared on IDmate's side.
 */
@RunWith(RobolectricTestRunner::class)
class JointSendTest {
    private class Mem : RowQueue {
        private val rows = ArrayDeque<RowQueue.Kept>()
        @Synchronized override fun add(plain: ByteArray) = rows.add(RowQueue.Kept(rows.size.toLong(), plain))
        @Synchronized override fun oldest(n: Int) = rows.take(n)
        @Synchronized override fun remove(id: Long) { if (rows.firstOrNull()?.id == id) rows.removeFirst() else rows.removeAll { it.id == id } }
        @Synchronized override fun size() = rows.size
        @Synchronized override fun clear() = rows.clear()
    }

    @Test fun aDayToIdmate() {
        val dir = System.getenv("MATE_JOINT")?.let(::File)
        assumeTrue(dir != null)
        val config = SendConfig.parse(File(dir, "qr.json").readText())!!
        fun refused(c: SendConfig) = runCatching { MqttLink(c, "mate-wrong").close() }.exceptionOrNull().let { SendLoop.reason(it as Exception) }
        fun like(host: String = config.host, pass: String = config.password, pin: ByteArray? = config.caPin) =
            SendConfig(host, config.port, config.user, pass, config.key, pin)
        assertEquals(SendLoop.State.REFUSED, refused(like(pass = "wrong")))
        assertEquals("another CA", SendLoop.State.CERTIFICATE, refused(like(pin = ByteArray(32))))
        assertEquals("not a public certificate", SendLoop.State.CERTIFICATE, refused(like(pin = null)))
        assertEquals("another name", SendLoop.State.CERTIFICATE, refused(like(host = "127.0.0.1")))

        val asked = if (System.getenv("MATE_JOINT_OBD") != null) AskedCar() else null
        val queue = Mem(); val capture = RowCapture()
        fun keep(r: SendRow?) { if (r != null) queue.add(StickTelegram.plain(r)) }
        File(dir, "states.csv").forEachLine { line ->
            if (line.isBlank()) { keep(capture.end()); return@forEachLine }
            val f = line.split(",")
            val told = CarNow(f[0].toLong(), f[1].toDouble(), f[2].toDouble(), f[3].toDouble(), charging = f[4] == "1", dc = f[5] == "1",
                soc = f[6].toDouble(), power = f[7].toDouble(), odometer = f[8].toDouble())
            keep((if (asked == null) told else asked.now(told))?.let(capture::feed))
        }
        keep(capture.end())
        val rows = queue.size()
        val loop = SendLoop(queue, config.user, config.key, "test", { MqttLink(config, "mate-joint") }, ::println)
        Thread(loop::run).apply { isDaemon = true }.start()
        val end = System.currentTimeMillis() + 300_000
        while (queue.size() > 0 && System.currentTimeMillis() < end) Thread.sleep(50)
        loop.stop()
        assertEquals("all confirmed", 0, queue.size()); assertEquals(rows.toLong(), loop.sent); assertTrue(rows > 50)
        File(dir, "sent.txt").writeText("$rows")
    }

    /** System L-163: the same day, but read from the car through an ELM module; the place comes from Android Auto. */
    private class AskedCar {
        private val car = FakeCar(); private val telemetry = Telemetry(); private val talk = ElmTalk(FakeElm(car)) { true }.apply { begin() }
        private val source = SendSource(telemetry, { null }, {})
        private val last = mutableMapOf<ObdQuery, Long>()
        fun now(s: CarNow): CarNow? {
            car.volts = 400.0; car.amps = (s.power ?: 0.0) * 1000 / 400; car.speed = s.speed!!.toInt(); car.soc = s.soc!!.toInt(); car.odometer = s.odometer!!.toInt()
            car.charging = s.charging == true; car.dc = s.dc == true
            val got = linkedMapOf<String, Any>()
            for (q in ObdQuery.wanted(false, emptySet())) if (s.ts * 1000 - (last[q] ?: 0) >= q.everyMs) { last[q] = s.ts * 1000; talk.read(q)?.let { got += q.decode(it) } }
            val volts = got["voltage"] as? Double; val amps = got["current"] as? Double
            if (volts != null && amps != null) got["power"] = volts * amps / 1000
            fun tell(src: String, v: Map<String, Any?>) = telemetry.accept(org.json.JSONObject().put("v", 1).put("src", src).put("ts", java.time.Instant.ofEpochSecond(s.ts).toString())
                .put("type", "status").put("data", org.json.JSONObject(v)).toString())
            if (got.isNotEmpty()) tell("obd", got)
            tell("car", mapOf("speed" to s.speed, "lat" to s.lat, "lon" to s.lon))
            return source.now(s.ts * 1000)
        }
    }
}
