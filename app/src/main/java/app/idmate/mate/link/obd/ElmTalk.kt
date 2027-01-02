// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.obd

import app.idmate.mate.link.send.unhex
import java.io.IOException

/** The line to an ELM module: text out, text in. Closing it from another thread ends a wait at once. */
internal interface ElmPort {
    /** Mate's own stick, seen by the service for its live data. */
    val own: Boolean
    fun write(text: String)
    /** What came, up to the prompt ">" (without it); null when it did not come within [ms]. */
    fun answer(ms: Long): String?
    fun close()
}

/** Not to be asked now: no Android Auto, or the stick tells the values already. */
internal class NotNow : IOException("not now")
/** What answers is no ELM module. */
internal class NoElm(what: String) : IOException(what)

/**
 * Speaks to an ELM327 (System L-163). Such a module only translates: whether the car may be asked is decided here,
 * right before every line that goes out to the car ([mayAsk]) - the lines that only set the module up (AT...) stay in it.
 */
internal class ElmTalk(private val port: ElmPort, private val mayAsk: () -> Boolean) {
    private var ecu: Ecu? = null
    var name = ""
        private set

    /** The module set up; nothing goes to the car. */
    fun begin() {
        port.write("\r")                                // ends a line half written before; its answer does not matter
        port.answer(500)
        val hello = at("Z", 3_000) + " " + at("E0") + " " + at("I")
        name = Regex("(ELM|STN|OBD)[A-Za-z0-9]* ?v?[0-9.]*", RegexOption.IGNORE_CASE).find(hello)?.value?.trim()
            ?: throw NoElm("no ELM: ${hello.filter { it in ' '..'~' }.trim().take(40)}")
        for (c in listOf("L0", "S0", "H0", "CAF1")) if (!ok(at(c))) throw NoElm("AT$c not understood")
        for (c in listOf("M0", "AT1", "ST64")) at(c)    // nice to have: nothing kept in its memory, 400 ms for an answer
    }

    private fun ok(s: String) = "OK" in s
    private fun at(c: String, ms: Long = 2_000): String {
        port.write("AT$c\r")
        return port.answer(ms) ?: throw IOException("no answer to AT$c")
    }

    /** False when the module cannot speak to this control unit. */
    private fun to(e: Ecu): Boolean {
        if (ecu == e) return true
        ecu = null
        val protocol = if (e.long) "7" else "6"         // CAN 500 kbit/s, 29 or 11 bit; fixed, so the module never searches
        if (!ok(at("TP$protocol")) && !ok(at("SP$protocol"))) return false
        if (e.long && !ok(at("CP" + e.ask.take(2)))) return false
        if (!ok(at("SH" + e.ask.takeLast(if (e.long) 6 else 3))) || !ok(at("CRA" + e.answer))) return false
        // long answers: the "go on" must go to the same address. A module without it still reads the short ones
        if (ok(at("FCSH" + e.ask)) && ok(at("FCSD300000"))) at("FCSM1")
        ecu = e
        return true
    }

    /** The bytes the car answers to [q], null when it does not. */
    fun read(q: ObdQuery): ByteArray? {
        if (!mayAsk()) throw NotNow()
        if (!to(q.ecu)) return null
        if (!mayAsk()) throw NotNow()
        port.write(q.command + "\r")
        return parse(port.answer(3_000) ?: throw IOException("no answer to ${q.command}"), q.did)
    }

    companion object {
        /** The data in an ELM's answer for [did] (after 62 and the number): one line, or "00F", "0:…", "1:…"; null for anything else. */
        fun parse(text: String, did: Int): ByteArray? {
            val head = "62%04X".format(java.util.Locale.ROOT, did)
            val lines = text.split('\r', '\n').map { it.replace(" ", "").replace("\u0000", "").uppercase() }.filter { it.isNotEmpty() }
            lines.firstOrNull { it.startsWith(head) && it.length % 2 == 0 }?.let { return it.drop(6).unhex() }
            val first = lines.indexOfFirst { it.startsWith("0:$head") }
            if (first < 1) return null
            val length = lines[first - 1].takeIf { it.length == 3 }?.toIntOrNull(16) ?: return null
            val hex = StringBuilder()
            for ((i, l) in lines.drop(first).withIndex()) {
                if (hex.length >= length * 2) break
                if (!l.startsWith("%X:".format(java.util.Locale.ROOT, i % 16))) return null     // a part is missing
                hex.append(l.substring(2))
            }
            return if (length < 3 || hex.length < length * 2) null else hex.substring(6, length * 2).unhex()
        }
    }
}
