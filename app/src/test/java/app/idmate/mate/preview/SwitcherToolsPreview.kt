// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.idmate.mate.music.MusicRecent
import app.idmate.mate.update.AppUpdateDaily
import app.idmate.mate.update.AppUpdater
import app.idmate.mate.ux.FakeReleases
import app.idmate.mate.ux.Taps
import app.idmate.mate.ux.showCar
import app.idmate.mate.ux.uxReset
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * System L-147, L-148: pictures of the switcher after the review - "Apps" with the dot of a new version (the settings and
 * the sound lead the app overview, no tiles of their own any more), "Navi + Audio" (L-152: in the bookmark's menu), the count at the messenger, the lists heard last above "Audio", the
 * settings with the update at the top, a view saved in the car. Written to app/build/preview/, only with -Ppreview.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class SwitcherToolsPreview {
    @get:Rule val rule = createComposeRule()

    @Before fun reset() {
        val context = uxReset()
        AppUpdater.testHttp = FakeReleases("99.0.0").client
        AppUpdateDaily.network = { false to true }
        MusicRecent.played(context, "pl:7", "Roadtrip")
        MusicRecent.played(context, "al:12", "Blue Train")
    }

    private fun save(name: String) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File(File("build/preview").apply { mkdirs() }, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun car(parked: Boolean = true) {
        rule.showCar { parkedForFilms = parked; unseen = 3 }
        rule.waitUntil(5_000) { AppUpdater.state.value is AppUpdater.State.Available }
    }

    @Test fun switcher() { if (System.getProperty("preview") == null) return
        car()
        Taps(rule).bereiche()
        save("l147-bereiche")
    }

    @Test fun recentLists() { if (System.getProperty("preview") == null) return
        car(parked = false)
        Taps(rule).apply { bereiche(); swipeUp("Audio") }
        save("l147-bereiche-audio-listen")
    }

    @Test fun settingsWithTheUpdateFirst() { if (System.getProperty("preview") == null) return
        car(parked = false)
        Taps(rule).apply { bereiche(); tap("Apps") }
        save("l148-app-uebersicht-einstellungen-vorne")
        Taps(rule).tap("Einstellungen")
        save("l147-einstellungen-update-oben")
    }

    @Test fun saveTheView() { if (System.getProperty("preview") == null) return
        car(parked = false)
        Taps(rule).apply { longPress("Musik neben die Navigation"); bereiche() }
        save("l152-lesezeichen-zu")
        Taps(rule).tap("Ansichten")
        save("l152-lesezeichen-offen")
        Taps(rule).tap("Ansicht speichern")
        save("l147-ansicht-gespeichert")
        Taps(rule).apply { bereiche(); tap("Ansichten") }
        save("l152-lesezeichen-mit-gespeicherter")
    }
}
