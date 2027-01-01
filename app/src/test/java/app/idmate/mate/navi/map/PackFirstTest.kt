// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The base map's tiles from the packages on the device first, the map server for the rest (Navi I-120). */
class PackFirstTest {
    private val address = "https://karten.example/kacheln/{z}/{x}/{y}.mvt"
    private val packed = byteArrayOf(1, 2, 3)
    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val said = mutableListOf<String>()
    private var clock = 1_000L

    /** The net's end: answers without a net, and counts what was asked. */
    private fun client(net: () -> Unit = {}): OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 20 })
        .addInterceptor(PackFirst({ address }, { z, x, _ -> packed.takeIf { z == 10 && x < 100 } }, { said += it }, { clock }))
        .addInterceptor(Interceptor { c ->
            asked += c.request().url.encodedPath; net()
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").header("ETag", "\"server\"").body(byteArrayOf(9).toResponseBody()).build()
        }).build()

    private fun OkHttpClient.get(url: String, tag: String? = null) =
        newCall(Request.Builder().url(url).apply { tag?.let { header("If-None-Match", it) } }.build()).execute()

    @Test fun aTileOfAPackageIsNotAskedOfTheServer() {
        client().get("https://karten.example/kacheln/10/50/7.mvt").use { assertEquals(200, it.code); assertArrayEquals(packed, it.body.bytes()) }
        assertTrue(asked.isEmpty())
    }

    @Test fun whatNoPackageHasComesFromTheServer() {
        client().get("https://karten.example/kacheln/10/500/7.mvt").use {
            assertEquals("\"server\"", it.header("ETag")); assertArrayEquals(byteArrayOf(9), it.body.bytes()) }
        // traffic tiles go past the packages, whatever their numbers
        client().get("https://karten.example/verkehr/traffic/map/4/tile/flow/relative/10/50/7.pbf").close()
        assertEquals(listOf("/kacheln/10/500/7.mvt", "/verkehr/traffic/map/4/tile/flow/relative/10/50/7.pbf"), asked)
    }

    /** MapLibre keeps tiles and asks with their mark: the same tile is not read anew, one kept from the server is replaced. */
    @Test fun theSameTileIsNotSentAgain() {
        val c = client(); val url = "https://karten.example/kacheln/10/50/7.mvt"
        val tag = c.get(url).use { it.header("ETag") }
        c.get(url, tag).use { assertEquals(304, it.code); assertEquals(0, it.body.bytes().size) }
        c.get(url, "\"server\"").use { assertEquals(200, it.code) }
    }

    /** Tiles hanging on a weak net: five at a time on the line, and a package's tile comes at once all the same. */
    @Test fun hangingTilesDoNotHoldUpThePackages() {
        val open = CountDownLatch(1); val now = AtomicInteger(); val most = AtomicInteger(); val done = CountDownLatch(12)
        val c = client { most.accumulateAndGet(now.incrementAndGet(), ::maxOf); open.await(10, TimeUnit.SECONDS); now.decrementAndGet() }
        val back = object : Callback {
            override fun onFailure(call: Call, e: java.io.IOException) { done.countDown() }
            override fun onResponse(call: Call, response: Response) { response.close(); done.countDown() }
        }
        val calls = (0 until 12).map { c.newCall(Request.Builder().url("https://karten.example/kacheln/10/${500 + it}/7.mvt").build()) }
        calls.forEach { it.enqueue(back) }
        while (asked.size < PackFirst.ON_THE_LINE) Thread.sleep(5)
        val pack = CountDownLatch(1)
        c.newCall(Request.Builder().url("https://karten.example/kacheln/10/50/7.mvt").build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: java.io.IOException) {}
            override fun onResponse(call: Call, response: Response) { response.close(); pack.countDown() }
        })
        assertTrue("the package's tile waited", pack.await(3, TimeUnit.SECONDS))
        assertEquals(PackFirst.ON_THE_LINE, asked.size)
        // one the map no longer needs gives up its place in the line
        val waiting = calls.first { call -> call.request().url.encodedPath !in asked }.also { it.cancel() }
        open.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(PackFirst.ON_THE_LINE, most.get())
        assertTrue(waiting.request().url.encodedPath !in asked || asked.size == 12)
    }

    @Test fun theLogSaysWhereTheTilesCameFrom() {
        val c = client()
        repeat(3) { c.get("https://karten.example/kacheln/10/5$it/7.mvt").close() }
        assertTrue(said.isEmpty())
        clock += PackFirst.SAY_MS
        c.get("https://karten.example/kacheln/10/500/7.mvt").close()
        assertEquals(listOf("map tiles: 3 from the packages on the device, 1 from the map server (0.0 MB unpacked) in 10 min"), said)
    }

    @Test fun theNumbersOfATile() {
        assertEquals(Triple(10, 5, 7), PackFirst.tileAt("https://karten.example/kacheln/10/5/7.mvt", address))
        // as OkHttp writes the address: small letters, without the usual port
        assertEquals(Triple(10, 5, 7), PackFirst.tileAt("https://karten.example/kacheln/10/5/7.mvt", "https://Karten.Example:443/kacheln/{z}/{x}/{y}.mvt"))
        assertNull(PackFirst.tileAt("https://andere.example/kacheln/10/5/7.mvt", address))
        assertNull(PackFirst.tileAt("https://karten.example/kacheln/10/5.mvt", address))
        assertNull(PackFirst.tileAt("https://karten.example/kacheln/a/5/7.mvt", address))
        assertNull(PackFirst.tileAt("https://karten.example/kacheln/10/5/7.mvt", "{z}/{x}/{y}"))
    }
}
