// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import java.io.File
import net.prototux.aare.ui.theme.CarTheme

/*
 * The pictures of the car screen at the ID.7's real measure, for the preview classes beside CarScreenPreview: the
 * 1920x1080 frame the car asks for, at the density it names (183 dpi), the car's bars over it as grey bands.
 */

/** The car's density (183 dpi) on a 160-dpi canvas of 1920x1080 px; [factor]: Mate's bar 1.3, areas 1.0. */
internal fun carDensity(factor: Float) = Density(183f / 160f * factor, 1f)

/** [content] in the car's frame, written to app/build/preview/[name].png; with -PpreviewDay by day, as <name>-tag.png. */
internal fun ComposeContentTestRule.shootCar(name: String, content: @Composable () -> Unit) {
    val day = System.getProperty("previewDay") != null
    if (day) Mate.night = false
    try {
        setContent {
            CarTheme(night = Mate.night) {
                Box(Modifier.size(1920.dp, 1080.dp).background(if (Mate.night) Color(0xFF101418) else Color(0xFFDDE6DA))) {
                    content()
                    // the car's own bars over the picture
                    Box(Modifier.fillMaxWidth().size(1920.dp, 122.dp).background(Color(0x99606870)).align(Alignment.TopStart))
                    Box(Modifier.fillMaxWidth().size(1920.dp, 121.dp).background(Color(0x99606870)).align(Alignment.BottomStart))
                }
            }
        }
        savePicture(if (day && !name.startsWith("tag-")) "$name-tag" else name)
    } finally { if (day) Mate.night = true }
}

/** What the screen shows now, as app/build/preview/[name].png. */
internal fun ComposeContentTestRule.savePicture(name: String) {
    waitForIdle()
    val bmp = onRoot().captureToImage().asAndroidBitmap()
    File(File("build/preview").apply { mkdirs() }, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

/** Maps and Spotify as the car lists them, and a car that does nothing when tapped: for the pictures of the shell. */
internal val previewMaps = net.prototux.aare.ui.car.CarAppEntry("navi", "com.google.android.apps.maps", "Maps", null, net.prototux.aare.ui.car.CarAppKind.NAVIGATION)
internal val previewSpotify = net.prototux.aare.ui.car.CarAppEntry("music", "com.spotify.music", "Spotify", null, net.prototux.aare.ui.car.CarAppKind.MEDIA)
internal val previewNoActions = object : net.prototux.aare.ui.car.CarActions {
    override fun openApp(app: net.prototux.aare.ui.car.CarAppEntry) {}
    override fun goHome() {}
    override fun openLauncher() {}
    override fun assistant() {}
    override fun mediaPlayPause() {}
    override fun mediaNext() {}
    override fun mediaPrevious() {}
    override fun dismissNotice(notice: net.prototux.aare.ui.car.CarNotice) {}
    override fun answerCall() {}
    override fun endCall() {}
    override fun navigateTo(place: String) {}
}

/** A map stand-in: pure magenta, so the free map can be counted in the picture. */
@Composable internal fun FakeMap(m: Modifier) = Box(m.background(Color(0xFFFF00FF)))

/** The sign of what plays in the bar, by its name in the language the preview is drawn in (German since 18.11.2026). */
internal fun splitSign(): String = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    .getString(net.prototux.aare.R.string.idmate_split)
