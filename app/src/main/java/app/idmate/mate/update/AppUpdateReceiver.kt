// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import app.idmate.mate.carlink.ShizukuStartJob
import net.prototux.aare.BuildConfig
import net.prototux.aare.DiagLog
import net.prototux.aare.service.ProjectionService

/**
 * Two things around Mate's own update (System L-144): after the new version is in, Android has ended Mate - this brings
 * it back as after a start of the tablet, so the connection to the car comes again by itself. And the answers of
 * Android's installer, when the update went that way.
 */
class AppUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> replaced(context)
            AppInstaller.ACTION_STATUS -> answered(context, intent)
        }
    }

    private fun replaced(context: Context) {
        DiagLog.add("update: Mate was replaced, now ${BuildConfig.VERSION_NAME}", area = "APP")
        AppUpdater.clean(context)
        // what the start of the tablet does (BootReceiver) ...
        runCatching { ProjectionService.startIdleIfEnabled(context) }
            .onFailure { DiagLog.add("update: service not started - ${it.javaClass.simpleName}: ${it.message}", area = "APP") }
        ShizukuStartJob.schedule(context)
        // ... and a car that is still there on Bluetooth is connected again (the update was started from its screen)
        runCatching { ProjectionService.probeWireless(context) }
            .onFailure { DiagLog.add("update: car not looked for - ${it.javaClass.simpleName}: ${it.message}", area = "APP") }
    }

    private fun answered(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> DiagLog.add("update: install through Android's installer - success", area = "APP")
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                DiagLog.add("update: Android's installer asks on the tablet", area = "APP")
                @Suppress("DEPRECATION")
                val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                val shown = ask != null && runCatching { context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                if (shown) AppUpdater.installAnswered(context, null, confirm = true, problem = null)
                else AppUpdater.installAnswered(context, null, confirm = false, problem = "the question could not be opened on the tablet")
            }
            else -> {
                DiagLog.add("update: install through Android's installer failed - status $status $message", area = "APP")
                AppUpdater.installAnswered(context, null, confirm = false, problem = message.ifBlank { "status $status" })
            }
        }
    }
}
