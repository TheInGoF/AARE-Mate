// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.obd

import app.idmate.mate.link.Telemetry
import app.idmate.mate.link.send.SendSource
import app.idmate.mate.link.send.SendValue
import java.io.IOException
import java.time.Instant
import org.json.JSONObject

/**
 * Asks the car through an ELM module, as route planners do, and hands the values on as the source "obd" (System L-163).
 *
 * The guard that in the stick keeps a sleeping car asleep is Mate's here, as such a module has none. Ingo (02.01.2027):
 * "nur solange AA verbunden ist" (System E-070): the thread lives only from the start to the end of an Android Auto session,
 * [stop] shuts the line at once, and [ElmTalk] looks again before every question. While the stick tells its values, a module
 * beside it is not used: two askers on one bus would mix up their long answers.
 */
internal class ObdLink(
    private val telemetry: Telemetry,
    /** The chosen module is known to be Mate's own stick. */
    private val knownOwn: Boolean,
    private val open: () -> ElmPort,
    private val chosen: () -> Set<SendValue>,
    private val changed: () -> Unit,
    private val log: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : Runnable {
    enum class State { CONNECTING, ASKING, STICK, STICK_MISSING, SILENT, NO_MODULE, NO_ELM }

    @Volatile var state = State.CONNECTING; private set
    @Volatile var module = ""; private set
    @Volatile var answers = 0L; private set
    @Volatile private var live = true
    @Volatile private var port: ElmPort? = null
    private val lock = Object()
    private var own = knownOwn
    private var seq = 0L

    /** The session is over: nothing more goes out, also not what was just about to. */
    fun stop() {
        live = false
        port?.close()
        synchronized(lock) { lock.notifyAll() }
    }

    private fun stickTells(): Boolean = listOf("speed", "soc", "charging", "power")
        .any { f -> telemetry.from(SendSource.STICK, f)?.let { clock() - it.tsMs in -120_000..SendSource.STICK_MS } == true }

    private fun mayAsk() = live && stickTells() == own

    private fun pause(ms: Long) { synchronized(lock) { if (live && ms > 0) lock.wait(ms) } }

    private fun say(s: State, why: String = "") {
        if (s != state) { state = s; log("state ${s.name.lowercase(java.util.Locale.ROOT)}${if (why.isEmpty()) "" else ": $why"}"); changed() }
    }

    override fun run() {
        var misses = 0
        while (live) {
            if (!mayAsk()) { say(if (own) State.STICK_MISSING else State.STICK); pause(2_000); continue }
            try {
                if (state != State.SILENT) say(State.CONNECTING)
                val p = open()
                port = p
                if (!live) break
                own = knownOwn || p.own
                val talk = ElmTalk(p, ::mayAsk)
                talk.begin()
                if (module.isEmpty()) log("module ${talk.name}${if (own) ", Mate's own stick" else ""}")
                module = talk.name
                misses = 0
                rounds(talk)
            } catch (_: NotNow) {
                // told at the top of the loop
            } catch (e: Exception) {
                if (!live) break
                misses++
                say(if (e is NoElm) State.NO_ELM else State.NO_MODULE, e.message ?: e.javaClass.simpleName)
                close()
                pause(minOf(5_000L shl minOf(misses - 1, 4), 60_000L))
            }
            close()
        }
        close()
    }

    private fun close() { port?.let { runCatching { it.close() } }; port = null }

    private class Ask(val q: ObdQuery) { var at = 0L; var missed = 0 }

    private fun rounds(talk: ElmTalk) {
        val asks = ObdQuery.entries.associateWith { Ask(it) }
        var voltage: Double? = null; var voltageAt = 0L
        var silent = 0
        while (live) {
            val now = clock()
            val due = ObdQuery.wanted(own, chosen()).map { asks.getValue(it) }.filter { it.at <= now }
            val got = linkedMapOf<String, Any>()
            var heard = 0
            for (a in due) {
                val bytes = talk.read(a.q)
                if (bytes == null) a.missed++ else { a.missed = 0; heard++ }
                // one this car does not have is asked for seldom
                a.at = clock() + if (a.missed >= MISSES) SELDOM_MS else a.q.everyMs
                if (bytes != null) got += a.q.decode(bytes)
            }
            if (heard > 0) { answers += heard; silent = 0; say(State.ASKING) }
            else if (due.size >= 2 && ++silent >= 2) {
                // nobody answers: the car sleeps or the module is not in it. Left alone for a while
                say(State.SILENT); silent = 0
                asks.values.forEach { it.at = 0; it.missed = 0 }
                pause(QUIET_MS)
                continue
            }
            (got["voltage"] as? Double)?.let { voltage = it; voltageAt = clock() }
            val amps = got["current"] as? Double; val volts = voltage
            if (!own && amps != null && volts != null && clock() - voltageAt < 15_000) got["power"] = Math.round(volts * amps) / 1000.0
            if (got.isNotEmpty()) publish(got)
            val next = ObdQuery.wanted(own, chosen()).minOfOrNull { asks.getValue(it).at }
            pause(if (next == null) 2_000 else (next - clock()).coerceIn(200, 5_000))
        }
    }

    private fun publish(values: Map<String, Any>) {
        telemetry.accept(JSONObject().put("v", 1).put("src", SendSource.OBD).put("ts", Instant.ofEpochMilli(clock()).toString())
            .put("seq", ++seq).put("type", "status").put("data", JSONObject(values)).toString())
        changed()
    }

    companion object {
        const val MISSES = 5
        const val SELDOM_MS = 300_000L
        const val QUIET_MS = 60_000L

        /** The module tried without the car: connected and asked for its name. Its name; throws when it is not there. */
        @Throws(IOException::class)
        fun test(open: () -> ElmPort): Pair<String, Boolean> {
            val p = open()
            try { return ElmTalk(p) { false }.apply { begin() }.name to p.own } finally { p.close() }
        }
    }
}
