// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import app.idmate.mate.link.StickLink
import app.idmate.mate.link.Telemetry
import app.idmate.mate.link.send.SendConfig
import java.io.IOException
import net.prototux.aare.DiagLog

/** The chosen ELM module: which one, and what is needed to open it. */
@SuppressLint("MissingPermission")
internal class ObdModule(val address: String, val name: String, val lowEnergy: Boolean) {
    fun save(c: Context) = prefs(c).edit().putString("address", address).putString("name", name).putBoolean("le", lowEnergy).apply()

    private fun port(c: Context): ElmPort {
        if (!StickLink.permitted(c)) throw IOException("no Bluetooth permission")
        val adapter = c.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled } ?: throw IOException("Bluetooth off")
        val d = adapter.getRemoteDevice(address)
        return if (lowEnergy) LowEnergyPort(c, d) else SerialPort(d)
    }

    fun link(c: Context, telemetry: Telemetry, changed: Runnable) = ObdLink(telemetry, address == StickLink.saved(c), { port(c) },
        { SendConfig.optional(c) }, changed::run, { DiagLog.add("obd module: $it", area = "SEND") })

    fun test(c: Context) = ObdLink.test { port(c) }

    companion object {
        /** A module belongs to the tablet it is paired with: not part of Mate's transfer file. */
        const val PREFS = "obd_module"
        private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        @JvmStatic fun load(c: Context): ObdModule? = prefs(c).run {
            getString("address", null)?.let { ObdModule(it, getString("name", "").orEmpty(), getBoolean("le", false)) } }
        fun forget(c: Context) = prefs(c).edit().clear().apply()

        fun of(d: BluetoothDevice) = ObdModule(d.address, d.name ?: d.address, d.type == BluetoothDevice.DEVICE_TYPE_LE)

        /** What is paired with the tablet (classic modules are only found there). */
        fun paired(c: Context): List<ObdModule> = runCatching {
            c.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty().map(::of).sortedBy { it.name } }.getOrDefault(emptyList())
    }
}
