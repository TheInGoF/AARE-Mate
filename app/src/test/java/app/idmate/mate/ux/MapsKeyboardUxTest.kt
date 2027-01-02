// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import android.os.Binder
import android.os.Parcel
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import app.idmate.mate.carlink.ProjectedInput
import net.prototux.aare.DiagLog
import net.prototux.aare.host.projected.ProjectedHost
import net.prototux.aare.host.projected.ProjectedProtocol
import net.prototux.aare.ui.car.CarCall
import net.prototux.aare.ui.car.CarScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * System I-202: Google Maps asks for the keyboard - it comes wherever Maps is on the screen, alone or beside the music,
 * also when the field cannot be read; nowhere else. What Maps sends is laid out here as docs/maps-projection.md says.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class MapsKeyboardUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context

    @Before fun reset() { context = uxReset(); navi(Sample.MAPS_PACKAGE); ProjectedInput.close() }
    @After fun clear() { ProjectedInput.close(); ProjectedInput.text = ""; ProjectedHost.dropWaiting() }

    private fun navi(pkg: String) { context.getSharedPreferences("idmate_choice", Context.MODE_PRIVATE).edit().putString("navi", pkg).commit() }

    /** Callback [code] with what [write] puts behind the interface's name; read from a place that must stay. */
    private fun callback(code: Int, token: String = ProjectedProtocol.CALLBACK, write: Parcel.() -> Unit = {}) {
        val p = Parcel.obtain()
        try {
            p.writeInterfaceToken(token); p.write()
            p.setDataPosition(8)
            ProjectedInput.onCallback(code, p)
            assertEquals("the place in the parcel kept", 8, p.dataPosition())
        } finally { p.recycle() }
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    private fun field() = EditorInfo().apply { hintText = "Alle Ziele, auch (weit) weg"; packageName = Sample.MAPS_PACKAGE }
    private fun ask() = callback(16) { writeInt(1); field().writeToParcel(this, 0); writeStrongBinder(Binder()) }
    private fun log() = DiagLog.lines.value.filter { "maps: " in it }
    private fun keyboard() = rule.onNode(said("q"))
    private fun gone() { keyboard().assertDoesNotExist(); assertNull("no wish left", ProjectedInput.hint) }

    /** Maps with the music beside it, as the kept split comes back. */
    private fun split(): UxCar = rule.showCar { activeNavAppId = Sample.MAPS; screen = CarScreen.App(Sample.MAPS) }.also {
        Taps(rule).longPress("Musik neben die Navigation")
    }

    @Test fun fullScreen() {
        rule.showCar { screen = CarScreen.App(Sample.MAPS) }
        ask()
        keyboard().assertIsDisplayed()
        rule.onNode(said("Alle Ziele, auch (weit) weg")).assertIsDisplayed()
        callback(17)
        gone()
    }

    /** In the split: over the whole screen at the driver's side, wider than the pane of the music under it. */
    @Test fun inTheSplit() {
        split()
        rule.onNode(androidx.compose.ui.test.hasTestTag("split-bar")).assertExists()
        ask()
        keyboard().assertIsDisplayed()
        fun key(k: String) = rule.onNode(said(k)).fetchSemanticsNode().boundsInRoot
        assertTrue("from the driver's edge: ${key("q")}", key("q").left < 100f)
        assertTrue("into Maps' pane, the right two thirds: ${key("ü")}", key("ü").right > 960f)
        // back to Maps alone: closed (System I-167)
        Taps(rule).longPress("Musik neben die Navigation")
        gone()
        ask()
        keyboard().assertIsDisplayed()
        Taps(rule).longPress("Musik neben die Navigation")
        gone()
    }

    /** Mate Navi beside the music, the dashboard or the messages in front: Maps is not on the screen, no keyboard. */
    @Test fun notWithoutMaps() {
        navi(context.packageName)
        val car = split()
        car.state.screen = CarScreen.App(Sample.MATE_NAVI)
        ask()
        gone()
        Taps(rule).longPress("Musik neben die Navigation")
        car.state.screen = CarScreen.App(Sample.dashboard(context))
        ask()
        gone()
        car.state.screen = CarScreen.App(Sample.MAPS)
        ask()
        keyboard().assertIsDisplayed()
        // the switcher is not hidden behind it: it closes, and the messages open with one tap more
        val t = Taps(rule)
        t.bereiche()
        gone()
        t.tap("Messenger")
        ask()
        gone()
    }

    /** A call while typing: the keyboard stays with its text, and the call's card over it takes the tap. */
    @Test fun aCallWhileTyping() {
        val car = rule.showCar { activeNavAppId = Sample.MAPS; screen = CarScreen.App(Sample.MAPS) }
        for (split in listOf(false, true)) for (right in listOf(false, true)) {
            if (split && !right) Taps(rule).longPress("Musik neben die Navigation")
            car.state.driverOnRight = right
            rule.waitForIdle()
            ask()
            keyboard().performClick()
            rule.waitForIdle()
            for (button in listOf("Annehmen", "Ablehnen")) {
                car.state.call = CarCall(ringing = true, name = "Maria", sinceMs = System.currentTimeMillis())
                rule.waitForIdle()
                rule.onNode(said("w")).assertIsDisplayed()
                Taps(rule).tap(button)
                if (button == "Annehmen") assertEquals("answered (split $split, right $right)", false, car.state.call?.ringing)
                else assertNull("declined (split $split, right $right)", car.state.call)
                rule.onNode(said("w")).assertIsDisplayed()
                assertEquals("what was typed stays", "q", ProjectedInput.text)
                car.state.call = null
                rule.waitForIdle()
            }
            callback(17)
            gone()
        }
    }

    /** What cannot be read opens the keyboard all the same: nothing in it, an odd object, another interface's name. */
    @Test fun unreadable() {
        rule.showCar { screen = CarScreen.App(Sample.MAPS) }
        val odd: List<Pair<String, Parcel.() -> Unit>> = listOf(ProjectedProtocol.CALLBACK to {}, ProjectedProtocol.CALLBACK to { repeat(40) { writeInt(1) } },
            ProjectedProtocol.CALLBACK to { writeInt(1); writeInt(-7) }, "some.other.Interface" to { writeInt(1); field().writeToParcel(this, 0) })
        for ((token, write) in odd) {
            val before = log().size
            callback(16, token, write)
            keyboard().assertIsDisplayed()
            assertEquals("", ProjectedInput.hint)
            assertTrue(log().drop(before).single().endsWith("maps: keyboard asked (hint read: no)"))
            callback(17)
            gone()
        }
    }

    /** The field further back among the arguments; one without a hint counts as read. */
    @Test fun fieldBehindOtherArguments() {
        callback(16) { writeInt(1); writeInt(0); writeStrongBinder(Binder()); writeInt(1); field().writeToParcel(this, 0) }
        assertEquals("Alle Ziele, auch (weit) weg", ProjectedInput.hint)
        callback(16) { writeInt(1); field().apply { hintText = null }.writeToParcel(this, 0) }
        assertEquals("", ProjectedInput.hint)
        assertTrue(log().last().endsWith("(hint read: yes)"))
    }

    /** The log tells each step, unknown callbacks once, and neither the field nor what was typed. */
    @Test fun theLog() {
        val before = log().size
        callback(16) { writeInt(1); field().apply { setInitialSurroundingText("Geheim im Feld") }.writeToParcel(this, 0) }
        ProjectedInput.text = "Musterweg 1"
        ProjectedInput.submit()
        callback(17); callback(32); callback(4711); callback(4711)
        val lines = log().drop(before).map { it.substringAfter("maps: ") }
        assertEquals(listOf("keyboard asked (hint read: yes)", "not running - the place waits until it is", "keyboard closed by maps"), lines.take(3))
        assertEquals("the unknown one once: $lines", 4, lines.size)
        assertTrue(lines[3].startsWith("callback 4711 not known"))
        assertFalse(lines.any { "Muster" in it || "Geheim" in it || "Ziele" in it })
        assertNull(ProjectedHost.live)
    }
}
