// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.phone

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.idmate.mate.link.VehicleHub
import app.idmate.mate.link.send.SendConfig
import app.idmate.mate.link.send.SendValue
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** System L-162: the page Telemetry - the connection asked for, the car's values shown, optional ones chosen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w900dp-h2400dp-mdpi")
class TelemetryPageTest {
    @get:Rule val rule = createComposeRule()

    @Test fun setUpAskedForValuesShownOptionalChosen() {
        val ctx = RuntimeEnvironment.getApplication()
        VehicleHub.get(ctx).telemetry.accept("""{"v":1,"src":"stick","ts":"${Instant.now()}","seq":1,"type":"status","data":{"soc":71.5,"speed":87,"lat":52.1,"lon":13.1,"charging":false}}""")
        rule.setContent { MaterialTheme { androidx.compose.foundation.layout.Column(Modifier.verticalScroll(rememberScrollState())) { TelemetryPage() } } }
        rule.mainClock.advanceTimeBy(1_100)
        rule.onNodeWithText("Nicht eingerichtet", substring = true).assertExists()
        rule.onNodeWithText("71.5 %").assertExists()
        rule.onNodeWithText("vorhanden").assertExists()                     // the place itself is not shown
        rule.onAllNodesWithText("52.1", substring = true).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        System.getenv("MATE_SHOT")?.let { f -> java.io.File(f).outputStream().use {
            rule.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }

        rule.onNode(hasSetTextAction()).performScrollTo().performTextInput("not a code")
        rule.onNodeWithText("Speichern").performScrollTo().performClick()
        rule.onNodeWithText("Das ist kein QR-Code zum Senden", substring = true).assertExists()
        assertEquals(emptySet<SendValue>(), SendConfig.optional(ctx))
        rule.onNodeWithText("Innentemperatur").performScrollTo().performClick()
        assertEquals(setOf(SendValue.CABIN), SendConfig.optional(ctx))
    }
}
