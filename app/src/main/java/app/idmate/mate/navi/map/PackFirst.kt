// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.map

import java.io.IOException
import java.util.Locale
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * The base map from the region packages on the device first, with the net too (Navi I-120, 01.01.2027: "ich lade dir die
 * Maps runter. Einmalig."): Mate Navi took every tile from the map server as long as there was a net, and on a weak
 * mobile line the tiles and the route answers shared it. Sits in front of MapLibre's downloads (NaviServer.install): a
 * tile of [server]'s address that a package has is answered from it, the others go on to the map server.
 *
 * A package's tile must not wait behind those that hang on the net: MapLibre asks up to 20 tiles at once, but only
 * [ON_THE_LINE] of them are on the line to the server at a time (as many as before), read to their end there.
 *
 * [server]: the map server's tile address with {z}, {x} and {y}; [tile]: the tile from a package, null when none has it;
 * [say]: a line for the log.
 */
internal class PackFirst(private val server: () -> String, private val tile: (z: Int, x: Int, y: Int) -> ByteArray?,
                         private val say: (String) -> Unit, private val now: () -> Long) : Interceptor {
    private val line = Semaphore(ON_THE_LINE, true)

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val at = tileAt(req.url.toString(), server())
        val own = at?.let { (z, x, y) -> runCatching { tile(z, x, y) }.getOrNull() }
        if (own != null) { count(fromServer = false, bytes = 0); return answer(req, own) }
        // Mate's own tile service on the device is not on the line
        if (req.url.host == "127.0.0.1") return chain.proceed(req)
        while (!line.tryAcquire(WAIT_MS, TimeUnit.MILLISECONDS)) if (chain.call().isCanceled()) throw IOException("Canceled")
        try {
            val r = chain.proceed(req)
            val body = r.body
            val type = body.contentType()
            val bytes = body.use { it.bytes() }
            if (at != null && r.isSuccessful) count(fromServer = true, bytes = bytes.size)
            return r.newBuilder().body(bytes.toResponseBody(type)).build()
        } finally { line.release() }
    }

    /** A package's tile as the answer; "not modified" when MapLibre already holds the very same one (it need not read it anew). */
    private fun answer(req: Request, tile: ByteArray): Response {
        val tag = "\"pack-%08x-%x\"".format(Locale.ROOT, CRC32().apply { update(tile) }.value, tile.size)
        val same = req.header("If-None-Match") == tag
        return Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(if (same) 304 else 200).message(if (same) "Not Modified" else "OK")
            .header("ETag", tag).body((if (same) ByteArray(0) else tile).toResponseBody(TILE)).build()
    }

    private var since = 0L
    private var packs = 0
    private var served = 0
    private var servedBytes = 0L

    /** Where the tiles came from, into the log every [SAY_MS] while the map asks for some. */
    @Synchronized private fun count(fromServer: Boolean, bytes: Int) {
        val t = now()
        if (since == 0L) since = t
        if (fromServer) { served++; servedBytes += bytes } else packs++
        if (t - since < SAY_MS) return
        say("map tiles: %d from the packages on the device, %d from the map server (%.1f MB unpacked) in %d min"
            .format(Locale.ROOT, packs, served, servedBytes / 1_048_576.0, (t - since) / 60_000))
        since = t; packs = 0; served = 0; servedBytes = 0
    }

    companion object {
        /** Downloads over the line at a time - OkHttp's own limit for one server, which the tiles had before. */
        const val ON_THE_LINE = 5
        private const val WAIT_MS = 200L
        const val SAY_MS = 10 * 60_000L
        private val TILE = "application/x-protobuf".toMediaType()

        /** Zoom, column and row of a tile's [url] at the address [template] ({z}, {x}, {y} one after the other); null for another url. */
        fun tileAt(url: String, template: String): Triple<Int, Int, Int>? {
            // as OkHttp writes an address (the host in small letters, no usual port), or the two would not match
            val before = template.substringBefore("{z}").toHttpUrlOrNull()?.toString() ?: return null
            if (!url.startsWith(before)) return null
            val n = url.removePrefix(before).substringBefore('?').removeSuffix(template.substringAfter("{y}").substringBefore('?')).split('/')
            if (n.size != 3) return null
            return Triple(n[0].toIntOrNull() ?: return null, n[1].toIntOrNull() ?: return null, n[2].toIntOrNull() ?: return null)
        }
    }
}
