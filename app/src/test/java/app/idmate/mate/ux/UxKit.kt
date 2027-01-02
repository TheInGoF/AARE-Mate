// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.idmate.mate.link.IdmateCarService
import app.idmate.mate.shell.IdmateShell
import app.idmate.mate.sound.CarSound
import app.idmate.mate.sound.MateEqScreen
import app.idmate.mate.track.TrackScreen
import app.idmate.mate.update.AppUpdateDaily
import app.idmate.mate.update.AppUpdater
import net.prototux.aare.Settings
import net.prototux.aare.host.CarRuntime
import net.prototux.aare.ui.car.CarActions
import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarNotice
import net.prototux.aare.ui.car.CarScreen
import net.prototux.aare.ui.car.CarSettingsScreen
import net.prototux.aare.ui.car.CarUiState
import net.prototux.aare.ui.car.CinemaControls
import net.prototux.aare.ui.car.NotificationsScreen
import net.prototux.aare.ui.car.NowPlaying
import net.prototux.aare.ui.theme.CarTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/*
 * System L-147 (06.12.2026: "Funktionstests anhand von Mockup-Daten und Mockup-Map. So viel wie möglich, so detailliert
 * wie möglich. Immer mit dem Geschmack, dass ein Mensch das mit einem Blick überschauen müssen können"): the kit of the
 * click paths on the car screen - the apps of a drive with Mate, a session that does what the car would, the car screen
 * drawn at the car's size with a placeholder map, and a counter that fails a task above five taps.
 */

/** No task on the car screen takes more (System L-147: "jede Bedienung in höchstens 3–5 Taps"). */
internal const val MAX_TAPS = 5

/** The button in the bar that opens the switcher ("Bereiche"), as the car names it. */
internal const val AREAS = "Bereiche"

/** What the placeholder of an app's screen says: the tests see by it which app is in front. */
internal fun shownApp(label: String) = "Inhalt: $label"

/** What the placeholder map says (System L-147: the map is a placeholder in the tests, MapLibre does not draw in the JVM). */
internal fun shownMap(label: String) = "Karte: $label"

/** The sample drive: Mate Navi in front, Spotify playing, a message from Anna - the start the review counts from. */
internal object Sample {
    const val MATE_NAVI = CarRuntime.MATE_NAVI_ID
    const val MAPS_PACKAGE = "com.google.android.apps.maps"
    const val MAPS = "projected:$MAPS_PACKAGE"
    const val SPOTIFY_PACKAGE = "com.spotify.music"
    const val SPOTIFY = "media:$SPOTIFY_PACKAGE"
    const val PODIMO = "media:com.podimo"
    const val YOUTUBE = "standalone:com.google.android.youtube"
    const val BLITZER = "standalone:de.blitzer.android"
    const val TITLE = "Titel des Stücks"
    const val NEXT_TITLE = "Nächster Titel"

    fun mateMusik(context: Context) = "media:" + context.packageName
    fun dashboard(context: Context) = "car:" + context.packageName + "/" + IdmateCarService::class.java.name

    /** The apps as the car's session lists them (CarRuntimeApps): music first, the built-in ones, then the car apps. */
    fun apps(context: Context): List<CarAppEntry> {
        val own = context.packageName
        return listOf(
            CarAppEntry(mateMusik(context), own, "Mate Musik", null, CarAppKind.MEDIA),
            CarAppEntry(SPOTIFY, SPOTIFY_PACKAGE, "Spotify", null, CarAppKind.MEDIA),
            CarAppEntry(PODIMO, "com.podimo", "Podimo", null, CarAppKind.MEDIA),
            CarAppEntry(CarRuntime.PHONE_ID, own, "Telefon", null, CarAppKind.PHONE),
            CarAppEntry(CarRuntime.SETTINGS_ID, own, "Einstellungen", null, CarAppKind.SETTINGS),
            CarAppEntry(CarRuntime.NOTIFICATIONS_ID, own, "Benachrichtigungen", null, CarAppKind.NOTIFICATIONS),
            CarAppEntry(MAPS, MAPS_PACKAGE, "Google Maps", null, CarAppKind.PROJECTED),
            CarAppEntry(YOUTUBE, "com.google.android.youtube", "YouTube", null, CarAppKind.STANDALONE),
            CarAppEntry(BLITZER, "de.blitzer.android", "Blitzer.de", null, CarAppKind.STANDALONE),
            CarAppEntry(dashboard(context), own, "Mate-Dashboard", null, CarAppKind.TEMPLATED),
            CarAppEntry(MATE_NAVI, own, "Mate Navi", null, CarAppKind.MATE_NAVI),
            CarAppEntry(CarRuntime.MATE_EQ_ID, own, "Mate EQ", null, CarAppKind.MATE_EQ),
            CarAppEntry(CarRuntime.MATE_TRACK_ID, own, "Track", null, CarAppKind.MATE_TRACK),
        )
    }

    /** What was done with the message of the sample ("Vorlesen" and the answer). */
    val heard = ArrayList<String>()

    /** A message from Anna in the history, unread: it can be read aloud and answered. */
    fun anna() = CarNotice("anna", "Anna", "Bin gleich da", null, listOf("Vorlesen" to { heard += "read Anna"; Unit }),
        message = true, reply = { heard += "answer Anna: $it"; true })

    fun state(context: Context): CarUiState = CarUiState().apply {
        apps.addAll(apps(context))
        headUnitName = "Volkswagen"
        nowPlaying = NowPlaying(SPOTIFY, TITLE, "Interpret", null, true, 60_000, 200_000, 0, "Interpret", "Album")
        activeMediaAppId = SPOTIFY
        activeNavAppId = MATE_NAVI
        screen = CarScreen.App(MATE_NAVI)
        history.add(anna())
        unseen = 1
    }
}

/**
 * The car's session as the tests need it: it changes [state] as the car would (an app opened is the screen, a call answered
 * is on) and writes down every wish in [log] ("open:<id>", "next", "assistant", "answer", "call:<number>" …).
 */
internal class FakeCarActions(private val state: CarUiState) : CarActions {
    val log = ArrayList<String>()

    override fun openApp(app: CarAppEntry) {
        log += "open:" + app.id
        state.screen = CarScreen.App(app.id)
        state.recentAppIds.remove(app.id)
        state.recentAppIds.add(0, app.id)
    }
    override fun goHome() { log += "home"; state.screen = CarScreen.Dashboard }
    override fun openLauncher() { log += "apps"; state.screen = CarScreen.Launcher }
    override fun assistant() { log += "assistant" }
    override fun mediaPlayPause() {
        log += "play/pause"
        state.nowPlaying = state.nowPlaying?.let { NowPlaying(it.appId, it.title, it.subtitle, null, !it.playing, it.positionMs, it.durationMs, 0, it.artist, it.album) }
    }
    override fun mediaNext() {
        log += "next"
        state.nowPlaying = state.nowPlaying?.let { NowPlaying(it.appId, Sample.NEXT_TITLE, it.subtitle, null, true, 0, it.durationMs, 0, it.artist, it.album) }
    }
    override fun mediaPrevious() { log += "previous" }
    override fun mediaSeekBy(deltaMs: Long) { log += "seek:$deltaMs" }
    override fun dismissNotice(notice: CarNotice) { log += "dismiss:" + notice.key; state.notices.remove(notice) }
    override fun answerCall() { log += "answer"; state.call = state.call?.copy(ringing = false, sinceMs = System.currentTimeMillis()) }
    override fun endCall() { log += "end"; state.call = null }
    override fun holdAndAnswer() { log += "hold+answer" }
    override fun endAndAnswer() { log += "end+answer" }
    override fun declineWaiting() { log += "decline waiting" }
    override fun navigateTo(place: String) { log += "navigate:$place" }
    override fun markFault() { log += "fault" }
    override fun faultNote(text: String) { log += "fault note:$text" }
    override fun placeCall(number: String) { log += "call:$number" }
}

/**
 * The screens of the areas as the car draws them (host/CarRuntimeScreen.kt): the car's settings, Mate EQ and the
 * notifications for real, in the car's measure; the map, the players and the phone apps as labelled placeholders.
 */
@Composable
internal fun UxContent(state: CarUiState, app: CarAppEntry, modifier: Modifier) {
    val context = LocalContext.current
    val shell = LocalDensity.current
    Box(modifier) {
        // the areas' screens are written in the car's measure, the shell's is drawn larger (Settings.SHELL_BASE)
        CompositionLocalProvider(LocalDensity provides Density(shell.density / Settings.SHELL_BASE, shell.fontScale)) {
            val m = Modifier.fillMaxSize()
            when (app.kind) {
                CarAppKind.SETTINGS -> CarSettingsScreen(remember { Settings(context) }, m)
                CarAppKind.MATE_EQ -> MateEqScreen(m)
                CarAppKind.MATE_TRACK -> TrackScreen(m)
                CarAppKind.NOTIFICATIONS -> NotificationsScreen(state, m)
                CarAppKind.MATE_NAVI, CarAppKind.NAVIGATION, CarAppKind.PROJECTED ->
                    Box(m.background(Color(0xFF2B3A2E)), contentAlignment = Alignment.Center) { Text(shownMap(app.label), color = Color.White) }
                CarAppKind.MEDIA -> Column(m.background(Color(0xFF1E2A30)), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    Text(shownApp(app.label), color = Color.White)
                    // the player's own buttons, as Mate's media screen has them
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { Text("Durchsuchen", color = Color.White); Text("Warteschlange", color = Color.White) }
                }
                else -> Box(m.background(Color(0xFF30283A)), contentAlignment = Alignment.Center) { Text(shownApp(app.label), color = Color.White) }
            }
        }
    }
}

/** A car's screen in px with its density; [top] and [bottom]: what the car's own bars cover. */
internal class CarMeasure(val width: Int, val height: Int, val dpi: Int, val top: Int = 0, val bottom: Int = 0) {
    override fun toString() = "${width}x$height-$dpi"
}
internal val ID7 = CarMeasure(1920, 1080, 183, top = 122, bottom = 121)

/** The car's frame: [car]'s screen at its density, Mate's measure 1.3 times that, the car's own bars kept free. */
@Composable
internal fun CarFrame(car: CarMeasure = ID7, content: @Composable () -> Unit) {
    val scale = car.dpi / 160f * Settings.SHELL_BASE
    CarTheme(night = true) {
        Box(Modifier.size(car.width.dp, car.height.dp).background(Color(0xFF101418))) {
            CompositionLocalProvider(LocalDensity provides Density(scale, 1f)) {
                Box(Modifier.fillMaxSize().padding(top = car.top.dp / scale, bottom = car.bottom.dp / scale)) { content() }
            }
        }
    }
}

/** Mate's whole car screen with the sample drive, changed by [setup] first. */
internal fun ComposeContentTestRule.showCar(setup: CarUiState.() -> Unit = {}): UxCar {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val state = Sample.state(context).apply(setup)
    val actions = FakeCarActions(state)
    setContent { CarFrame { IdmateShell(state, actions, appContent = { app, m -> UxContent(state, app, m) }, overlay = {}) } }
    waitForIdle()
    return UxCar(this, state, actions)
}

/** The car screen under test: its state, what was asked of the car, and a new count of taps for each task. */
internal class UxCar(val rule: ComposeContentTestRule, val state: CarUiState, val actions: FakeCarActions) {
    fun task() = Taps(rule)

    /** [text] is on the screen and seen (as words or as what a sign says). */
    fun shows(text: String) { rule.onNode(said(text)).assertExists("not on the screen: $text") }

    /** Nothing on the screen says [text]. */
    fun lacks(text: String) = assertTrue("still on the screen: $text", rule.onAllNodes(said(text)).fetchSemanticsNodes().isEmpty())
}

/** What carries [label] as its words or as what it says to the screen reader (an icon's description). */
internal fun said(label: String): SemanticsMatcher = hasText(label) or hasContentDescription(label)

/**
 * The taps of one task, counted as the review counts them (menu.md, "Zählregeln"): a tap, a swipe or a long press is one
 * step; scrolling is not counted but written down.
 */
internal class Taps(private val rule: ComposeContentTestRule) {
    private val steps = ArrayList<String>()
    private val notes = ArrayList<String>()
    val count: Int get() = steps.size

    fun bereiche() = tap(AREAS)

    /** A tap on the one element that says [label]. */
    fun tap(label: String) = tap(rule.onNode(said(label)), label)

    fun tap(node: SemanticsNodeInteraction, name: String) { node.performClick(); step(name) }

    fun longPress(label: String) { rule.onNode(said(label)).performTouchInput { longClick() }; step("$label (lange)") }

    fun swipeUp(label: String) { rule.onNode(said(label)).performTouchInput { swipeUp() }; step("$label (Wisch hoch)") }

    fun doubleTap(node: SemanticsNodeInteraction, name: String) { node.performTouchInput { doubleClick() }; step("$name (doppelt)") }

    /** One touch of its own on [node] (a tap at a place of a slider). */
    fun touch(node: SemanticsNodeInteraction, name: String, how: TouchInjectionScope.() -> Unit) { node.performTouchInput(how); step(name) }

    /** Scrolls until [matcher] is in view - not a tap. */
    fun scrollTo(matcher: SemanticsMatcher, name: String) {
        if (rule.onAllNodes(matcher).fetchSemanticsNodes().isEmpty())
            rule.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().indices.forEach { i ->
                runCatching { rule.onAllNodes(hasScrollToNodeAction())[i].performScrollToNode(matcher) }
            }
        runCatching { rule.onNode(matcher).performScrollTo() }
        rule.waitForIdle()
        notes += "gescrollt bis $name"
    }

    private fun step(name: String) { steps += name; rule.waitForIdle() }

    /**
     * Task [id] is done: its taps, with [notRun] steps a JVM test cannot play (speaking), are the catalog's - at most its
     * limit and never more than [MAX_TAPS].
     */
    fun done(id: String, notRun: Int = 0) {
        val t = UxTasks.of(id)
        val total = count + notRun
        val way = steps.joinToString(" → ") + (if (notRun > 0) " (+$notRun nicht im Test)" else "") +
            (if (notes.isEmpty()) "" else " [${notes.joinToString()}]")
        assertTrue("$id ${t.name}: $way = $total Taps, Grenze ${t.limit}", total <= t.limit && total <= MAX_TAPS)
        assertEquals("$id ${t.name}: $way", t.after, total)
    }
}

/**
 * Everything kept beside the screen starts afresh for each test: no version found and no look at the real releases, no
 * lists heard, the sound by what plays, the cinema's keys shown, no animations (one picture after each tap), Mate Navi as
 * the driver's navigation app.
 */
internal fun uxReset(): Context {
    val context = ApplicationProvider.getApplicationContext<Context>()
    AppUpdater.reset()
    AppUpdater.testHttp = null
    AppUpdateDaily.network = { false to false }
    AppUpdateDaily.now = System::currentTimeMillis
    CarSound.setHandKind(context, null)
    CinemaControls.keys.value = null
    CinemaControls.shown.value = true
    Sample.heard.clear()
    Settings(context).carAnimations = false
    context.getSharedPreferences("idmate_choice", Context.MODE_PRIVATE).edit().putString("navi", context.packageName).commit()
    return context
}
