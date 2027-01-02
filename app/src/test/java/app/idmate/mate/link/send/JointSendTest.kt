// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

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

        val queue = Mem(); val capture = RowCapture()
        fun keep(r: SendRow?) { if (r != null) queue.add(StickTelegram.plain(r)) }
        File(dir, "states.csv").forEachLine { line ->
            if (line.isBlank()) { keep(capture.end()); return@forEachLine }
            val f = line.split(",")
            keep(capture.feed(CarNow(f[0].toLong(), f[1].toDouble(), f[2].toDouble(), f[3].toDouble(), charging = f[4] == "1", dc = f[5] == "1",
                soc = f[6].toDouble(), power = f[7].toDouble(), odometer = f[8].toDouble())))
        }
        keep(capture.end())
        val rows = queue.size()
        val loop = SendLoop(queue, config.user, config.key, "test", { MqttLink(config, "mate-joint") }, ::println)
        Thread(loop::run).apply { isDaemon = true }.start()
        val end = System.currentTimeMillis() + 180_000
        while (queue.size() > 0 && System.currentTimeMillis() < end) Thread.sleep(50)
        loop.stop()
        assertEquals("all confirmed", 0, queue.size()); assertEquals(rows.toLong(), loop.sent); assertTrue(rows > 50)
        File(dir, "sent.txt").writeText("$rows")
    }
}
