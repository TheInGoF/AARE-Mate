// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import app.idmate.mate.link.Telemetry
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** System L-157: what Mate sends to IDmate - the telegram's bytes, the sources, the QR code, the sealed queue. */
@RunWith(RobolectricTestRunner::class)
class SendPartsTest {
    private val key = ByteArray(32) { (it + 1).toByte() }

    @Test fun theTelegramIsTheSticks() {
        // mask 1|2|8|128|256|65536, little endian; the numbers counted by hand from IDTelemetry's format
        val plain = StickTelegram.plain(SendRow(0x01020304, mapOf("od" to 300.5, "la" to 1.0, "lo" to -1.0, "s" to 80.5, "v" to 50.0, "c" to 1.0)))
        assertEquals("8b010100" + "04030201" + "40420f00" + "c0bdf0ff" + "2503" + "f401" + "bd0b0000", plain.hex())
        val frame = StickTelegram.values(plain, key)
        assertEquals(2, frame[0].toInt())
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(frame, 1, 16))
        assertArrayEquals(plain, c.doFinal(frame, 17, frame.size - 17))
        assertFalse("a fresh IV each time", frame.contentEquals(StickTelegram.values(plain, key)))
    }

    @Test fun aValueThatDoesNotFitIsLeftOut() {
        val plain = StickTelegram.plain(SendRow(1, mapOf("bt" to 200.0, "v" to -3.0, "s" to Double.NaN, "et" to -5.0, "dc" to 0.0)))
        assertEquals("00080000" + "01000000" + "fb", plain.hex())
    }

    @Test fun theQrCode() {
        val good = """{"t":"idmate-send","v":1,"host":"mqtt.example.net","port":3006,"user":"mate","pass":"a:b","key":"${key.hex()}","ca":"${key.hex()}"}"""
        val c = SendConfig.parse(good)!!
        assertEquals("a:b", c.password); assertArrayEquals(key, c.key); assertArrayEquals(key, c.caPin)
        fun why(text: String): SendConfig.Bad? { var b: SendConfig.Bad? = null; assertNull(SendConfig.parse(text) { b = it }); return b }
        assertEquals(SendConfig.Bad.NOT_OURS, why("https://example.net"))
        assertEquals(SendConfig.Bad.NOT_OURS, why(good.replace("idmate-send", "idmate-read")))
        assertEquals(SendConfig.Bad.VERSION, why(good.replace("\"v\":1", "\"v\":2")))
        assertEquals(SendConfig.Bad.ADDRESS, why(good.replace("mqtt.example.net", "a b")))
        assertEquals(SendConfig.Bad.ADDRESS, why(good.replace("3006", "0")))
        assertEquals(SendConfig.Bad.ACCOUNT, why(good.replace("\"mate\"", "\"tele/#\"")))
        assertEquals(SendConfig.Bad.KEY, why(good.replace("\"key\":\"${key.hex()}\"", "\"key\":\"${"0".repeat(64)}\"")))
        assertEquals(SendConfig.Bad.KEY, why(good.replace("\"ca\":\"${key.hex()}\"", "\"ca\":\"12\"")))
    }

    @Test fun theQueueIsSealedOldestFirstAndFullMeansFull() {
        val ctx = RuntimeEnvironment.getApplication()
        val q = SendQueue(ctx, key, name = "q_test.db", max = 2)
        assertTrue(q.add("first position".toByteArray())); assertTrue(q.add("second".toByteArray())); assertFalse(q.add("third".toByteArray()))
        q.close()
        assertFalse(String(ctx.getDatabasePath("q_test.db").readBytes(), Charsets.ISO_8859_1).contains("position"))
        val again = SendQueue(ctx, key, name = "q_test.db", max = 2)                    // kept over a restart
        assertEquals(2, again.size())
        assertEquals(listOf("first position", "second"), again.oldest(5).map { String(it.plain) })
        again.remove(again.oldest(1)[0].id)
        assertEquals("second", String(again.oldest(1)[0].plain)); assertEquals(1, again.size())
        again.close()
        val other = SendQueue(ctx, ByteArray(32) { 9 }, name = "q_test.db", max = 2)    // the vault's key is gone: unreadable rows go
        assertTrue(other.oldest(2).isEmpty()); assertEquals(0, other.size())
        other.close()
    }

    private fun Telemetry.tell(src: String, atMs: Long, type: String, data: String) =
        assertTrue(accept("""{"v":1,"src":"$src","ts":"${Instant.ofEpochMilli(atMs)}","seq":1,"type":"$type","data":$data}"""))

    @Test fun theStickFirstTheCarWithoutIt() {
        val t = Telemetry(); var gap: Double? = null
        val s = SendSource(t, { gap }, { gap = it })
        val now = 1_780_000_000_000L
        assertNull(s.now(now))
        t.tell("backend", now, "status", """{"soc":11,"speed":99,"odometer":1}""")
        assertNull("never what IDmate itself told", s.now(now))
        t.tell("stick", now - 1000, "status", """{"soc":71.5,"power":-12.4,"speed":87,"odometer":20000,"charging":false,"t_ext":9,"cabin":3,"t_cabin":21}""")
        t.tell("stick", now - 1000, "position", """{"lat":52.1,"lon":13.1}""")
        t.tell("car", now, "status", """{"speed":86,"odometer":20005.4,"lat":52.2,"lon":13.2,"heading":90}""")
        val a = s.now(now)!!
        assertEquals((now - 1000) / 1000, a.ts); assertEquals(87.0, a.speed!!, 0.0); assertEquals(52.1, a.lat!!, 0.0)
        assertEquals(20000.0, a.odometer!!, 0.0); assertEquals(5.0, gap!!, 0.0); assertTrue(a.more.isEmpty())
        assertEquals(mapOf("ct" to 21.0), s.now(now, setOf(SendValue.CABIN, SendValue.VOLTAGE))!!.more)
        val later = now + 300_000                                                        // the stick is silent
        assertNull(s.now(later))
        t.tell("car", later, "status", """{"speed":50,"odometer":20010.4,"lat":52.3,"lon":13.3,"heading":180}""")
        val b = s.now(later)!!
        assertEquals(50.0, b.speed!!, 0.0); assertNull(b.soc); assertNull(b.charging)
        assertEquals("the bus's kilometres", 20005.4, b.odometer!!, 1e-6); assertEquals(180.0, b.heading!!, 0.0)
    }
}
