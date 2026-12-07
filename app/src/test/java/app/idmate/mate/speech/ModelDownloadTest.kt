// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.speech

import android.content.Context
import app.idmate.mate.core.Storage
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/**
 * I-187: the speech packages from a local server - a download broken off leaves no half folder of pronunciation rules
 * (it counted as there and the voice did not start), no partial file, and lack of space is said with the MB to free.
 */
@RunWith(RobolectricTestRunner::class)
class ModelDownloadTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val eva = Voices.byId("piper-eva")!!
    private val kerstin = Voices.byId("piper-kerstin")!!
    private val rules = listOf("phontab", "phonindex", "phondata", "intonations", "de_dict", "lang/gmw/de")
    private val thorsten = "csukuangfj/vits-piper-de_DE-thorsten-medium"

    /** Paths answered with an error, and paths whose body breaks off halfway. */
    private val failing = mutableSetOf<String>()
    private val cut = mutableSetOf<String>()
    private lateinit var server: HttpServer

    @Before fun up() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newFixedThreadPool(6)
            createContext("/") { ex ->
                val path = ex.requestURI.path
                val body: ByteArray? = when {
                    path.startsWith("/api/models/") -> listing(path.removePrefix("/api/models/").removeSuffix("/tree/main")).toByteArray()
                    "/resolve/main/" in path -> ByteArray(4096) { 7 }.takeIf { path.substringAfter("/resolve/main/") !in failing }
                    else -> null
                }
                val file = path.substringAfter("/resolve/main/", "")
                if (file.startsWith("espeak-ng-data/")) Thread.sleep(15)   // two loads at once overlap
                when {
                    body == null -> { ex.sendResponseHeaders(500, -1); ex.close() }
                    file in cut -> { ex.sendResponseHeaders(200, body.size.toLong()); runCatching { ex.responseBody.write(body, 0, 100); ex.close() } }
                    else -> { ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) } }
                }
            }
            start()
        }
        ModelDownload.host = "http://127.0.0.1:${server.address.port}"
        ModelDownload.progress.clear(); ModelDownload.short.clear()
        Storage.dir(ctx, Storage.SPEECH).deleteRecursively()
    }

    @After fun down() {
        server.stop(0)
        ModelDownload.host = "https://huggingface.co"
        ModelDownload.free = { it.usableSpace }
    }

    private fun listing(repo: String): String {
        val files = when (repo) {
            thorsten -> rules.map { "espeak-ng-data/$it" } + listOf("de_DE-thorsten-medium.onnx", "tokens.txt", "README.md")
            "csukuangfj/sherpa-onnx-whisper-base" -> listOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt", "base-encoder.onnx")
            else -> Voices.ALL.first { it.repo == repo }.let { listOf(it.model, "tokens.txt", "MODEL_CARD") }
        }
        return files.joinToString(",", "[", "]") { """{"type":"file","path":"$it","size":4096}""" }
    }

    private fun await(key: String): Float {
        val until = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < until) {
            val p = ModelDownload.progress[key]
            if (p == 1f || p == -1f) return p
            Thread.sleep(20)
        }
        error("$key still loading")
    }

    private fun parts(): List<File> = Storage.dir(ctx, Storage.SPEECH).walk().filter { it.name.endsWith(".part") }.toList()

    @Test fun aBrokenRulesDownloadLeavesNoHalfFolder() {
        failing += "espeak-ng-data/phondata"
        ModelDownload.startKokoro(ctx, eva)
        assertEquals(-1f, await(eva.id))
        assertFalse("before: the half folder counted as there", Voices.available(ctx, eva))
        assertFalse(Voices.espeakShared(ctx).exists())
        assertEquals(emptyList<File>(), parts())
        // the next attempt loads the rules again (before: skipped, as the folder was there)
        failing.clear()
        ModelDownload.startKokoro(ctx, eva)
        assertEquals(1f, await(eva.id))
        assertTrue(Voices.available(ctx, eva))
        assertTrue(File(Voices.espeak(ctx), "lang/gmw/de").isFile)
        assertEquals(emptyList<File>(), parts())
    }

    @Test fun aHalfFolderFromBeforeDoesNotCount() {
        val d = Voices.dir(ctx, eva).apply { mkdirs() }
        File(d, eva.model).writeText("m"); File(d, eva.tokens).writeText("t")
        File(Voices.espeakShared(ctx), "lang/gmw").mkdirs()
        val old = File(LocalTts.dir(ctx), "espeak-ng-data/lang").apply { mkdirs() }
        assertFalse(Voices.available(ctx, eva))
        ModelDownload.startKokoro(ctx, eva)
        assertEquals(1f, await(eva.id))
        assertTrue(Voices.available(ctx, eva))
        assertFalse("the broken folder in Thorsten's place goes", old.parentFile!!.exists())
    }

    @Test fun aBrokenFileLeavesNoPart() {
        cut += eva.model
        ModelDownload.startKokoro(ctx, eva)
        assertEquals(-1f, await(eva.id))
        assertEquals(emptyList<File>(), parts())
        assertFalse(File(Voices.dir(ctx, eva), eva.model).exists())
    }

    @Test fun noRoomSaysHowMuch() {
        ModelDownload.free = { 5L * 1024 * 1024 }
        ModelDownload.start(ctx, "base")
        assertEquals(-1f, await("base"))
        assertEquals(16L, ModelDownload.short["base"])           // 3 small files + 20 MB to spare - 5 MB free
        assertTrue(ModelDownload.failure(ctx, "base").contains("16"))
        assertFalse(LocalAsr.dir(ctx, "base").walk().any { it.isFile })
        // with room: the three files, no more (the full-precision encoder is not loaded)
        ModelDownload.free = { Long.MAX_VALUE / 2 }
        ModelDownload.start(ctx, "base")
        assertEquals(1f, await("base"))
        assertEquals(null, ModelDownload.short["base"])
        assertEquals(setOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt"),
            LocalAsr.dir(ctx, "base").list()!!.toSet())
    }

    @Test fun twoVoicesAtOnceShareTheRules() {
        ModelDownload.startKokoro(ctx, eva)
        ModelDownload.startKokoro(ctx, kerstin)
        assertEquals(1f, await(eva.id))
        assertEquals(1f, await(kerstin.id))
        assertTrue(Voices.available(ctx, eva))
        assertTrue(Voices.available(ctx, kerstin))
        assertEquals(emptyList<File>(), parts())
    }

    @Test fun thorstenGetsHisFilesAndTheRules() {
        ModelDownload.startVoice(ctx)
        assertEquals(1f, await(ModelDownload.VOICE))
        assertTrue(Voices.available(ctx, Voices.byId("piper")!!))
        assertFalse("README is not loaded", File(LocalTts.dir(ctx), "README.md").exists())
    }
}
