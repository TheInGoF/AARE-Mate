// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Empties [queue] to the server, one row after the other like the stick: a row goes only after the server's receipt for exactly
 * this telegram. No receipt, no net: everything stays and is tried again, later each time. A single row the server never
 * confirms while it does confirm the next one is given up after [GIVE_UP] tries, so it cannot hold back the rest.
 */
internal class SendLoop(
    private val queue: RowQueue, private val user: String, private val key: ByteArray, private val version: String,
    private val connect: () -> SendLink, private val log: (String) -> Unit,
    private val waitMs: Long = 8_000, private val pauses: List<Long> = listOf(5, 15, 60, 300, 900).map { it * 1000L },
) {
    enum class State { OFF, WAITING, SENDING, NO_NET, REFUSED, CERTIFICATE, NO_RECEIPT }

    @Volatile var state = State.OFF; private set
    @Volatile var sent = 0L; private set
    @Volatile var lastAt = 0L; private set
    @Volatile private var running = true
    private val more = Semaphore(0)
    private val failed = HashMap<Long, Int>()
    private var tries = 0
    private var logged: State? = null

    /** A new row waits. */
    fun wake() { more.release() }
    /** The net is back or the settings are new: not at the end of a long pause but now. */
    fun again() { tries = 0; more.release() }
    fun stop() { running = false; more.release() }

    fun run() {
        state = State.WAITING
        while (running) {
            if (queue.size() == 0) { await(60_000); continue }
            try {
                connect().use(::drain)
            } catch (e: Exception) {
                fail(reason(e))
                if (running) await(pauses[minOf(tries++, pauses.size - 1)])
            }
        }
        state = State.OFF
    }

    private class NoReceipt : IOException()

    private fun drain(link: SendLink) {
        link.publish("tele/$user/data", StickTelegram.info(version, key))
        var idle = 0
        while (running) {
            val head = queue.oldest(2)
            if (head.isEmpty()) {
                // stays connected between two rows of a drive, not while the car is parked
                if (idle >= IDLE_ROUNDS) { if (state != State.NO_RECEIPT) state = State.WAITING; return }
                if (!await(IDLE_MS)) { idle++; link.ping() }
                continue
            }
            idle = 0
            if (send(link, head[0])) continue
            val n = (failed[head[0].id] ?: 0) + 1
            // is it this row or the server? The next one tells
            if (head.size < 2 || !send(link, head[1])) throw NoReceipt()
            failed[head[0].id] = n
            if (n >= GIVE_UP) { queue.remove(head[0].id); failed.remove(head[0].id); log("one row given up, the server never confirmed it") }
        }
    }

    private fun send(link: SendLink, row: RowQueue.Kept): Boolean {
        val frame = StickTelegram.values(row.plain, key)
        val want = StickTelegram.receipt(frame)
        link.publish("tele/$user/data", frame)
        val until = System.nanoTime() + waitMs * 1_000_000
        while (true) {
            val left = (until - System.nanoTime()) / 1_000_000
            if (left <= 0) return false
            if (link.receipt(left) != want) continue
            queue.remove(row.id)
            failed.remove(row.id)
            sent++; lastAt = System.currentTimeMillis(); tries = 0
            if (state != State.SENDING) { state = State.SENDING; note(State.SENDING) }
            return true
        }
    }

    private fun await(ms: Long): Boolean {
        val woken = more.tryAcquire(ms, TimeUnit.MILLISECONDS)
        more.drainPermits()
        return woken
    }

    private fun fail(s: State) { if (running) { state = s; note(s) } }

    /** Once per change: no address, no account and no value in the log. */
    private fun note(s: State) {
        if (s == logged) return
        logged = s
        log(when (s) {
            State.SENDING -> "connected over TLS, the server confirms"
            State.REFUSED -> "sign-in refused, ${queue.size()} rows wait"
            State.CERTIFICATE -> "certificate not accepted, nothing sent, ${queue.size()} rows wait"
            State.NO_RECEIPT -> "connected, but no receipt from IDmate, ${queue.size()} rows wait"
            else -> "server not reached, ${queue.size()} rows wait"
        })
    }

    companion object {
        private const val GIVE_UP = 5
        private const val IDLE_MS = 40_000L
        private const val IDLE_ROUNDS = 3

        fun reason(e: Exception): State = when {
            e is SignInRefused -> State.REFUSED
            generateSequence<Throwable>(e) { it.cause }.any { it is java.security.cert.CertificateException
                || it is javax.net.ssl.SSLPeerUnverifiedException } -> State.CERTIFICATE
            e is NoReceipt -> State.NO_RECEIPT
            else -> State.NO_NET
        }
    }
}
