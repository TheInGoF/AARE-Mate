// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import java.io.Closeable
import java.io.File
import java.io.IOException

/**
 * Large files are staged beside their destinations, even when some live on the SD card.
 * Keep the originals until every rename and the settings commit succeeded. On a failed
 * rollback leave the old copy in place for recovery. Never clean up by destination list.
 */
internal class StagedFiles : Closeable {
    private class Entry(val target: File, val temp: File) {
        var original: File? = null
        var installed = false
    }

    private val pending = linkedMapOf<File, Entry>()

    fun stage(target: File): File {
        val path = target.canonicalFile
        if (path in pending || (target.exists() && !target.isFile)) throw IOException("Invalid file destination")
        val dir = path.parentFile ?: throw IOException("Missing parent")
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot create folder")
        val temp = File.createTempFile(".mate-", ".tmp", dir)
        pending[path] = Entry(path, temp)
        return temp
    }

    fun publish(commit: () -> Unit) {
        try {
            for (file in pending.values) {
                val dst = file.target
                if (dst.exists()) {
                    if (!dst.isFile) throw IOException("Invalid file destination")
                    val old = File.createTempFile(".mate-", ".bak", dst.parentFile)
                    if (!dst.renameTo(old)) {
                        old.delete()
                        throw IOException("Cannot keep original")
                    }
                    file.original = old
                }
                if (!file.temp.renameTo(dst)) throw IOException("Cannot install file")
                file.installed = true
            }
            commit()
        } catch (failure: Throwable) {
            for (file in pending.values.reversed()) {
                val old = file.original
                if (old != null) {
                    if (!old.renameTo(file.target)) failure.addSuppressed(IOException("Cannot restore original"))
                } else if (file.installed && !file.target.delete()) {
                    failure.addSuppressed(IOException("Cannot remove new file"))
                }
            }
            throw failure
        }
        pending.values.forEach { it.original?.delete() }
    }

    override fun close() {
        pending.values.forEach { it.temp.delete() }
    }
}
