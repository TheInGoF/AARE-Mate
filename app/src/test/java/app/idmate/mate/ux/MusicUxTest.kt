// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import app.idmate.mate.music.MusicRecent
import net.prototux.aare.media.keptTab
import net.prototux.aare.ui.car.CarScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * System L-147 V3: the playlists and albums of Mate Musik heard last, above the audio tile (a swipe up) - one tap plays
 * one again, three taps instead of six - and "Durchsuchen" opening the tab used last.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class MusicUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context
    /** What Mate Musik was asked to play ("sh:<key>" a playlist mixed, "at:<key>:0" an album from its start). */
    private val played = ArrayList<String>()

    @Before fun reset() {
        context = uxReset()
        MusicRecent.player = { id -> played += id; true }
        // heard last: the album, before it the playlist
        MusicRecent.played(context, "pl:7", "Roadtrip")
        MusicRecent.played(context, "al:12", "Blue Train")
    }

    /** A18: a playlist heard last plays mixed; the screen stays where it is, the switcher folds away. */
    @Test fun a18PlaylistHeardLastInThreeTaps() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.swipeUp("Audio")
        rule.onNode(hasText("Blue Train")).assertIsDisplayed()
        t.tap("Roadtrip")
        assertEquals(listOf("sh:7"), played)
        assertEquals(CarScreen.App(Sample.MATE_NAVI), car.state.screen)
        car.lacks("Audio")
        assertEquals("heard last now", "Roadtrip", MusicRecent.lists(context).value.first().title)
        t.done("A18")
    }

    /** A19: an album heard last plays from its start. */
    @Test fun a19AlbumHeardLastInThreeTaps() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.swipeUp("Audio")
        t.tap("Blue Train")
        assertEquals(listOf("at:12:0"), played)
        t.done("A19")
    }

    /** Mate Musik not running yet: it is opened, and the list plays as soon as it is there. */
    @Test fun aListOpensMateMusikWhenItDoesNotRunYet() {
        var running = false
        MusicRecent.player = { id -> played += id; running }
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.swipeUp("Audio")
        t.tap("Roadtrip")
        car.shows(shownApp("Mate Musik"))
        running = true
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        assertEquals(listOf("sh:7", "sh:7"), played)
    }

    /** Four lists at most above the tile, the oldest of the five kept left out. */
    @Test fun fourListsAtMost() {
        listOf("pl:1" to "Eins", "pl:2" to "Zwei", "pl:3" to "Drei").forEach { (id, title) -> MusicRecent.played(context, id, title) }
        rule.showCar()
        val t = Taps(rule)
        t.bereiche()
        t.swipeUp("Audio")
        listOf("Drei", "Zwei", "Eins", "Blue Train").forEach { rule.onNode(hasText(it)).assertExists() }
        assertEquals(0, rule.onAllNodes(hasText("Roadtrip")).fetchSemanticsNodes().size)
    }

    /** The lists kept: newest first, each once, five at most; a title or a part of a list counts for the list. */
    @Test fun theListsKept() {
        assertEquals(listOf("al:12", "pl:7"), MusicRecent.lists(context).value.map { it.id })
        MusicRecent.played(context, "pl:7", "Roadtrip")
        assertEquals(listOf("pl:7", "al:12"), MusicRecent.lists(context).value.map { it.id })
        (1..6).forEach { MusicRecent.played(context, "pl:x$it", "Liste $it") }
        assertEquals(MusicRecent.KEPT, MusicRecent.lists(context).value.size)
        assertEquals("Liste 6", MusicRecent.lists(context).value.first().title)
        // not a list: nothing kept
        MusicRecent.played(context, "ar:5", "Künstler")
        MusicRecent.played(context, "pl:9", " ")
        assertEquals("Liste 6", MusicRecent.lists(context).value.first().title)
    }

    @Test fun aListOfAnyIdOfMateMusik() {
        assertEquals("pl:7", MusicRecent.listIdOf("sh:7"))
        assertEquals("pl:7", MusicRecent.listIdOf("tr:7:3"))
        assertEquals("pl:7", MusicRecent.listIdOf("pl:7"))
        assertEquals("al:12", MusicRecent.listIdOf("at:12:4"))
        assertEquals("al:12", MusicRecent.listIdOf("al:12"))
        assertNull(MusicRecent.listIdOf("ar:5"))
        assertNull(MusicRecent.listIdOf("search:abc"))
        assertNull(MusicRecent.listIdOf("pl:"))
        assertEquals("sh:7", MusicRecent.Item("pl:7", "Roadtrip").playId)
        assertEquals("at:12:0", MusicRecent.Item("al:12", "Blue Train").playId)
    }

    /** V3: "Durchsuchen" opens the tab used last - found among the tabs by its id, none when it is gone. */
    @Test fun browseKeepsTheTab() {
        val tabs = listOf("foryou", "playlists", "artists", "albums")
        assertEquals(3, keptTab(tabs, "albums"))
        assertNull(keptTab(tabs, "genres"))
        assertNull(keptTab(tabs, null))
    }
}
