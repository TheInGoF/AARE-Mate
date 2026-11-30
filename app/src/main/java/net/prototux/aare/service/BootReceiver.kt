// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.idmate.mate.carlink.PowerState
import app.idmate.mate.carlink.ShizukuStartJob

/** After a reboot: starts the idle service (if the developer server is on) and plans the start of Shizuku. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        // the tablet's own start into the log, with its battery (System I-136: after an empty battery it did not come up)
        net.prototux.aare.DiagLog.add("tablet started: " + PowerState.battery(context), area = "POWER")
        ProjectionService.startIdleIfEnabled(context)
        // after a restart Shizuku is gone: Mate starts it itself a little after the boot (System L-063)
        ShizukuStartJob.schedule(context)
    }
}
