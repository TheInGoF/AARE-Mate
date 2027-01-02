// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import app.idmate.mate.link.StickLink
import java.io.IOException
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Text as it comes in, cut at the prompt. */
internal class PromptText {
    private val lock = Object()
    private val text = StringBuilder()
    private var broken: String? = null

    fun add(s: String) = synchronized(lock) { text.append(s); lock.notifyAll() }
    fun broken(why: String) = synchronized(lock) { if (broken == null) broken = why; lock.notifyAll() }
    /** What came before and nobody waited for is no answer to the next line. */
    fun clear() = synchronized(lock) { text.setLength(0) }

    fun answer(ms: Long): String? = synchronized(lock) {
        val end = System.nanoTime() + ms * 1_000_000
        while (true) {
            val i = text.indexOf(">")
            if (i >= 0) return text.substring(0, i).also { text.delete(0, i + 1) }
            broken?.let { throw IOException(it) }
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) return null
            lock.wait(left)
        }
        @Suppress("UNREACHABLE_CODE") null
    }
}

/** An ELM module over the serial port of classic Bluetooth (paired in Android's settings before). */
@SuppressLint("MissingPermission")                      // asked for before a module can be chosen
internal class SerialPort(device: BluetoothDevice) : ElmPort {
    override val own = false
    private val text = PromptText()
    private val socket = device.createRfcommSocketToServiceRecord(SPP)

    init {
        try { socket.connect() } catch (e: IOException) { runCatching { socket.close() }; throw e }
        Thread({
            val b = ByteArray(256)
            try {
                while (true) { val n = socket.inputStream.read(b); if (n < 0) break; text.add(String(b, 0, n, Charsets.ISO_8859_1)) }
            } catch (_: IOException) { }
            text.broken("line closed")
        }, "mate-obd-in").apply { isDaemon = true }.start()
    }

    override fun write(text: String) { this.text.clear(); socket.outputStream.write(text.toByteArray(Charsets.ISO_8859_1)); socket.outputStream.flush() }
    override fun answer(ms: Long) = text.answer(ms)
    override fun close() { text.broken("closed"); runCatching { socket.close() } }

    private companion object { val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB") }
}

/** An ELM module over Bluetooth Low Energy: a service with one characteristic to write to and one that tells. */
@SuppressLint("MissingPermission")
internal class LowEnergyPort(context: Context, device: BluetoothDevice) : ElmPort {
    override var own = false
        private set
    private val text = PromptText()
    private val steps = LinkedBlockingQueue<String>()
    private lateinit var out: BluetoothGattCharacteristic
    @Volatile private var closed = false
    private val gatt: BluetoothGatt

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) steps.add("connected")
            else { text.broken("connection lost ($status)"); steps.add("lost") }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { steps.add(if (status == BluetoothGatt.GATT_SUCCESS) "services" else "lost") }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { steps.add(if (status == BluetoothGatt.GATT_SUCCESS) "told" else "lost") }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { steps.add(if (status == BluetoothGatt.GATT_SUCCESS) "written" else "lost") }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = text.add(String(value, Charsets.ISO_8859_1))
        @Deprecated("before Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33) c.value?.let { text.add(String(it, Charsets.ISO_8859_1)) }
        }
    }

    init {
        gatt = device.connectGatt(context.applicationContext, false, callback, BluetoothDevice.TRANSPORT_LE) ?: throw IOException("Bluetooth off")
        try {
            step("connected", 15_000)
            if (!gatt.discoverServices()) throw IOException("services not read")
            step("services", 10_000)
            own = gatt.getService(StickLink.SERVICE) != null
            val (tells, takes) = choose(gatt) ?: throw NoElm("no serial service")
            out = takes
            gatt.setCharacteristicNotification(tells, true)
            val d = tells.getDescriptor(CCCD) ?: throw NoElm("no notifications")
            val on = if (tells.has(BluetoothGattCharacteristic.PROPERTY_NOTIFY)) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) gatt.writeDescriptor(d, on)
            else @Suppress("DEPRECATION") { d.value = on; gatt.writeDescriptor(d) }
            step("told", 5_000)
        } catch (e: Exception) { close(); throw e }
    }

    private fun step(want: String, ms: Long) {
        if (steps.poll(ms, TimeUnit.MILLISECONDS) != want) throw IOException("Bluetooth: not $want")
    }

    override fun write(text: String) {
        this.text.clear()
        // 20 bytes fit without agreeing on a size; each one waits for the one before
        for (part in text.toByteArray(Charsets.ISO_8859_1).toList().chunked(20)) {
            if (closed) throw IOException("closed")
            steps.clear()
            val quick = out.has(BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) && !out.has(BluetoothGattCharacteristic.PROPERTY_WRITE)
            val type = if (quick) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            if (Build.VERSION.SDK_INT >= 33) gatt.writeCharacteristic(out, part.toByteArray(), type)
            else @Suppress("DEPRECATION") { out.writeType = type; out.value = part.toByteArray(); gatt.writeCharacteristic(out) }
            step("written", 3_000)
        }
    }

    override fun answer(ms: Long) = text.answer(ms)

    override fun close() {
        closed = true
        text.broken("closed"); steps.add("lost")
        runCatching { gatt.disconnect() }; runCatching { gatt.close() }
    }

    companion object {
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private fun short(id: String): UUID = UUID.fromString("0000$id-0000-1000-8000-00805f9b34fb")
        /** The serial services of common modules, the likeliest first. */
        private val KNOWN = listOf(short("ffe0"), short("fff0"), short("18f0"), UUID.fromString("e7810a71-73ae-499d-8c15-faa9aef0c3f2"))

        private fun BluetoothGattCharacteristic.has(p: Int) = properties and p != 0

        /** The characteristics that tell and that take: of a known service, else of any other that is not Bluetooth's own or the stick's. */
        fun choose(g: BluetoothGatt): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
            val serial = g.services.filter { it.uuid != StickLink.SERVICE }
                .sortedBy { KNOWN.indexOf(it.uuid).let { i -> if (i < 0) KNOWN.size else i } }
                .filter { it.uuid in KNOWN || !it.uuid.toString().startsWith("000018") }
            for (s in serial) {
                val tells = s.characteristics.firstOrNull { it.has(BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) }
                    ?: continue
                val takes = s.characteristics.filter { it.has(BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) }
                    .let { w -> w.firstOrNull { it != tells } ?: w.firstOrNull() } ?: continue
                return tells to takes
            }
            return null
        }
    }
}
