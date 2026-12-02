// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.debug

import java.io.File
import org.json.JSONObject

/**
 * System L-128 (02.12.2026: "die Modelldaten downloadbar machen ... die Datenanalyse nachvollziehen ... damit schärfen
 * wir das Modell"): what the car's learned models see, kept with its circumstances - one record per driven stretch,
 * per warming of the battery, per charge, and the consumption model IDmate served. Before, a stretch left only "missed
 * by x % over y km" and a warming only its rate: nothing a miss could be traced back to.
 *
 * Small files of JSON lines in files/model/, newest last, each cut back to what it keeps. Written on a thread of its
 * own: [add] never waits and never throws - the guidance calls it. No positions, names or addresses belong in a record.
 */
object ModelBook {
    const val STRETCHES = "stretches"
    const val HEATINGS = "heatings"
    const val CHARGES = "charges"
    const val MODELS = "models"
    /** How many records of each kind are kept. */
    val KEEP = mapOf(STRETCHES to 300, HEATINGS to 300, CHARGES to 60, MODELS to 120)
    private const val TELEGRAM = "energy-model.json"

    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mate-modelbook").apply { isDaemon = true } }
    @Volatile private var dir: File? = null
    private val counted = HashMap<String, Int>()      // lines per file, on the writer's thread only
    private var lastModelKey: String? = null          // the lasting part of the model kept last, on the writer's thread only

    /** Where the files lie. Called by AareApp; records added before are dropped. */
    fun init(dir: File) { this.dir = dir }

    /** A moment as the records name it: UTC to the minute. */
    @JvmStatic
    fun utc(ms: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'", java.util.Locale.ROOT)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(ms))

    /** One record more in [store]. Returns at once; whatever goes wrong costs only this record. */
    fun add(store: String, line: JSONObject) {
        val text = runCatching { line.toString() }.getOrNull() ?: return
        runCatching { writer.execute { runCatching { append(store, text) } } }
    }

    private fun append(store: String, text: String) {
        val d = dir ?: return
        d.mkdirs()
        val f = File(d, "$store.jsonl")
        val keep = KEEP[store] ?: 100
        var n = counted[store] ?: runCatching { f.useLines { it.count() } }.getOrDefault(0)
        f.appendText(text.replace('\n', ' ') + "\n")
        n++
        if (n > keep * 5 / 4) {
            val kept = f.readLines().filter { it.isNotBlank() }.takeLast(keep)
            val tmp = File(d, "$store.jsonl.tmp")
            tmp.writeText(kept.joinToString("\n", postfix = "\n"))
            if (tmp.renameTo(f)) n = kept.size
        }
        counted[store] = n
    }

    /**
     * The consumption model as IDmate served it (the answer of /energy-model): the newest kept whole with its time -
     * Mate held it in memory only, an hour at most - and a line in [MODELS] whenever what lasts of it changed (the
     * capacity, the start energy, the rain extras, the trips it rests on; the curve itself moves with the outside
     * temperature of the moment and would fill the file within hours).
     */
    @JvmStatic
    fun telegram(raw: String) {
        val now = System.currentTimeMillis()
        runCatching { writer.execute { runCatching {
            val d = dir ?: return@runCatching
            val whole = JSONObject(raw)
            if (whole.optString("type") != "energy_model") return@runCatching
            val data = whole.optJSONObject("data") ?: return@runCatching
            d.mkdirs()
            val tmp = File(d, "$TELEGRAM.tmp")
            tmp.writeText(JSONObject().put("received_utc", utc(now)).put("received_ms", now).put("data", data).toString())
            tmp.renameTo(File(d, TELEGRAM))
            val key = listOf("capacity", "start", "rain", "basis").joinToString("|") { data.opt(it)?.toString() ?: "" }
            if (lastModelKey == null) lastModelKey = read(MODELS).lastOrNull()?.optString("key")
            if (key != lastModelKey) {
                lastModelKey = key
                append(MODELS, JSONObject().put("at_utc", utc(now)).put("key", key).put("data", data).toString())
            }
        } } }
    }

    /** The newest model IDmate served, with when it came ({received_utc, received_ms, data}); null when none was kept. */
    fun telegramKept(): JSONObject? = runCatching { File(dir ?: return null, TELEGRAM).takeIf { it.isFile }?.let { JSONObject(it.readText()) } }.getOrNull()

    /** The records of [store], oldest first; a line that does not read costs only itself. */
    fun read(store: String): List<JSONObject> {
        val f = File(dir ?: return emptyList(), "$store.jsonl")
        if (!f.isFile) return emptyList()
        return runCatching { f.readLines().mapNotNull { l -> if (l.isBlank()) null else runCatching { JSONObject(l) }.getOrNull() } }
            .getOrDefault(emptyList()).takeLast(KEEP[store] ?: 100)
    }

    /** How many records of each kind there are. */
    fun counts(): Map<String, Int> = KEEP.keys.associateWith { read(it).size }

    /** Waits until all that was added is written (tests, and before the export reads). */
    fun flush() { runCatching { writer.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS) } }
}
