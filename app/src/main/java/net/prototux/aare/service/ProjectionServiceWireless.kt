// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.service

import app.idmate.mate.carlink.CarInternet
import app.idmate.mate.debug.DiagAapLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.aare.R
import net.prototux.aare.aap.wireless.WirelessBootstrapException
import net.prototux.aare.service.ProjectionService.Companion.WIRELESS_RETRIES
import net.prototux.aare.service.ProjectionService.Companion.WIRELESS_RETRY_DELAY_MS
import net.prototux.aare.service.ProjectionService.Companion._state
import net.prototux.aare.transport.wireless.WirelessConnector

/**
 * Wireless: Bluetooth bootstrap, join the car's Wi-Fi, TCP to its AAP server. Runs in the
 * foreground service because Android only lets foreground apps request Wi-Fi networks.
 */
internal fun ProjectionService.connectWireless(address: String) {
    // said, not silent (18.11.2026: the car offered wireless twice while the cable was in, and nothing showed why
    // it did not go wireless): over the cable the car stays wired, as with Android Auto
    if (session != null) { log("wireless: the car offers it, but the cable is in - unplug it to go wireless"); return }
    if (wirelessJob?.isActive == true) return
    if (android.os.Build.VERSION.SDK_INT >= 31 &&
        checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
        log("wireless: missing permissions BLUETOOTH_CONNECT")
        return
    }
    val adapter = getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: return
    val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return
    // Pass the phone's stable id as the WPP device serial and phone_info.instance_id: strict head
    // units (#46) want the serial in the version response before they send the WifiStartRequest,
    // and Google's receiver library ignores every phone message except pings and
    // version responses until phone_info carries an instance id.
    val connector = WirelessConnector(this, DiagAapLog,
        WirelessConnector.Options(bootstrap = net.prototux.aare.aap.wireless.WirelessBootstrap.Options(
            deviceSerial = settings.instanceId, instanceId = settings.instanceId, deviceName = runCatching { adapter.name }.getOrNull())))
    val missing = connector.missingPermissions()
    if (missing.isNotEmpty()) {
        log("wireless: missing permissions ${missing.joinToString { it.substringAfterLast('.') }}")
        return
    }
    lastWirelessAddress = address
    log("wireless: connecting to ${runCatching { device.name }.getOrNull() ?: address}")
    _state.update { it.copy(status = getString(R.string.notif_status_connecting_wirelessly)) }
    wirelessJob = scope.launch {
        // Right after the Bluetooth link comes up some cars accept the connection but don't
        // start Android Auto yet (the Mach-E hangs up after a few silent seconds, #74); a
        // little later they do. The retries run in this job, so the service stays up meanwhile.
        var retries = 0
        while (true) {
            try {
                val transport = connector.connect(device)
                startSession(transport, wireless = true, peerKey = address, trustOnFirstUse = true)
                // what the tablet's internet goes over now (CarInternet)
                main.postDelayed({
                    // the car's Wi-Fi with a login page: said on the car screen too, once per drive
                    if (CarInternet.report(this@connectWireless))
                        session?.runtime?.notice(getString(R.string.car_internet_login_title), getString(R.string.car_internet_login_text), durationMs = 12_000)
                }, 15_000)
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("wireless: ${e.message}")
                val carNotReady = generateSequence<Throwable>(e) { it.cause }.any { it is WirelessBootstrapException && it.whileNegotiating }
                if (carNotReady && retries < WIRELESS_RETRIES && session == null) {
                    retries++
                    val wait = WIRELESS_RETRY_DELAY_MS * retries
                    log("wireless: the car didn't start Android Auto yet; trying again in ${wait / 1000} s ($retries/$WIRELESS_RETRIES)")
                    delay(wait)
                    if (session == null) continue
                    return@launch
                }
                _state.update { it.copy(status = getString(R.string.notif_status_not_connected), lastError = getString(R.string.error_wireless_failed)) }
                return@launch
            }
        }
    }
}

/**
 * The car was already connected over Bluetooth when AARE opened, so the ACL-connect broadcast
 * that normally starts wireless never fired (#56). Find a connected wireless head unit and
 * start the flow. No-op (with a clear log) if a session is up or nothing is connected.
 */
@android.annotation.SuppressLint("MissingPermission") // checked by missingPermissions() before
internal fun ProjectionService.probeConnectedWireless() {
    if (!settings.wireless || wirelessJob?.isActive == true) { scheduleIdleStop(); return }
    if (session != null) { log("wireless: already connected; unplug USB first to connect wirelessly"); scheduleIdleStop(); return }
    val connector = WirelessConnector(this, DiagAapLog)
    if (connector.missingPermissions().isNotEmpty()) { scheduleIdleStop(); return }
    val device = runCatching { connector.findConnectedHeadUnits() }.getOrDefault(emptyList()).firstOrNull()
    if (device == null) {
        // a car connected for the calls whose Android Auto service Android does not know (yet): its services asked anew -
        // the answer starts wireless by itself (WirelessReceiver), where it offers Android Auto wireless (18.11.2026: the
        // log said "no Android Auto car connected" with the car connected for the phone)
        val others = runCatching { connector.connectedDevices() }.getOrDefault(emptyList())
        if (others.isEmpty()) log("wireless: no car connected over Bluetooth")
        else {
            val names = others.joinToString { runCatching { it.name }.getOrNull() ?: it.address }
            log("wireless: connected over Bluetooth: $names - none known to offer Android Auto wireless yet, asking their services anew")
            val asked = others.count { runCatching { it.fetchUuidsWithSdp() }.getOrDefault(false) }
            if (asked == 0) log("wireless: the services could not be asked")
        }
        scheduleIdleStop()
        return
    }
    log("wireless: ${runCatching { device.name }.getOrNull() ?: device.address} already connected over Bluetooth, connecting")
    connectWireless(device.address)
}
