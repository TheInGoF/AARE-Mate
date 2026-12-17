// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.phone

import app.idmate.mate.core.ShownFailure
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import net.prototux.aare.R
import org.json.JSONObject

/** A ZIP can close cleanly even after a source read failed. Declare the new format up front,
 * then write the inventory only after all inputs have been copied in full. */
internal class TransferArchive {
    private val checks = linkedMapOf<String, String>()
    private val buffer = ByteArray(64 * 1024)

    fun copy(name: String, input: InputStream, output: OutputStream, progress: (Int) -> Unit = {}): Long {
        if (name in checks) invalid()
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            digest.update(buffer, 0, n)
            size += n
            progress(n)
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        checks[name] = "$size:$hash"
        return size
    }

    fun write(zip: ZipOutputStream, name: String, json: JSONObject) {
        zip.putNextEntry(ZipEntry(name))
        copy(name, json.toString().byteInputStream(), zip)
        zip.closeEntry()
    }

    fun write(zip: ZipOutputStream, name: String, file: File, progress: (Int) -> Unit = {}) {
        val expected = file.length()
        zip.putNextEntry(ZipEntry(name))
        val size = file.inputStream().use { copy(name, it, zip, progress) }
        if (size != expected || file.length() != expected) invalid()
        zip.closeEntry()
    }

    fun finish(zip: ZipOutputStream) {
        zip.putNextEntry(ZipEntry(END))
        zip.write(JSONObject(checks).toString().toByteArray())
        zip.closeEntry()
    }

    fun verify(modern: Boolean, manifest: JSONObject?, files: Map<String, File>) {
        if ("prefs.json" !in checks) invalid()
        if (modern) {
            if (manifest == null || manifest.length() != checks.size ||
                checks.any { (name, value) -> manifest.optString(name) != value }) invalid()
        } else if (manifest != null) invalid()

        // Old backups did not have an inventory. Map packages carry their own checksums.
        for ((name, file) in files) {
            if (!name.startsWith("files/regionen/")) continue
            if (name.endsWith(".sha256")) {
                val hash = checks[name.removeSuffix(".sha256")]?.substringAfter(':')
                if (hash == null || !file.readText().trim().equals(hash, ignoreCase = true)) invalid()
            } else if (name.endsWith(".pmtiles") && (file.length() == 0L || (!modern && "$name.sha256" !in files))) {
                invalid()
            }
        }
    }

    companion object {
        const val START = "mate-backup-v2"
        const val END = "mate-complete.json"
        fun invalid(): Nothing = throw ShownFailure("Invalid or incomplete Mate backup", R.string.transfer_invalid)
    }
}


/**
 * ZipInputStream returns null even when the file ends between two entries. In particular a
 * truncated older backup can look like a perfectly readable settings-only backup. All Mate
 * writers use an uncommented ZIP, including ZIP64. Keep just its 22-byte end record in memory.
 */
internal class BackupInput(input: InputStream) : FilterInputStream(input) {
    private val tail = ByteArray(22)

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) {
            tail.copyInto(tail, 0, 1)
            tail[tail.lastIndex] = b.toByte()
        }
        return b
    }

    override fun read(bytes: ByteArray, off: Int, len: Int): Int {
        val n = super.read(bytes, off, len)
        if (n > 0) {
            val keep = minOf(n, tail.size)
            if (keep < tail.size) tail.copyInto(tail, 0, keep)
            bytes.copyInto(tail, tail.size - keep, off + n - keep, off + n)
        }
        return n
    }

    fun verifyEnd() {
        // The ZIP reader may have read ahead. Only drain the underlying stream from where it stopped.
        val buf = ByteArray(8192)
        while (read(buf, 0, buf.size) >= 0) { /* central directory */ }
        if (tail[0] != 0x50.toByte() || tail[1] != 0x4b.toByte() || tail[2] != 5.toByte() ||
            tail[3] != 6.toByte() || tail[20] != 0.toByte() || tail[21] != 0.toByte()) TransferArchive.invalid()
    }
}
