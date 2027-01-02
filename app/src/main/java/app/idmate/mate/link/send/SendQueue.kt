// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Rows kept until the server has confirmed them, oldest first. */
internal interface RowQueue {
    class Kept(val id: Long, val plain: ByteArray)
    fun add(plain: ByteArray): Boolean
    fun oldest(n: Int): List<Kept>
    fun remove(id: Long)
    fun size(): Int
    fun clear()
}

/**
 * On the tablet's storage, each row sealed with AES-GCM under [key] (kept in the token vault): positions never lie there in
 * plain text. Full means full: the oldest rows stay, like on the stick.
 */
internal class SendQueue(context: Context, private val key: ByteArray, name: String? = FILE, private val max: Int = MAX) :
    SQLiteOpenHelper(context.applicationContext, name, null, 1), RowQueue {
    private var count = -1

    override fun onCreate(db: SQLiteDatabase) { db.execSQL("CREATE TABLE rows (id INTEGER PRIMARY KEY AUTOINCREMENT, sealed BLOB NOT NULL)") }
    override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {}

    @Synchronized override fun add(plain: ByteArray): Boolean {
        if (size() >= max) return false
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val sealed = iv + cipher(Cipher.ENCRYPT_MODE, iv, 0).doFinal(plain)
        writableDatabase.insertOrThrow("rows", null, ContentValues().apply { put("sealed", sealed) })
        count++
        return true
    }

    @Synchronized override fun oldest(n: Int): List<RowQueue.Kept> {
        val out = mutableListOf<RowQueue.Kept>()
        val broken = mutableListOf<Long>()
        readableDatabase.rawQuery("SELECT id, sealed FROM rows ORDER BY id LIMIT $n", null).use { c ->
            while (c.moveToNext()) {
                val b = c.getBlob(1)
                runCatching { cipher(Cipher.DECRYPT_MODE, b, 12).doFinal(b, 12, b.size - 12) }
                    .onSuccess { out += RowQueue.Kept(c.getLong(0), it) }.onFailure { broken += c.getLong(0) }
            }
        }
        // sealed under a key that is gone (the vault was emptied): nobody can read these any more
        broken.forEach(::remove)
        return if (out.isEmpty() && broken.isNotEmpty()) oldest(n) else out
    }

    @Synchronized override fun remove(id: Long) {
        if (writableDatabase.delete("rows", "id = ?", arrayOf(id.toString())) > 0 && count > 0) count--
    }

    @Synchronized override fun size(): Int {
        if (count < 0) count = readableDatabase.rawQuery("SELECT COUNT(*) FROM rows", null).use { it.moveToFirst(); it.getInt(0) }
        return count
    }

    @Synchronized override fun clear() { writableDatabase.delete("rows", null, null); count = 0 }

    private fun cipher(mode: Int, iv: ByteArray, skip: Int) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), if (skip == 0) GCMParameterSpec(128, iv) else GCMParameterSpec(128, iv, 0, skip))
    }

    companion object { const val MAX = 40_000; const val FILE = "idmate_send.db" }
}
