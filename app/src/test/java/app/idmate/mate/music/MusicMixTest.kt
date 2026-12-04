// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.music

import android.content.Context
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * System L-133 (04.12.2026: "Jetzt habe ich aber trotzdem noch das Gefühl, dass ich Lieder doppelt höre, und zwar immer
 * wieder, wenn ich diese Playlist neu starte ... die am häufigst wiedergegebenen Lieder nicht ganz so oft untermischen ...
 * immer wieder die gleichen Bands und Titel"): a list of 420 songs by 60 bands over many short trips, each a new mix.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class MusicMixTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val songs = (1..420).map { MusicMix.Song("s$it", "band${it % 60}") }
    private val day = 86_400_000L

    @Before fun clean() {
        for (n in listOf("music_mix", "music_shuffle", "music_stats")) ctx.getSharedPreferences(n, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun mix(seed: Long, list: List<MusicMix.Song> = songs, scope: String = "l:pl1") =
        MusicMix.order(ctx, scope, list, { it.key }, { it.artist }, Random(seed))

    /** Trips of eight songs (half an hour), each a new mix as at every start of the car; the heard ones and each mix's opening. */
    private fun trips(n: Int): Pair<List<String>, List<List<String>>> {
        val heard = ArrayList<String>()
        val openings = ArrayList<List<String>>()
        repeat(n) { trip ->
            val q = mix(trip.toLong())
            assertEquals("the mix holds the whole list", songs.size, q.size)
            openings += q.take(8).map { it.key }
            q.take(8).forEach { MusicMix.heard(ctx, "l:pl1", it.key); heard += it.key }
        }
        return heard to openings
    }

    @Test fun nothingAgainSoonAndAllComeRound() {
        val (heard, _) = trips(110)                          // 880 songs, twice the list's length
        for (i in heard.indices) assertTrue("s ${heard[i]} again within 42", heard[i] !in heard.subList(max(0, i - 42), i))
        // no hard round, but still (nearly) every song within twice the list's length, none far more often than the others
        assertTrue("heard ${heard.toSet().size} of 420", heard.toSet().size >= 400)
        assertTrue(heard.groupingBy { it }.eachCount().values.max() <= 5)
    }

    @Test fun aMixOpensWithOtherSongsThanTheOneBefore() {
        // also when nothing of it was heard: two mixes of the same state are two different draws
        val a = mix(1).take(20).map { it.key }
        val b = mix(2).take(20).map { it.key }
        assertTrue(a.intersect(b.toSet()).size <= 4)
    }

    @Test fun theSongATripEndedInDoesNotOpenTheNext() {
        val q = mix(7)
        MusicMix.heard(ctx, "l:pl1", q[0].key)                        // half a minute in, the car is switched off
        MusicMix.heard(ctx, "l:pl1", q[0].key)                        // told again at the change of title: counted once
        assertEquals(q[0].key, mix(8).last().key)
        assertEquals(1L, ctx.getSharedPreferences("music_mix", Context.MODE_PRIVATE).getLong("seq:l:pl1", 0))
    }

    /** System L-134: two band lists heard, then the favourites - the bands' songs are not pushed back in them. */
    @Test fun whatWasHeardElsewhereDoesNotCountHere() {
        val band = songs.filter { it.artist == "band7" || it.artist == "band8" }.map { it.key }    // 14 songs
        repeat(3) { band.forEach { k -> MusicMix.heard(ctx, "l:band", k) } }                       // each three times, in another list
        (1..10).forEach { MusicMix.heard(ctx, null, "x$it") }                                      // then ten other songs, asked for
        var early = 0
        repeat(200) { seed -> early += mix(seed.toLong(), scope = "ss:favorites").take(42).count { it.key in band } }
        // drawn evenly, 1.4 of each 42 are the bands' songs (280 of 200 mixes)
        assertTrue("early $early", early in 230..330)
        // in the band list itself they count
        assertEquals(band.toSet(), mix(1, scope = "l:band").takeLast(14).map { it.key }.toSet())
    }

    @Test fun whatWasHeardJustNowAnywhereWaits() {
        MusicMix.heard(ctx, null, "s5")
        MusicMix.heard(ctx, "l:other", "s9")
        assertEquals(listOf("s5", "s9"), mix(4).takeLast(2).map { it.key })
    }

    @Test fun oftenPlayedLatelyComesRarer() {
        // all heard long ago; s1..s40 ten times lately, the others once
        val past = songs.associate { it.key to MusicMix.Past(0, if (it.key.substring(1).toInt() <= 40) 10.0 else 1.0, 0) }
        var hot = 0
        repeat(200) { seed ->
            hot += MusicMix.order(songs, past, 5000, 0, { 0.0 }, Random(seed.toLong())).take(42).count { it.substring(1).toInt() <= 40 }
        }
        // drawn evenly, 4 of each 42 would be of the 40; now clearly fewer, but not none
        assertTrue("hot $hot", hot in 100..500)
    }

    @Test fun whatWasPlayedOftenCoolsDown() {
        val p = MusicMix.Past(1, 8.0, 0)
        assertEquals(4.0, p.heatAt(30 * day), 0.01)
        assertEquals(1.0, p.heatAt(90 * day), 0.01)
    }

    @Test fun oftenSkippedComesRarer() {
        var skipped = 0
        repeat(200) { seed ->
            skipped += MusicMix.order(songs, emptyMap(), 0, 0, { if (it.substring(1).toInt() <= 40) 0.75 else 0.0 }, Random(seed.toLong()))
                .take(42).count { it.substring(1).toInt() <= 40 }
        }
        assertTrue("skipped $skipped", skipped in 100..500)
    }

    @Test fun oneBandsSongsAreApart() {
        // a list where one band has a tenth of the songs
        val list = (1..400).map { MusicMix.Song("s$it", if (it % 10 == 0) "Big" else "band${it % 37}") }
        val q = MusicMix.order(list, emptyMap(), 0, 0, { 0.0 }, Random(5)).map { k -> list.first { it.key == k } }
        for (i in 0 until 250) {
            val a = q[i].artist
            assertTrue("$a twice within six at $i", (1..6).none { q[i + it].artist == a })
        }
    }

    @Test fun theRoundsOfBeforeStartTheHistory() {
        val old = ctx.getSharedPreferences("music_shuffle", Context.MODE_PRIVATE)
        old.edit().putString("h:pl1", """["s1","s2","s3","s4"]""").putString("recent", """["s4","s3"]""").putString("b:pl1", """["s5"]""").commit()
        val q = mix(3).map { it.key }
        assertEquals(listOf("s1", "s2", "s3", "s4"), q.takeLast(4))
        assertTrue(mix(3, scope = "l:pl2").takeLast(4).map { it.key } != q.takeLast(4))
        assertTrue(old.all.isEmpty())
    }

    @Test fun shortListsAndSongsWithoutKey() {
        assertEquals(emptyList<String>(), MusicMix.order(emptyList(), emptyMap(), 0, 0, { 0.0 }, Random(1)))
        val two = listOf(MusicMix.Song("a", "x"), MusicMix.Song("b", "x"))
        assertEquals(setOf("a", "b"), MusicMix.order(two, mapOf("a" to MusicMix.Past(9, 1.0, 0)), 9, 0, { 0.0 }, Random(1)).toSet())
        val items = listOf("a", "?", "b", "a")
        val out = MusicMix.order(ctx, "q", items, { if (it == "?") null else it }, { null }, Random(1))
        assertEquals(setOf("a", "b"), out.take(2).toSet())
        assertEquals(listOf("?", "a"), out.drop(2))
    }

    private fun max(a: Int, b: Int) = if (a > b) a else b
}
