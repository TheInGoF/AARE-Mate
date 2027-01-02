// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link.send

import android.content.Context
import app.idmate.mate.core.TokenVault
import org.json.JSONObject

/** Where Mate sends to: IDmate's MQTT over TLS with an account of Mate's own (QR code from IDmate, docs/mate-zweite-quelle.md there). */
internal class SendConfig(val host: String, val port: Int, val user: String, val password: String, val key: ByteArray,
                          /** SHA-256 of the CA the server's certificate must come from; null = the CAs Android trusts. */
                          val caPin: ByteArray?) {
    enum class Bad { NOT_OURS, VERSION, ADDRESS, ACCOUNT, KEY }

    fun save(c: Context) {
        prefs(c).edit().putString("host", host).putInt("port", port).putString("user", user).putString("ca", caPin?.hex()).putBoolean("on", true).apply()
        TokenVault(c, PASS).write(password)
        TokenVault(c, KEY).write(key.hex())
    }

    companion object {
        /** Not part of Mate's transfer file: two tablets with one account would push each other off the server. */
        const val PREFS = "idmate_send"
        private const val PASS = "idmate_send_pass"
        private const val KEY = "idmate_send_key"
        private const val QUEUE_KEY = "idmate_send_queue"

        private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** The QR code's text; [bad] is told why it is refused. Never logged, never shown: it holds the secrets. */
        fun parse(text: String, bad: (Bad) -> Unit = {}): SendConfig? {
            val o = runCatching { JSONObject(text.trim()) }.getOrNull()
            if (o == null || o.optString("t") != "idmate-send") { bad(Bad.NOT_OURS); return null }
            if (o.optInt("v") != 1) { bad(Bad.VERSION); return null }
            val host = o.optString("host").trim(); val port = o.optInt("port")
            if (!host.matches(Regex("[A-Za-z0-9.:-]{1,253}")) || port !in 1..65535) { bad(Bad.ADDRESS); return null }
            val user = o.optString("user"); val pass = o.optString("pass")
            if (!user.matches(Regex("[A-Za-z0-9._-]{1,64}")) || pass.isEmpty()) { bad(Bad.ACCOUNT); return null }
            val key = o.optString("key").unhex()
            val pin = o.optString("ca").takeIf { it.isNotEmpty() }
            if (key == null || key.size != 32 || key.all { it == 0.toByte() } || (pin != null && pin.unhex()?.size != 32)) { bad(Bad.KEY); return null }
            return SendConfig(host, port, user, pass, key, pin?.unhex())
        }

        fun load(c: Context): SendConfig? {
            val p = prefs(c)
            val host = p.getString("host", null) ?: return null
            val pass = TokenVault(c, PASS).read()
            val key = TokenVault(c, KEY).read().unhex()
            if (pass.isEmpty() || key?.size != 32) return null
            return SendConfig(host, p.getInt("port", 0), p.getString("user", "").orEmpty(), pass, key, p.getString("ca", null)?.unhex())
        }

        /** Set up and switched on, without touching the secrets (asked with every value of the car). */
        @JvmStatic fun on(c: Context): Boolean = prefs(c).run { getBoolean("on", false) && contains("host") }
        fun setOn(c: Context, on: Boolean) = prefs(c).edit().putBoolean("on", on).apply()

        fun forget(c: Context) {
            prefs(c).edit().remove("host").remove("port").remove("user").remove("ca").remove("on").apply()
            TokenVault(c, PASS).write(""); TokenVault(c, KEY).write("")
        }

        /** The values sent besides the required ones, chosen on the page "Telemetry". */
        fun optional(c: Context): Set<SendValue> {
            val chosen = prefs(c).getStringSet("optional", emptySet()).orEmpty()
            return SendValue.entries.filterTo(mutableSetOf()) { !it.required && it.name in chosen }
        }
        fun optional(c: Context, values: Set<SendValue>) =
            prefs(c).edit().putStringSet("optional", values.mapTo(mutableSetOf()) { it.name }).apply()

        /** The key the waiting rows are sealed with; made once. */
        fun queueKey(c: Context): ByteArray {
            val v = TokenVault(c, QUEUE_KEY)
            v.read().unhex()?.takeIf { it.size == 32 }?.let { return it }
            return ByteArray(32).also { java.security.SecureRandom().nextBytes(it); v.write(it.hex()) }
        }

        /** Dashboard kilometres minus the bus's, learned while both were there: turns the car's own into the bus's. */
        fun odoGap(c: Context): Double? = prefs(c).run { if (contains("odo_gap")) getFloat("odo_gap", 0f).toDouble() else null }
        fun odoGap(c: Context, km: Double) = prefs(c).edit().putFloat("odo_gap", km.toFloat()).apply()
    }
}
