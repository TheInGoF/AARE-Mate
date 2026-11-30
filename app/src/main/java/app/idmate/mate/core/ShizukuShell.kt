// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/**
 * Shell commands through Shizuku (the shell may what an app may not: forget a Wi-Fi, read the battery statistics,
 * change a secure setting). One place for it (System L-126: CarWifiForget and BatteryWatch each had their own copy).
 */
object ShizukuShell {
    /** Shizuku runs and Mate may use it. */
    fun ready(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** The output of [cmd], at most [maxLines] lines (the rest is not read); throws when Shizuku cannot start it. */
    fun run(cmd: Array<String>, maxLines: Int = 400): List<String> {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val p = m.invoke(null, cmd, null, null) as Process
        val out = ArrayList<String>()
        try {
            p.inputStream.bufferedReader().useLines { seq -> for (l in seq) { out += l; if (out.size >= maxLines) break } }
        } finally { runCatching { p.destroy() } }
        return out
    }
}
