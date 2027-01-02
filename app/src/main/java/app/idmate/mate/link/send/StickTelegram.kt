// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToLong

/** One moment of the car under the stick's short names (la, lo, s, v …). A sign such as "charging" is there or not, its value is 1. */
internal data class SendRow(val ts: Long, val values: Map<String, Double>)

/**
 * The telegrams of the IDTelemetry stick, byte for byte, so IDmate reads Mate like a stick (System L-157).
 * Values: [0x02][IV 16][AES-256-CBC, PKCS7] of [mask u32][unix seconds u32][fields of the set bits, ascending], little endian.
 * Sender info: [0x10] with JSON inside, once per connection.
 */
internal object StickTelegram {
    private const val VALUES = 0x02
    private const val INFO = 0x10

    /** key, bytes (0 = the bit alone), signed, factor - the place in the list is the bit. */
    private class Field(val key: String, val bytes: Int, val signed: Boolean, val factor: Double)

    private val FIELDS = listOf(
        Field("la", 4, true, 1e6), Field("lo", 4, true, 1e6), Field("hd", 2, false, 1.0), Field("s", 2, false, 10.0),
        Field("u", 2, false, 1.0), Field("i", 2, true, 1.0), Field("p", 2, true, 10.0), Field("v", 2, false, 10.0),
        Field("c", 0, false, 1.0), Field("dc", 0, false, 1.0), Field("bt", 1, true, 1.0), Field("et", 1, true, 1.0),
        Field("r", 2, false, 10.0), Field("ca", 2, false, 10.0), Field("kw", 4, false, 10.0), Field("pk", 0, false, 1.0),
        Field("od", 4, false, 10.0), Field("ls", 1, false, 1.0), Field("bd", 1, false, 1.0), Field("lp", 2, false, 1.0),
        Field("se", 2, false, 10.0), Field("hk", 2, true, 100.0), Field("ct", 1, true, 1.0),
    )

    /** The plain text of a row. A value that does not fit its field is left out: no value is better than a wrong one. */
    fun plain(row: SendRow): ByteArray {
        var mask = 0L
        val body = java.io.ByteArrayOutputStream()
        fun put(v: Long, bytes: Int) { for (i in 0 until bytes) body.write((v shr (8 * i)).toInt() and 0xff) }
        FIELDS.forEachIndexed { bit, f ->
            val v = row.values[f.key]?.takeIf { it.isFinite() } ?: return@forEachIndexed
            if (f.bytes == 0) { if (v != 0.0) mask = mask or (1L shl bit); return@forEachIndexed }
            val n = (v * f.factor).roundToLong()
            val bits = 8 * f.bytes
            val range = if (f.signed) -(1L shl (bits - 1)) until (1L shl (bits - 1)) else 0L until (1L shl bits)
            if (n !in range) return@forEachIndexed
            mask = mask or (1L shl bit)
            put(n, f.bytes)
        }
        val fields = body.toByteArray()
        body.reset()
        put(mask, 4); put(row.ts, 4)
        return body.toByteArray() + fields
    }

    fun values(plain: ByteArray, key: ByteArray): ByteArray = frame(VALUES, plain, key)

    /** Who sends. "odo" 0: the kilometres are the ones of the car's bus, IDmate adds its correction. */
    fun info(version: String, key: ByteArray): ByteArray = frame(INFO, org.json.JSONObject()
        .put("fw", version).put("build", version).put("var", "mate").put("pv", VALUES).put("bits", FIELDS.size).put("odo", 0)
        .toString().toByteArray(Charsets.UTF_8), key)

    private fun frame(kind: Int, plain: ByteArray, key: ByteArray): ByteArray {
        val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return byteArrayOf(kind.toByte()) + iv + c.doFinal(plain)
    }

    /** What the server answers on tele/<account>/ack once exactly this telegram is stored. */
    fun receipt(frame: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(frame).hex()
}

internal fun ByteArray.hex(): String = joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it.toInt() and 0xff) }

/** The bytes of a hex text, null when it is none. */
internal fun String.unhex(): ByteArray? =
    if (length % 2 != 0 || any { Character.digit(it, 16) < 0 || it.code > 127 }) null
    else ByteArray(length / 2) { ((Character.digit(this[2 * it], 16) shl 4) + Character.digit(this[2 * it + 1], 16)).toByte() }
