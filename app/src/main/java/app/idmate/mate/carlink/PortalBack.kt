// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Network
import net.prototux.aare.DiagLog

/**
 * What [PortalPage] tells Mate: the page runs in a process of its own (System I-162), the log and the Wi-Fi's check
 * stay in Mate's. Not exported - only Mate itself sends here.
 */
class PortalBack : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(LINE)?.let { DiagLog.add("login page: ${it.take(400)}", area = "NET") }
        if (intent.getBooleanExtra(CLOSED, false)) {
            @Suppress("DEPRECATION")
            val n = intent.getParcelableExtra<Network>(NETWORK) ?: PortalLogin.pending?.first ?: return
            val app = context.applicationContext
            Thread { PortalLogin.recheck(app, n) }.apply { isDaemon = true }.start()
        }
    }

    companion object {
        const val LINE = "line"
        const val CLOSED = "closed"
        const val NETWORK = "network"
        const val URL = "url"

        fun say(context: Context, line: String) = send(context, Intent().putExtra(LINE, line))
        fun closed(context: Context, network: Network, line: String) =
            send(context, Intent().putExtra(LINE, line).putExtra(CLOSED, true).putExtra(NETWORK, network))
        private fun send(context: Context, intent: Intent) {
            runCatching { context.sendBroadcast(intent.setClass(context, PortalBack::class.java)) }
        }
    }
}
