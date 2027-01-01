// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.route

import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/** A map server for the tests: keeps what was posted, as path to body, and answers what [answer] says - 201 by itself. */
internal class CollectingServer(var answer: (path: String, body: String) -> Pair<Int, String> = { _, _ -> 201 to "" }) : AutoCloseable {
    private val socket = ServerSocket(0)
    val address = "http://127.0.0.1:${socket.localPort}"
    val posted = CopyOnWriteArrayList<Pair<String, String>>()

    init {
        Thread {
            while (!socket.isClosed) runCatching { socket.accept().use { s ->
                val input = s.getInputStream()
                fun line(): String { val b = StringBuilder(); while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.append(c.toChar()) }; return b.toString() }
                val path = line().split(' ')[1]
                var length = 0
                while (true) { val l = line(); if (l.isEmpty()) break; if (l.startsWith("content-length", true)) length = l.substringAfter(':').trim().toInt() }
                val body = String(input.readNBytes(length))
                posted += path to body
                val (code, text) = answer(path, body)
                s.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Length: ${text.toByteArray().size}\r\nConnection: close\r\n\r\n$text".toByteArray()); flush() }
            } }
        }.apply { isDaemon = true }.start()
    }

    override fun close() = socket.close()
}
