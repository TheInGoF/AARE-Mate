// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import app.idmate.mate.update.AppUpdateCard
import app.idmate.mate.update.AppUpdateDaily
import app.idmate.mate.update.AppUpdater
import net.prototux.aare.ui.Group
import net.prototux.aare.ui.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * System L-147 V4: Mate looks for a new version by itself once a day - parked, or on Wi-Fi with internet, never on the
 * mobile data of a drive - and only looks: the download waits for a tap. The tablet has the same row under "System".
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class UpdateUxTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var context: Context
    private val day = AppUpdateDaily.DAY_MS
    private val noon = 1_796_000_000_000L

    @Before fun reset() {
        context = uxReset()
        AppUpdateDaily.now = { noon }
    }

    private fun prefs() = context.getSharedPreferences("mate_update", Context.MODE_PRIVATE)

    /** Waits until the look has an answer (it runs beside the screen). */
    private fun settled(): AppUpdater.State {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            val s = AppUpdater.state.value
            // a moment more: the look lets go of its turn right after its answer
            if (s !is AppUpdater.State.Checking && s !is AppUpdater.State.Idle) { Thread.sleep(100); return s }
            Thread.sleep(20)
        }
        return AppUpdater.state.value
    }

    @Test fun dailyCheckDoesNotHidePendingInstallation() {
        val fake = FakeReleases()
        AppUpdater.testHttp = fake.client
        val release = app.idmate.mate.update.AppRelease(fake.version, fake.apkUrl, 12L)
        AppUpdater.installAnswered(context, release, confirm = true, problem = null)
        AppUpdateDaily.network = { true to true }
        val started = AppUpdateDaily.maybeCheck(context, parked = true)
        if (started) settled()
        assertFalse(started)
        assertEquals(AppUpdater.State.Confirm(release), AppUpdater.state.value)
        assertTrue(fake.asked.isEmpty())
    }

    @Test fun onceADay() {
        assertTrue("never looked", AppUpdateDaily.due(0L, noon))
        assertFalse("an hour ago", AppUpdateDaily.due(noon - 3_600_000L, noon))
        assertTrue("a day ago", AppUpdateDaily.due(noon - day, noon))
        assertTrue("a clock set back", AppUpdateDaily.due(noon + 3_600_000L, noon))
    }

    @Test fun parkedOrOnWifiWithInternet() {
        assertTrue("parked, mobile data", AppUpdateDaily.allowed(parked = true, wifi = false, internet = true))
        assertFalse("driving, mobile data", AppUpdateDaily.allowed(parked = false, wifi = false, internet = true))
        assertTrue("driving, Wi-Fi", AppUpdateDaily.allowed(parked = false, wifi = true, internet = true))
        assertFalse("no internet", AppUpdateDaily.allowed(parked = true, wifi = true, internet = false))
    }

    /** The daily look: once when allowed, not again the same day, again the next; a newer version is kept. */
    @Test fun theDailyLook() {
        val releases = FakeReleases("99.0.0")
        AppUpdater.testHttp = releases.client
        AppUpdateDaily.network = { false to true }
        assertFalse("driving on mobile data: no look", AppUpdateDaily.maybeCheck(context, parked = false))
        assertTrue(releases.asked.isEmpty())
        assertTrue("parked: a look", AppUpdateDaily.maybeCheck(context, parked = true))
        assertTrue(settled() is AppUpdater.State.Available)
        assertEquals("99.0.0", prefs().getString("available", null))
        assertFalse("not again the same day", AppUpdateDaily.maybeCheck(context, parked = true))
        AppUpdateDaily.now = { noon + day }
        assertTrue("the next day", AppUpdateDaily.maybeCheck(context, parked = true))
        settled()
        assertFalse("only looked: nothing downloaded", releases.downloaded)
    }

    /** A daily look that fails says nothing; a look asked for says what went wrong. */
    @Test fun aQuietLookFailsQuietly() {
        AppUpdater.testHttp = FakeReleases(code = 500).client
        AppUpdater.check(context, quiet = true)
        val end = System.currentTimeMillis() + 5_000
        while (AppUpdater.state.value == AppUpdater.State.Checking && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals(AppUpdater.State.Idle, AppUpdater.state.value)
        // asked for: as soon as the quiet look has let go of its turn
        while (!AppUpdater.check(context) && System.currentTimeMillis() < end) Thread.sleep(20)
        assertTrue(settled() is AppUpdater.State.Failed)
    }

    /** A version found earlier comes back after a restart; one that is no longer newer is forgotten. */
    @Test fun aFoundVersionComesBack() {
        prefs().edit().putString("available", "99.0.0").putString("available_url", "https://releases.test/mate-99.0.0.apk").commit()
        AppUpdater.restore(context)
        assertEquals("99.0.0", (AppUpdater.state.value as AppUpdater.State.Available).release.version)
        AppUpdater.reset()
        // installed meanwhile (any version a build carries is at least 0.0.0)
        prefs().edit().putString("available", "0.0.0").putString("available_url", "https://releases.test/mate-0.0.0.apk").commit()
        AppUpdater.restore(context)
        assertEquals(AppUpdater.State.Idle, AppUpdater.state.value)
        assertEquals(null, prefs().getString("available", null))
    }

    /** B22: "App aktualisieren" is a page of the tablet's settings under "System". */
    @Test fun theTabletHasThePage() {
        assertEquals(Group.SYSTEM, Page.APP_UPDATE.group)
    }

    /**
     * B22: on the tablet's page the version found by the daily look waits with its button - one tap downloads it (the
     * two taps to the page are the tablet app's, not drawn here).
     */
    @Test fun b22TabletCard() {
        val releases = FakeReleases("99.0.0")
        AppUpdater.testHttp = releases.client
        prefs().edit().putString("available", "99.0.0").putString("available_url", releases.apkUrl).commit()
        rule.setContent { MaterialTheme { Box(Modifier.padding(16.dp)) { AppUpdateCard() } } }
        rule.waitForIdle()
        rule.onNode(hasText("App aktualisieren")).assertIsDisplayed()
        val t = Taps(rule)
        t.tap("Herunterladen und installieren")
        rule.waitUntil(5_000) { releases.downloaded }
        t.done("B22", notRun = 2)
    }

    /** The tablet's card looks by itself when asked: nothing found before, then the version and its button. */
    @Test fun theTabletCardLooks() {
        AppUpdater.testHttp = FakeReleases("99.0.0").client
        rule.setContent { MaterialTheme { AppUpdateCard() } }
        rule.onNode(hasText("Nach neuer Version suchen")).assertIsDisplayed()
        Taps(rule).tap("Nach neuer Version suchen")
        rule.waitUntil(5_000) { AppUpdater.state.value is AppUpdater.State.Available }
        rule.onNode(hasText("Version 99.0.0 ist verfügbar.")).assertIsDisplayed()
        rule.onNode(hasText("Herunterladen und installieren")).assertIsDisplayed()
    }
}
