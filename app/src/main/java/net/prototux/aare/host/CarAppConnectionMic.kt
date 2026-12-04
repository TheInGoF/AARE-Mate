// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host

import android.Manifest
import android.os.ParcelFileDescriptor
import androidx.car.app.IAppHost
import androidx.car.app.media.CarAudioCallback
import androidx.car.app.media.OpenMicrophoneRequest
import androidx.car.app.media.OpenMicrophoneResponse
import androidx.car.app.serialization.Bundleable
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import net.prototux.aare.host.CarAppConnection.Companion.MIC_QUEUE_CHUNKS

// ------------------------------------------------------------------ microphone

/**
 * IAppHost.openMicrophone is synchronous: we return a pipe whose read end the app reads
 * 16 kHz mono PCM from, and keep the write end fed with the car's microphone.
 */
internal fun CarAppConnection.openMic(requestBundle: Bundleable): Bundleable? {
    // The car's microphone is the cabin audio: only an app that holds RECORD_AUDIO itself may open it (null = refused, as when no mic is available).
    if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
        log("microphone refused: RECORD_AUDIO not granted")
        return null
    }
    val request = runCatching { requestBundle.get() as OpenMicrophoneRequest }.getOrNull()
    val pipe = ParcelFileDescriptor.createReliablePipe()
    val p = MicPipe(this, ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]), pipe[0])
    val handle = env.openMicrophone(this, sink = p::write, onStopped = {
        runCatching { request?.carAudioCallbackDelegate?.onStopRecording() }
        p.stop()
    })
    if (handle == null) {
        p.stop()
        return null
    }
    mic = p
    p.attach(handle)
    // cleanup() ran meanwhile (binder thread): it couldn't see this one.
    if (cleanedUp) p.stop()
    val response = OpenMicrophoneResponse.Builder(object : CarAudioCallback {
        override fun onStopRecording() { main.post { p.stop() } }
    }).setCarMicrophoneDescriptor(pipe[0]).build()
    return Bundleable.create(response)
}

/**
 * One opened microphone: the PCM goes through a bounded queue to a thread of its own that writes the app's
 * pipe. The sink runs on the AAP reader thread, which must never block, and a pipe the app stops reading
 * fills up in about 2 s: when the app falls that far behind, chunks are dropped (whole, so samples stay aligned).
 */
internal class MicPipe(private val owner: CarAppConnection, private val out: OutputStream, private val readEnd: ParcelFileDescriptor) {
    private val queue = ArrayBlockingQueue<ByteArray>(MIC_QUEUE_CHUNKS)
    private val stopped = AtomicBoolean()
    @Volatile private var handle: MicHandle? = null
    private val writer = Thread({
        try {
            while (true) out.write(queue.take())
        } catch (_: InterruptedException) {
        } catch (_: IOException) {
            owner.main.post { stop() } // the app closed its end
        }
    }, "aare-mic-pipe").apply { isDaemon = true; start() }

    /** Any thread, never blocks. The caller may reuse [data]: it is copied. */
    fun write(data: ByteArray, off: Int, len: Int) {
        if (!stopped.get()) queue.offer(data.copyOfRange(off, off + len))
    }

    fun attach(h: MicHandle) {
        handle = h
        if (stopped.get()) h.close() // stopped before the runtime answered
    }

    /** Idempotent, any thread: the app, the router (another listener took over) or [cleanup]. */
    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        if (owner.mic === this) owner.mic = null
        handle?.close()
        writer.interrupt()
        runCatching { out.close() }
        // System I-172: our copy of the read end too (the app holds its own), or it stays open until the collector runs
        runCatching { readEnd.close() }
    }
}
