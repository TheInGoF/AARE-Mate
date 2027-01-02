// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Kept until confirmed: no net, a refused account, lost receipts, a row the server never takes. */
@RunWith(RobolectricTestRunner::class)
class SendLoopTest {
    private val key = ByteArray(32) { 7 }

    private class Mem(vararg rows: String) : RowQueue {
        private val rows = rows.mapIndexed { i, r -> RowQueue.Kept(i.toLong(), r.toByteArray()) }.toMutableList()
        @Synchronized override fun add(plain: ByteArray) = rows.add(RowQueue.Kept(System.nanoTime(), plain))
        @Synchronized override fun oldest(n: Int) = rows.take(n)
        @Synchronized override fun remove(id: Long) { rows.removeAll { it.id == id } }
        @Synchronized override fun size() = rows.size
        @Synchronized override fun clear() = rows.clear()
    }

    /** A server that confirms what [takes] says; it can read the rows, like IDmate. */
    private inner class Server(val takes: (String) -> Boolean) : SendLink {
        val got = mutableListOf<String>()
        private val acks = LinkedBlockingQueue<String>()
        override fun publish(topic: String, payload: ByteArray) {
            assertEquals("tele/mate/data", topic)
            if (payload[0].toInt() == 0x10) return
            val c = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
            c.init(2, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.IvParameterSpec(payload, 1, 16))
            val row = String(c.doFinal(payload, 17, payload.size - 17))
            acks += "0".repeat(64)                                       // a receipt for something else
            if (takes(row)) { got += row; acks += StickTelegram.receipt(payload) }
        }
        override fun receipt(waitMs: Long): String? = acks.poll(waitMs, TimeUnit.MILLISECONDS)
        override fun ping() {}
        override fun close() {}
    }

    private val said = mutableListOf<String>()
    private fun run(queue: RowQueue, until: (SendLoop) -> Boolean, connect: () -> SendLink): SendLoop {
        val loop = SendLoop(queue, "mate", key, "test", connect, { synchronized(said) { said += it } }, waitMs = 60, pauses = listOf(5L))
        val th = Thread(loop::run).apply { isDaemon = true; start() }
        val end = System.currentTimeMillis() + 10_000
        while (!until(loop) && System.currentTimeMillis() < end) Thread.sleep(5)
        val ok = until(loop)
        loop.stop(); th.join(2_000)
        assertTrue("not reached: ${loop.state}, ${queue.size()} wait", ok); assertFalse(th.isAlive)
        return loop
    }

    @Test fun oneAfterTheOtherAndGoneOnlyWhenConfirmed() {
        val q = Mem("a", "b", "c"); val s = Server { true }
        assertEquals(3L, run(q, { q.size() == 0 }) { s }.sent)
        assertEquals(listOf("a", "b", "c"), s.got)
    }

    @Test fun withoutANetNothingIsLost() {
        val q = Mem("a", "b"); val s = Server { true }; var n = 0
        run(q, { q.size() == 0 }) { if (n++ < 5) throw IOException("down") else s }
        assertEquals(listOf("a", "b"), s.got)
        assertEquals("said once per change", listOf("server not reached, 2 rows wait", "connected over TLS, the server confirms"), said)
    }

    @Test fun aServerThatDoesNotConfirmKeepsEverythingHere() {
        val q = Mem("a", "b", "c"); var n = 0
        val loop = run(q, { n > 8 }) { n++; Server { false } }
        assertEquals(3, q.size()); assertEquals(0L, loop.sent); assertTrue(said.single().startsWith("connected, but no receipt"))
    }

    @Test fun aSingleRowItNeverTakesDoesNotHoldBackTheRest() {
        val q = Mem("bad", *Array(8) { "r$it" }); val s = Server { it != "bad" }
        run(q, { q.size() == 0 }) { s }
        assertEquals(List(8) { "r$it" }, s.got); assertTrue(said.any { it.startsWith("one row given up") })
    }

    @Test fun refusedAccountAndForeignCertificateAreNamed() {
        for ((e, state) in listOf(SignInRefused(5) to SendLoop.State.REFUSED, IOException("down") to SendLoop.State.NO_NET,
            javax.net.ssl.SSLHandshakeException("x").apply { initCause(java.security.cert.CertificateException("y")) } to SendLoop.State.CERTIFICATE)) {
            val q = Mem("a")
            run(q, { it.state == state }) { throw e }
            assertEquals(1, q.size())
        }
    }
}
