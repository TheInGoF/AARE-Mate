// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** The server took the connection but not the account or the password. */
internal class SignInRefused(code: Int) : IOException("sign-in refused ($code)")

/** What the sending needs of a connection; the tests have one of their own. */
internal interface SendLink : AutoCloseable {
    fun publish(topic: String, payload: ByteArray)
    /** The next receipt, null when none came in time. Throws when the connection is gone. */
    fun receipt(waitMs: Long): String?
    fun ping()
}

/**
 * As much of MQTT 3.1.1 as one sender needs, over TLS only: sign in, hear the receipts, publish with QoS 1.
 * TLS 1.2 or newer, the server's name is checked, its certificate comes from a CA Android trusts or from the one pinned.
 */
internal class MqttLink(config: SendConfig, clientId: String, timeoutMs: Int = 15_000) : SendLink {
    private val socket: SSLSocket
    private val input: DataInputStream
    private val receipts = LinkedBlockingQueue<String>()
    private val writing = Any()
    private var nextId = 1
    @Volatile private var gone: IOException? = null

    init {
        val raw = Socket()
        var made: SSLSocket? = null
        try {
            raw.connect(InetSocketAddress(config.host, config.port), timeoutMs)
            raw.soTimeout = timeoutMs
            raw.tcpNoDelay = true                       // small packets one by one: waiting to fill them doubles the time per row
            val s = tls(config.caPin).socketFactory.createSocket(raw, config.host, config.port, true) as SSLSocket
            made = s
            s.enabledProtocols = s.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
            s.sslParameters = s.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            s.startHandshake()
            socket = s
            input = DataInputStream(s.inputStream.buffered())
            val head = text("MQTT") + byteArrayOf(4, 0xC2.toByte(), 0, KEEP_ALIVE_S.toByte())      // clean session, name and password
            send(0x10, head + text(clientId) + text(config.user) + text(config.password))
            val ack = packet()
            if (ack.first != 0x20 || ack.second.size < 2) throw IOException("no MQTT server")
            if (ack.second[1].toInt() != 0) throw SignInRefused(ack.second[1].toInt())
            send(0x82, id() + text("tele/${config.user}/ack") + byteArrayOf(1))
            val sub = packet()
            if (sub.first != 0x90 || sub.second.size < 3 || sub.second[2].toInt() and 0x80 != 0) throw IOException("receipts refused")
            s.soTimeout = KEEP_ALIVE_S * 1500
        } catch (e: Throwable) {
            runCatching { made?.close() }; runCatching { raw.close() }
            throw e
        }
        Thread(::listen, "mate-send-in").apply { isDaemon = true }.start()
    }

    override fun publish(topic: String, payload: ByteArray) = send(0x32, text(topic) + id() + payload)
    override fun ping() = send(0xC0, ByteArray(0))

    override fun receipt(waitMs: Long): String? {
        receipts.poll(waitMs, TimeUnit.MILLISECONDS)?.let { if (it.isNotEmpty()) return it }
        gone?.let { throw it }
        return null
    }

    override fun close() {
        runCatching { send(0xE0, ByteArray(0)) }
        runCatching { socket.close() }
    }

    private fun listen() {
        try {
            while (true) {
                val (kind, body) = packet()
                if (kind and 0xF0 != 0x30) continue                     // PUBACK, PINGRESP
                val topic = 2 + ((body[0].toInt() and 0xff) shl 8) + (body[1].toInt() and 0xff)
                val qos = kind shr 1 and 3
                if (qos == 1) send(0x40, body.copyOfRange(topic, topic + 2))
                receipts += String(body, topic + (if (qos > 0) 2 else 0), body.size - topic - (if (qos > 0) 2 else 0), Charsets.US_ASCII)
            }
        } catch (e: Exception) {
            gone = e as? IOException ?: IOException(e.javaClass.simpleName)
            receipts += ""                                              // wakes the one waiting
            runCatching { socket.close() }
        }
    }

    private fun id(): ByteArray = synchronized(writing) {
        val n = nextId
        nextId = if (n == 0xffff) 1 else n + 1
        byteArrayOf((n shr 8).toByte(), n.toByte())
    }

    private fun send(kind: Int, body: ByteArray): Unit = synchronized(writing) {
        var left = body.size
        var head = byteArrayOf(kind.toByte())
        do { val b = left % 128; left /= 128; head += (if (left > 0) b or 0x80 else b).toByte() } while (left > 0)
        val out = socket.outputStream
        out.write(head + body)
        out.flush()
    }

    private fun packet(): Pair<Int, ByteArray> {
        val kind = input.readUnsignedByte()
        var size = 0; var shift = 0
        do {
            if (shift > 21) throw IOException("broken packet")
            val b = input.readUnsignedByte()
            size = size or ((b and 127) shl shift); shift += 7
        } while (b and 128 != 0)
        if (size > MAX_PACKET) throw IOException("packet too large")
        return kind to ByteArray(size).also(input::readFully)
    }

    companion object {
        const val KEEP_ALIVE_S = 60
        private const val MAX_PACKET = 64 * 1024

        private fun text(s: String): ByteArray {
            val b = s.toByteArray(Charsets.UTF_8)
            require(b.size <= 0xffff)
            return byteArrayOf((b.size shr 8).toByte(), b.size.toByte()) + b
        }

        private fun tls(pin: ByteArray?): SSLContext = SSLContext.getInstance("TLS").apply {
            init(null, pin?.let { arrayOf(PinnedCa(it)) }, null)
        }
    }
}

/** Trusts the one CA with this SHA-256 and nothing else. The server sends the CA along; the chain is then checked as usual. */
internal class PinnedCa(private val sha256: ByteArray) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val ca = chain.firstOrNull { MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(it.encoded), sha256) }
            ?: throw CertificateException("not from the pinned CA")
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null); setCertificateEntry("ca", ca) }
        val made = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        made.trustManagers.filterIsInstance<X509TrustManager>().first().checkServerTrusted(chain, authType)
    }
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("no clients")
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
