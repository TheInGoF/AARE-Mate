// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Collections
import net.prototux.aare.DiagLog
import net.prototux.aare.host.projected.ProjectedHost
import net.prototux.aare.host.projected.ProjectedProtocol

/**
 * Text entry for a projected app (Google Maps' search field, O97): Maps asks its host for a keyboard (callback
 * tx 16, with the field's EditorInfo and its own IProxyInputConnection). Mate shows its own car keyboard instead
 * and hands the finished text to Maps as a search (geo:0,0?q=…), which opens Maps' result list.
 */
object ProjectedInput {
    /** The hint of the field waiting for text, or null while no keyboard is wanted. */
    var hint by mutableStateOf<String?>(null)
        private set
    var text by mutableStateOf("")

    fun request(fieldHint: String) { text = ""; hint = fieldHint }
    fun close() { hint = null }

    /** Callback: a text field was tapped (start input) / it is left again. */
    const val TX_START_INPUT = 16
    private const val TX_STOP_INPUT = 17
    /** Callback: a touch was dealt with (TouchEventCompleteData). */
    private const val TX_TOUCH_DONE = 32
    /** The callbacks nobody here knows, each told once to the log: one of them may be a way to ask for the keyboard. */
    private val unknown = Collections.synchronizedSet(HashSet<Int>())

    /**
     * A callback of the projected app, on Binder's thread. System I-202 (02.01.2027: "In Google Maps kann ich nicht nach
     * Hause fahren oder eine Adresse eingeben, weil die Tastatur nicht kommt"): every wish for the keyboard opens it, also
     * one whose field cannot be read, and is in the log - never what stands in the field. [data] keeps its position.
     */
    fun onCallback(code: Int, data: Parcel) {
        when (code) {
            TX_START_INPUT -> {
                val read = hintOf(data)
                DiagLog.add("maps: keyboard asked (hint read: ${if (read != null) "yes" else "no"})")
                main { request(read.orEmpty()) }
            }
            TX_STOP_INPUT -> { DiagLog.add("maps: keyboard closed by maps"); main { close() } }
            TX_TOUCH_DONE -> {}
            // above: Binder's own questions (its name, a ping)
            else -> if (code <= 0x00ffffff && unknown.add(code)) DiagLog.add("maps: callback $code not known (${data.dataSize()} bytes)")
        }
    }

    private fun main(what: () -> Unit) { Handler(Looper.getMainLooper()).post(what) }

    /**
     * The hint of the field in a [TX_START_INPUT]; null: not readable. Where the EditorInfo lies among the arguments is not
     * documented: it is looked for behind the words that say "an object follows", and taken only if it makes sense.
     */
    private fun hintOf(data: Parcel): String? {
        val pos = data.dataPosition()
        return runCatching {
            data.setDataPosition(0)
            data.enforceInterface(ProjectedProtocol.CALLBACK)
            val first = data.dataPosition()
            val fields = (first..minOf(first + 60, data.dataSize() - 4) step 4).mapNotNull { at -> runCatching {
                data.setDataPosition(at)
                if (data.readInt() == 1) EditorInfo.CREATOR.createFromParcel(data) else null
            }.getOrNull() }
            fields.firstNotNullOfOrNull { it.hintText?.toString() } ?: "".takeIf { fields.any { it.packageName?.contains('.') == true } }
        }.getOrNull().also { data.setDataPosition(pos) }
    }

    fun submit() {
        val q = text.trim()
        close()
        if (q.isNotEmpty()) ProjectedHost.deliver(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(q))))
    }
}
