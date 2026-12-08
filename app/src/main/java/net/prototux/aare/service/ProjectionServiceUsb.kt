// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.service

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import app.idmate.mate.carlink.UsbReattach
import net.prototux.aare.service.ProjectionService.Companion.ACTION_USB_PERMISSION
import net.prototux.aare.service.ProjectionService.Companion.WIRELESS_AFTER_UNPLUG_MS
import net.prototux.aare.transport.UsbAccessoryTransport

internal fun ProjectionService.openUsb(accessory: UsbAccessory) {
    // A head unit back after a drop is announced twice (its re-attach, and our wait for it).
    if (session != null && UsbReattach.same(usbAccessory, accessory)) {
        log("USB: already connected to this head unit")
        return
    }
    usbAccessory = accessory
    val usb = getSystemService(UsbManager::class.java)
    // Some phones (Samsung) don't grant the permission with USB_ACCESSORY_ATTACHED: opening
    // then fails with "User has not given permission to accessory". Ask, and open once granted.
    if (!usb.hasPermission(accessory)) {
        requestUsbPermission(usb, accessory)
        return
    }
    // not opened (busy, gone again): nothing runs - look whether the service is still needed, as after a refused
    // permission; called from the permission or the wait for the head unit no one else looks (I-191)
    val transport = runCatching { UsbAccessoryTransport(usb, accessory) }
        .onFailure { log("USB: ${it.message}"); usbAccessory = null; scheduleIdleStop() }.getOrNull() ?: return
    startSession(transport, wireless = false, peerKey = usbPeerKey(accessory), trustOnFirstUse = false)
}

/**
 * Shows the system USB permission dialog for [accessory]; [openUsb] runs again when granted.
 * The PendingIntent is explicit (our package) and mutable: the system adds
 * EXTRA_PERMISSION_GRANTED and EXTRA_ACCESSORY to it.
 */
internal fun ProjectionService.requestUsbPermission(usb: UsbManager, accessory: UsbAccessory) {
    if (UsbReattach.same(usbPermissionPending, accessory)) return // dialog already showing
    usbPermissionPending = accessory
    if (usbPermissionReceiver == null) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != ACTION_USB_PERMISSION || destroyed) return
                val acc = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
                    ?: usbPermissionPending
                usbPermissionPending = null
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) ||
                    (acc != null && getSystemService(UsbManager::class.java).hasPermission(acc))
                if (granted && acc != null) {
                    log("USB: permission granted")
                    if (session == null) openUsb(acc)
                } else {
                    log("USB: permission denied")
                    usbAccessory = null
                    usbRetries = 0
                    scheduleIdleStop()
                }
            }
        }
        ContextCompat.registerReceiver(this, receiver, IntentFilter(ACTION_USB_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED)
        usbPermissionReceiver = receiver
    }
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
    val pi = PendingIntent.getBroadcast(this, 0, Intent(ACTION_USB_PERMISSION).setPackage(packageName), flags)
    log("USB: asking for permission to use the accessory")
    runCatching { usb.requestPermission(accessory, pi) }.onFailure {
        log("USB: permission request failed: ${it.message}")
        usbPermissionPending = null
        scheduleIdleStop()
        return
    }
    // Not answered (dialog dismissed without a broadcast): stop waiting after a while.
    main.postDelayed({
        if (UsbReattach.same(usbPermissionPending, accessory)) { usbPermissionPending = null; scheduleIdleStop() }
    }, 120_000)
}

/**
 * What a trusted certificate is keyed on for USB: the accessory strings the head unit reports.
 * The head unit chooses them, so a new certificate under a known key still needs the user's Trust.
 */
internal fun ProjectionService.usbPeerKey(accessory: UsbAccessory) =
    "usb:${accessory.manufacturer}|${accessory.model}|${runCatching { accessory.serial }.getOrNull().orEmpty()}"

/** Waits for the head unit of a dropped USB link to come back, then reconnects (see [UsbReattach.next]). */
internal fun ProjectionService.awaitUsbHeadUnit(wanted: UsbReattach.Id) {
    usbWait?.let(main::removeCallbacks)
    val since = SystemClock.elapsedRealtime()
    val look = object : Runnable {
        override fun run() {
            if (usbWait !== this) return
            if (destroyed || session != null) { usbWait = null; return }
            val usb = getSystemService(UsbManager::class.java)
            val back = runCatching { usb.accessoryList?.firstOrNull { UsbReattach.id(it) == wanted } }.getOrNull()
            val permitted = back != null && runCatching { usb.hasPermission(back) }.getOrDefault(false)
            val waited = SystemClock.elapsedRealtime() - since
            // the cable pulled, not a dropped link (18.11.2026: "Wenn ich jetzt das Kabel abziehe, erwarte ich nichts. Und
            // das Gerät ist auch direkt offline"): the car stays connected over Bluetooth for the calls, so nothing else
            // starts wireless - after a short look for the USB head unit Mate goes wireless itself
            if (back == null && waited >= WIRELESS_AFTER_UNPLUG_MS && settings.wireless) {
                usbWait = null
                usbAccessory = null
                usbRetries = 0
                log("USB: the cable seems out - going wireless")
                probeConnectedWireless()
                return
            }
            when (UsbReattach.next(back != null, permitted, waited)) {
                UsbReattach.Step.WAIT -> main.postDelayed(this, UsbReattach.LOOK_EVERY_MS)
                UsbReattach.Step.OPEN, UsbReattach.Step.ASK -> {
                    usbWait = null
                    log("USB: head unit back after $waited ms${if (permitted) "" else ", without the USB permission"}")
                    openUsb(back!!) // asks for the permission when it's missing
                }
                UsbReattach.Step.GIVE_UP -> {
                    usbWait = null
                    log("USB: head unit not back after $waited ms")
                    usbAccessory = null
                    usbRetries = 0
                    if (settings.wireless) probeConnectedWireless() else scheduleIdleStop()
                }
            }
        }
    }
    usbWait = look
    main.postDelayed(look, UsbReattach.FIRST_LOOK_MS)
}
