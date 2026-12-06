// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import app.idmate.mate.core.ShizukuShell
import net.prototux.aare.DiagLog
import rikka.shizuku.Shizuku
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Puts a downloaded APK of Mate in place without a dialog on the tablet (System L-144). First through Shizuku, as the
 * shell may install without asking; without Shizuku through Android's own installer, which lets an app update itself
 * without a question on Android 12 and later - and where it still asks, the question is opened on the tablet.
 */
internal object AppInstaller {
    private const val AREA = "APP"
    internal const val ACTION_STATUS = "app.idmate.mate.update.INSTALL_STATUS"

    /**
     * Installs [apk]; null when it went well or the answer comes later ([AppUpdateReceiver]), else what went wrong.
     * After a success Android ends Mate, so the lines after it are seldom reached.
     */
    fun install(context: Context, apk: File, release: AppRelease): String? {
        // the release's APK belongs to this very app: a test build with a name of its own must not install the other one
        val pkg = runCatching { context.packageManager.getPackageArchiveInfo(apk.path, 0)?.packageName }.getOrNull()
        if (pkg == null) return "the download is not an APK"
        if (pkg != context.packageName) return "the APK is $pkg, this app is ${context.packageName}"
        if (ShizukuShell.ready()) {
            val p = try { shell("pm install -r -S ${apk.length()} 2>&1") } catch (e: Exception) {
                DiagLog.add("update: install through Shizuku could not start - ${e.javaClass.simpleName}: ${e.message}", area = AREA)
                null
            }
            if (p != null) {
                DiagLog.add("update: install of ${release.version} through Shizuku starts", area = AREA)
                val answer = feed(p, apk)
                DiagLog.add("update: install through Shizuku - ${answer.ifBlank { "no answer" }}", area = AREA)
                return if (answer.contains("Success")) null else answer.ifBlank { "no answer from the installer" }
            }
        }
        DiagLog.add("update: install of ${release.version} through Android's installer starts", area = AREA)
        session(context, apk)
        return null
    }

    /** A shell command through Shizuku whose input can be written (ShizukuShell.run reads the output only). */
    private fun shell(cmd: String): Process {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        return m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
    }

    /** Writes [apk] into the installer's input and gives back what it answered (its last lines, in one). */
    private fun feed(p: Process, apk: File): String {
        val said = StringBuffer()
        // read beside the writing: an installer that answers early must not wait on a full pipe
        val reader = thread(name = "mate-update-out") { runCatching { said.append(p.inputStream.bufferedReader().readText()) } }
        var broken: IOException? = null
        try {
            p.outputStream.use { out -> apk.inputStream().use { it.copyTo(out, 256 * 1024) } }
        } catch (e: IOException) { broken = e }
        try { reader.join(); p.waitFor() } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        runCatching { p.destroy() }
        val text = said.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }.takeLast(3).joinToString(" / ")
        return if (text.isEmpty() && broken != null) "${broken.javaClass.simpleName}: ${broken.message}" else text
    }

    /** Android's own installer; its answer comes to [AppUpdateReceiver]. */
    private fun session(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            // an app may update itself without a question (needs UPDATE_PACKAGES_WITHOUT_USER_ACTION in the manifest)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { s ->
                s.openWrite("mate.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out, 256 * 1024) }
                    s.fsync(out)
                }
                val intent = Intent(context, AppUpdateReceiver::class.java).setAction(ACTION_STATUS)
                // mutable: the installer writes its answer into the intent
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                s.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}
