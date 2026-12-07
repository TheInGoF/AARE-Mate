// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import app.idmate.mate.shell.MateViews
import app.idmate.mate.shell.ViewWords
import app.idmate.mate.shell.currentView
import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * System L-147 V6: saved views - called in the car, and what shows now saved there under a name made from it
 * ("Navi + Spotify") instead of the tablet's form of seven steps. System L-151/L-152: no tile "Ansichten" any more - the
 * views fold out of the bookmark above the first tile, three taps each.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class ViewsUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context

    @Before fun reset() { context = uxReset() }

    /** A23: a view saved on the tablet, called in the car: the split it names comes. */
    @Test fun a23SavedView() {
        MateViews(context).apply {
            save(MateViews.View("Pendeln", MateViews.START_SPLIT, context.packageName, Sample.SPOTIFY_PACKAGE, true, 2f / 3))
            activate(null)
        }
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Ansichten")
        t.tap("Pendeln")
        rule.onAllNodesWithTag("split-bar").assertCountEquals(1)
        car.shows(shownMap("Mate Navi"))
        car.shows(shownApp("Spotify"))
        t.done("A23")
    }

    /** B03: the split on the screen saved as a view in the car, named by its apps - not made the start view. */
    @Test fun b03SaveCurrentView() {
        val car = rule.showCar()
        car.task().longPress("Musik neben die Navigation")
        val t = car.task()
        t.bereiche()
        t.tap("Ansichten")
        t.tap("Ansicht speichern")
        car.shows("Ansicht „Navi + Spotify“ gespeichert")
        val views = MateViews(context)
        val v = views.all.single()
        assertEquals("Navi + Spotify", v.name)
        assertEquals(MateViews.START_SPLIT, v.start)
        assertEquals(context.packageName, v.navi)
        assertEquals(Sample.SPOTIFY_PACKAGE, v.music)
        assertNull("saved, not made the start view", views.active)
        t.done("B03")
        // it is in the list at once, and calling it keeps the split
        val again = car.task()
        again.bereiche()
        again.tap("Ansichten")
        car.shows("Navi + Spotify")
    }

    /**
     * L-152: one bookmark above the first tile (Dashboard), no words beside it; a tap folds out "Navi + Audio" and the saved
     * views above it and the bookmark with the plus beside it - "Ansicht speichern" only as a sign. A second tap folds it in.
     */
    @Test fun theViewsFoldOutOfTheBookmark() {
        MateViews(context).apply { save(MateViews.View("Pendeln", MateViews.START_NAVI, context.packageName, null)); activate(null) }
        val car = rule.showCar()
        car.task().longPress("Musik neben die Navigation")
        val t = car.task()
        t.bereiche()
        fun count(label: String) = rule.onAllNodes(hasText(label) or hasContentDescription(label)).fetchSemanticsNodes().size
        listOf("Navi + Audio", "Pendeln", "Ansicht speichern").forEach { assertEquals("$it folded in", 0, count(it)) }
        val key = rule.onNode(hasContentDescription("Ansichten")).fetchSemanticsNode().boundsInRoot
        val tile = rule.onNode(hasText("Dashboard")).fetchSemanticsNode().boundsInRoot
        assertTrue("above the first tile", key.bottom < tile.top && key.left < tile.right && key.right > tile.left)
        t.tap("Ansichten")
        val split = rule.onNode(hasText("Navi + Audio")).fetchSemanticsNode().boundsInRoot
        val view = rule.onNode(hasText("Pendeln")).fetchSemanticsNode().boundsInRoot
        val save = rule.onNode(hasContentDescription("Ansicht speichern")).fetchSemanticsNode().boundsInRoot
        assertTrue("the views above the bookmark", split.bottom <= view.top && view.bottom < key.top)
        assertTrue("the plus beside it", save.left >= key.right && save.center.y == key.center.y)
        assertEquals("no words for saving", 0, rule.onAllNodes(hasText("Ansicht speichern")).fetchSemanticsNodes().size)
        t.tap("Ansichten")
        assertEquals("folded in again", 0, count("Pendeln"))
    }

    /** Mate Navi alone in front: the view is called "Navi" and starts the navigation. */
    @Test fun saveTheNavigationAlone() {
        val car = rule.showCar()
        val t = car.task()
        t.bereiche()
        t.tap("Ansichten")
        t.tap("Ansicht speichern")
        val v = MateViews(context).all.single()
        assertEquals("Navi", v.name)
        assertEquals(MateViews.START_NAVI, v.start)
    }

    /** The names a view gets from what shows. */
    @Test fun namesOfTheCurrentView() {
        val words = ViewWords("Navi", "Dashboard", "Messenger")
        val mateNavi = CarAppEntry("mate-navi", "own", "Mate Navi", null, CarAppKind.MATE_NAVI)
        val maps = CarAppEntry("maps", "maps", "Google Maps", null, CarAppKind.PROJECTED)
        val spotify = CarAppEntry("spotify", "spotify", "Spotify", null, CarAppKind.MEDIA)
        fun name(split: Boolean = false, messages: Boolean = false, navi: CarAppEntry? = null, music: CarAppEntry? = null) =
            currentView(split, messages, mateNavi, spotify, navi, music, true, 0.5f, words).name
        assertEquals("Navi + Spotify", name(split = true))
        assertEquals("Google Maps + Spotify", currentView(true, false, maps, spotify, null, null, false, 2f / 3, words).name)
        assertEquals("Messenger", name(messages = true))
        assertEquals("Navi", name(navi = mateNavi))
        assertEquals("Google Maps", name(navi = maps))
        assertEquals("Spotify", name(music = spotify))
        assertEquals("Dashboard", name())
        val long = CarAppEntry("x", "x", "Ein sehr langer Name einer Musik-App mit allem", null, CarAppKind.MEDIA)
        assertEquals(30, currentView(false, false, null, null, null, long, true, 0.5f, words).name.length)
        // the split's side and share are kept with it
        val v = currentView(true, false, maps, spotify, null, null, false, 2f / 3, words)
        assertEquals(false, v.naviRight)
        assertEquals(2f / 3, v.share)
    }
}
