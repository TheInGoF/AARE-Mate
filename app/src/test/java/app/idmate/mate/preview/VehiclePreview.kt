// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.vehicle.ChargeBuffer
import app.idmate.mate.navi.vehicle.EnergyModel
import app.idmate.mate.navi.vehicle.NaviPreheat
import app.idmate.mate.navi.vehicle.VehicleModelsPage
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** System L-119: the vehicle page with a learned car (made-up figures). Only with -Ppreview. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w600dp-h2600dp-xhdpi")
class VehiclePreview {
    @get:Rule val rule = createComposeRule()

    @Test fun page() {
        if (System.getProperty("preview") == null) return
        val car = EnergyModel.Car(capacityWh = 86_000, socPercent = 50.0, consumptionKwh100 = 18.5, outsideCelsius = 6f,
            curve = listOf(50.0 to 14.8, 80.0 to 16.1, 100.0 to 17.6, 120.0 to 20.2, 140.0 to 23.6, 160.0 to 27.9), recentFactor = 1.04)
        val buffer = ChargeBuffer((1..9).map { ChargeBuffer.Sample(if (it % 2 == 0) 0.9 else -1.1, 80.0) })
        rule.setContent {
            net.prototux.aare.ui.theme.PhoneTheme(dark = false) {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).verticalScroll(rememberScrollState()).padding(20.dp)) {
                    VehicleModelsPage(car, "pros", 214, NaviPreheat.Rates.decode("5:0.31,0.28,0.34,0.30"), 8.0, buffer)
                }
            }
        }
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/preview/phone").apply { mkdirs() }
        File(dir, "20-mein-fahrzeug.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
