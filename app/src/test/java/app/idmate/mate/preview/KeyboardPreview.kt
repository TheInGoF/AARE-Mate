// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import android.content.ComponentName
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.theme.Mate
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import net.prototux.aare.host.templates.CarKeyboard
import net.prototux.aare.host.templates.CarTextField
import net.prototux.aare.host.templates.KeyboardMode
import net.prototux.aare.host.templates.KeyboardSink
import net.prototux.aare.media.ArtLoader
import net.prototux.aare.media.MediaApp
import net.prototux.aare.media.MediaConnection
import net.prototux.aare.media.MediaUi
import net.prototux.aare.media.SearchView
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The car's own keyboards (System I-186, the random review of 07.12.2026): the one of the template apps (messages,
 * browser, sign-in, search templates) in its modes, and the music's search, parked and while driving.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class KeyboardPreview {
    @get:Rule val rule = createComposeRule()
    private val none = object : KeyboardSink {
        override fun type(text: String) {}
        override fun backspace() {}
        override fun submit() {}
        override fun hide() {}
    }

    /** The template apps' keyboard: letters with the field above, beside it the numbers. */
    @Test fun templateKeyboard() { if (System.getProperty("preview") == null) return
        Mate.init(ApplicationProvider.getApplicationContext())
        rule.shootCar("i186-tastatur-vorlagen") {
            Row(Modifier.fillMaxSize().padding(top = 140.dp, start = 20.dp, end = 20.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.width(1100.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CarTextField("Hallo, ich bin gleich d", "Antwort an Anna", editing = true, onFocus = {}, onClear = {}, leadingIcon = null)
                    CarKeyboard(KeyboardMode.Text, none, Icons.AutoMirrored.Rounded.Send)
                    // I-186: a long address in a narrow field shows its end, where the caret is
                    CarTextField("https://www.example.org/ein/sehr/langer/pfad/zur/seite?mit=vielen&parametern=ENDE", "Adresse", editing = true,
                        onFocus = {}, onClear = {}, modifier = Modifier.width(600.dp))
                }
                Column(Modifier.width(720.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CarTextField("0171", "Telefonnummer", editing = true, onFocus = {}, onClear = {}, leadingIcon = Icons.Rounded.Search)
                    CarKeyboard(KeyboardMode.Phone, none, Icons.Rounded.Search)
                }
            }
        }
    }

    /** The music's search, parked: the keyboard. */
    @Test fun musicSearch() { if (System.getProperty("preview") == null) return
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        Mate.init(context)
        val scope = MainScope()
        try {
            val app = MediaApp("com.spotify.music", ComponentName("com.spotify.music", "x.MediaService"), "Spotify", null)
            val ui = MediaUi(MediaConnection(context, scope, app, ArtLoader(context)), scope)
            ui.query = "Rammst"
            rule.shootCar("i186-musiksuche-geparkt") {
                Box(Modifier.fillMaxSize().padding(top = 122.dp, bottom = 121.dp), contentAlignment = Alignment.TopStart) {
                    SearchView(ui, driving = false)
                }
            }
        } finally { scope.cancel() }
    }

    /** The music's search while driving without the shell's buttons: no keyboard, but the key to speak (I-186). */
    @Test fun musicSearchDriving() { if (System.getProperty("preview") == null) return
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        Mate.init(context)
        val scope = MainScope()
        try {
            val app = MediaApp("com.spotify.music", ComponentName("com.spotify.music", "x.MediaService"), "Spotify", null)
            val ui = MediaUi(MediaConnection(context, scope, app, ArtLoader(context)), scope)
            ui.query = "Rammst"
            rule.shootCar("i186-musiksuche-fahrt") {
                Box(Modifier.fillMaxSize().padding(top = 122.dp, bottom = 121.dp), contentAlignment = Alignment.TopStart) {
                    SearchView(ui, driving = true)
                }
            }
        } finally { scope.cancel() }
    }
}
