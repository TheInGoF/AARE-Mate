// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import androidx.compose.ui.test.junit4.createComposeRule
import net.prototux.aare.ui.car.CarScreen
import net.prototux.aare.ui.car.CinemaControls
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * System L-147: the cinema - only while parked (or with the developer's switch), its app beside the map (L-142), and its
 * rail's key "Kino-Apps" (V9: "Apps" was read as the switcher's overview).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class CinemaUxTest {
    @get:Rule val rule = createComposeRule()

    @Before fun reset() { uxReset() }
    @After fun keys() { CinemaControls.keys.value = null }

    /** The cinema's tile only while the car stands parked for sure - nothing else changed. */
    @Test fun cinemaOnlyWhenParked() {
        val car = rule.showCar()
        car.task().bereiche()
        car.lacks("Kino")
        car.state.parkedForFilms = true
        rule.waitForIdle()
        car.shows("Kino")
    }

    /** A31: parked, YouTube in the cinema. */
    @Test fun a31CinemaParked() {
        val car = rule.showCar { parkedForFilms = true }
        val t = car.task()
        t.bereiche()
        t.tap("Kino")
        t.tap("YouTube")
        car.shows(shownApp("YouTube"))
        t.done("A31")
    }

    /** A32: with the developer's switch, YouTube beside the map - the map stays in its area, the film in its field. */
    @Test fun a32BesideTheMap() {
        val car = rule.showCar { filmsFree = true }
        val t = car.task()
        t.bereiche()
        t.tap("Kino")
        t.tap("YouTube")
        car.shows(shownApp("YouTube"))
        t.tap("Neben die Karte")
        car.shows("Vollbild")
        car.shows(shownMap("Mate Navi"))
        car.shows(shownApp("YouTube"))
        t.done("A32")
    }

    /** V9: the cinema's rail names its app menu "Kino-Apps"; its key still opens the menu of the phone app. */
    @Test fun railSaysKinoApps() {
        val asked = ArrayList<String>()
        CinemaControls.keys.value = CinemaControls.Keys({ asked += "back" }, {}, { asked += "apps" }, {}, {})
        val car = rule.showCar { parkedForFilms = true; screen = CarScreen.App(Sample.YOUTUBE) }
        car.shows("Kino-Apps")
        val t = car.task()
        t.tap("Kino-Apps")
        assertEquals(listOf("apps"), asked)
        // "Bereiche" on the rail still opens the switcher
        t.tap(AREAS)
        car.shows("Dashboard")
    }

    /** System I-201: an app opened in the area "Kino" has the rail with its key to go back - not the bar lying over it. */
    @Test fun appOpenedInTheAreaHasTheRail() {
        val asked = ArrayList<String>()
        CinemaControls.keys.value = CinemaControls.Keys({ asked += "back" }, {}, {}, {}, {})
        val car = rule.showCar { parkedForFilms = true }
        val t = car.task()
        t.bereiche()
        t.tap("Kino")
        // its menu still has the bar
        car.lacks("Kino-Apps")
        t.tap("YouTube")
        car.shows("Kino-Apps"); car.shows("Letzte Apps")
        t.tap("Zurück")
        assertEquals(listOf("back"), asked)
    }

    /** System I-201: another area opened while a cinema app was in front has the ordinary bar, without the cinema's rail. */
    @Test fun anotherAreaHasTheOrdinaryBar() {
        CinemaControls.keys.value = CinemaControls.Keys({}, {}, {}, {}, {})
        val car = rule.showCar { parkedForFilms = true; screen = CarScreen.App(Sample.YOUTUBE) }
        car.shows("Kino-Apps")
        val t = car.task()
        t.bereiche()
        t.tap("Messenger")
        car.lacks("Kino-Apps"); car.lacks("Letzte Apps")
    }

    /** System L-154: a television app's rail - play and pause and what a tap means, in the place of Android's keys. */
    @Test fun televisionRail() {
        val asked = ArrayList<String>()
        val touches = androidx.compose.runtime.mutableStateOf(false)
        CinemaControls.keys.value = CinemaControls.Keys({}, {}, {}, {}, {},
            CinemaControls.Tv({ asked += "play" }, { touches.value }, { touches.value = !touches.value }))
        val car = rule.showCar { parkedForFilms = true; screen = CarScreen.App(Sample.YOUTUBE) }
        car.lacks("Startseite"); car.lacks("Letzte Apps")
        val t = car.task()
        t.tap("Wiedergabe/Pause")
        assertEquals(listOf("play"), asked)
        t.tap("Tippen ist OK")
        car.shows("Tippen an der Stelle")
    }
}
