// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import android.content.ComponentName
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.idmate.mate.carlink.ProjectedInput
import app.idmate.mate.navi.map.NaviMapPick
import app.idmate.mate.navi.map.NaviPickPanel
import app.idmate.mate.navi.map.NaviStep
import app.idmate.mate.navi.map.Purpose
import app.idmate.mate.shell.IdmateShell
import app.idmate.mate.ux.AREAS
import app.idmate.mate.ux.CarFrame
import app.idmate.mate.ux.CarMeasure
import app.idmate.mate.ux.FakeCarActions
import app.idmate.mate.ux.ID7
import app.idmate.mate.ux.Sample
import app.idmate.mate.ux.navi.FakeNaviSteps
import app.idmate.mate.ux.navi.NaviUxPanels
import app.idmate.mate.ux.navi.naviReset
import app.idmate.mate.ux.said
import app.idmate.mate.ux.uxReset
import java.io.File
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import net.prototux.aare.host.templates.LocalCarBottomInset
import net.prototux.aare.host.templates.RenderTemplate
import net.prototux.aare.media.ArtLoader
import net.prototux.aare.media.DefaultMediaHub
import net.prototux.aare.media.MediaApp
import net.prototux.aare.media.MediaConnection
import net.prototux.aare.media.MediaUi
import net.prototux.aare.media.SearchView
import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarCall
import net.prototux.aare.ui.car.CarScreen
import net.prototux.aare.ui.car.CarUiState
import net.prototux.aare.ui.car.CinemaControls
import net.prototux.aare.ui.theme.LocalDriverOnRight
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The measures drawn in this run: the first picture of each clears what an earlier run left. */
private val begun = HashSet<String>()

/**
 * Mate's car screen at the measures of other cars (System L-165): one class per measure, so they run side by side. Every
 * content with the driver on the left and on the right, every share of the split at two measures. Pictures in
 * app/build/preview/matrix/<measure>/, and beside them keys.txt: the keys cut off or smaller than 10 mm. Not a check:
 *   scripts/build.sh :app:testDebugUnitTest --tests '*ScreenMatrix*' -Ppreview
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class ScreenMatrix internal constructor(private val car: CarMeasure, private val shares: List<Int> = emptyList()) {
    @get:Rule val rule = createComposeRule()
    private val context: Context by lazy { uxReset(); naviReset() }
    private val scope = MainScope()
    private val template = navTemplate()
    private val hub by lazy { DefaultMediaHub(context, scope) }
    private val source = FakeSource()
    private val abrp = CarAppEntry("abrp", "com.iternio.abrpapp", "ABRP", null, CarAppKind.NAVIGATION)
    private val music by lazy { MediaUi(MediaConnection(context, scope, MediaApp(Sample.SPOTIFY_PACKAGE, ComponentName(Sample.SPOTIFY_PACKAGE, "x.Media"), "Spotify", null),
        ArtLoader(context)), scope).apply { query = "Rammst" } }

    /** What Mate Navi and the music pane show: the map with its tiles and the player, unless a test sets another. */
    private var navi: FakeNaviSteps? = null
    private var pick = false
    private var search = false
    private var shown by mutableStateOf<Pair<Any, @Composable () -> Unit>?>(null)
    private var drawn = false

    @Before fun asked() { assumeTrue(System.getProperty("preview") != null); context }
    @After fun clear() { ProjectedInput.close(); CinemaControls.keys.value = null; scope.cancel() }

    private fun show(what: Any, content: @Composable () -> Unit) {
        shown = what to content
        if (!drawn) rule.setContent { shown?.let { (k, c) -> key(k) { c() } } }
        drawn = true
        rule.waitForIdle()
    }

    /** The screen in [setup]'s state for both drivers; with [share] split, the navigation on the right in that share (%). */
    private fun shoot(name: String, share: Int? = null, setup: CarUiState.() -> Unit, act: () -> Unit = {}) {
        for (right in listOf(false, true)) {
            context.getSharedPreferences("mate_split", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("split_on", share != null).putFloat("navi_share", (share ?: 50) / 100f).commit()
            val state = Sample.state(context).apply { apps.add(abrp); driverOnRight = right; setup() }
            show(name to right) {
                CarFrame(car) {
                    CompositionLocalProvider(LocalDriverOnRight provides right) {
                        IdmateShell(state, FakeCarActions(state), appContent = { app, m -> PreviewPane(m) { Pane(app) } }, overlay = {})
                    }
                }
                Box(Modifier.fillMaxWidth().height(car.top.dp).background(Color(0x99606870)))
                Box(Modifier.padding(top = (car.height - car.bottom).dp).fillMaxWidth().height(car.bottom.dp).background(Color(0x99606870)))
            }
            // the split kept comes with the drive, 1.2 s after the start (System L-136)
            if (share != null) { state.carDriving = true; rule.waitForIdle() }
            rule.mainClock.advanceTimeBy(2_000)
            act(); rule.waitForIdle()
            val file = "$name-fahrer-${if (right) "rechts" else "links"}"
            val dir = File("build/preview/matrix/$car")
            if (begun.add("$car")) dir.deleteRecursively()
            dir.mkdirs()
            rule.savePicture("matrix/$car/$file")
            File(dir, "keys.txt").appendText(keys().joinToString("") { "$file: $it\n" })
        }
    }

    @Composable private fun Pane(app: CarAppEntry) {
        val fill = Modifier.fillMaxSize()
        when (app.kind) {
            CarAppKind.NAVIGATION -> RenderTemplate(template, fakeHost(), fill)
            CarAppKind.MATE_NAVI -> navi?.let { f -> Box(fill) {
                NaviUxPanels(f, 560.dp)
                if (pick) NaviPickPanel { NaviMapPick("Ladepark", true, {}, {}, {}) }
            } } ?: MateNaviStandIn(fill)
            CarAppKind.MEDIA -> if (search) SearchView(music, driving = false) else PreviewPlayer(hub, source)
            // Maps draws on a surface of its own (ProjectedAppScreen), which nobody fills here: its area, and the part told as covered
            CarAppKind.PROJECTED -> Box(fill.background(Color(0xFF2B3A2E)), contentAlignment = Alignment.Center) {
                Text("${app.label} (Platzhalter)", color = Color.White)
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(LocalCarBottomInset.current).background(Color(0xFF6B4A2E)))
            }
            else -> Box(fill.background(Color(0xFF1E2A30)), contentAlignment = Alignment.Center) { Text(app.label, color = Color.White) }
        }
    }

    /** The keys the screen cuts off, and those under 10 mm without a larger one around them; of a keyboard's letters the smallest. */
    private fun keys(): List<String> {
        val least = car.dpi / 25.4f * 10f
        fun small(n: SemanticsNode) = minOf(n.size.width, n.size.height) < least - 1
        fun words(n: SemanticsNode): String = (n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()) ?: n.children.firstNotNullOfOrNull { words(it).ifEmpty { null } } ?: ""
        val all = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        val (letters, others) = all.partition { words(it).length == 1 }
        return (others + listOfNotNull(letters.minByOrNull { minOf(it.size.width, it.size.height) })).mapNotNull { n ->
            val seen = n.boundsInRoot
            val cut = seen.width < n.size.width - 1 || seen.height < n.size.height - 1
            val inLarger = generateSequence(n.parent) { it.parent }.any { it.config.getOrNull(SemanticsActions.OnClick) != null && !small(it) }
            val what = "\"${words(n)}\" ${n.size.width}x${n.size.height} px at ${n.positionInRoot.x.toInt()},${n.positionInRoot.y.toInt()}"
            when {
                cut -> "cut off (${seen.width.toInt()}x${seen.height.toInt()} seen) $what"
                small(n) && !inLarger -> "under 10 mm (%.1f) %s".format(java.util.Locale.ROOT, minOf(n.size.width, n.size.height) / (car.dpi / 25.4f), what)
                else -> null
            }
        }
    }

    /** The bar with all it can hold: a turn, a call, what plays, a message. */
    @Test fun bar() = shoot("leiste", setup = {
        screen = CarScreen.App(net.prototux.aare.host.CarRuntime.SETTINGS_ID)
        call = CarCall(false, "Anna", 0)
        phoneGuidance = net.prototux.aare.notify.PhoneGuidance("k", Sample.MAPS_PACKAGE, "Maps", "300 m", "Baumstraße", "", null,
            net.prototux.aare.notify.PhoneGuidance.Distance(300, "300", net.prototux.aare.notify.PhoneGuidance.DistanceUnit.METERS), "Baumstraße")
    })

    @Test fun areas() = shoot("bereiche", setup = { parkedForFilms = true }) { rule.onNode(said(AREAS)).performClick() }

    @Test fun cinema() {
        CinemaControls.keys.value = CinemaControls.Keys({}, {}, {}, {}, {})
        shoot("kino-leiste", setup = { parkedForFilms = true; screen = CarScreen.App(Sample.YOUTUBE) })
    }

    @Test fun splitMateNavi() = (listOf(50) + shares).forEach { shoot("teilung-mate-$it", it, setup = {}) }
    @Test fun splitTemplate() = (listOf(50) + shares).forEach { split(it, "vorlage", abrp.id) }
    @Test fun splitMaps() = (listOf(50) + shares).forEach { split(it, "maps", Sample.MAPS) }

    private fun split(share: Int, name: String, id: String, picture: String = "teilung-$name-$share", act: () -> Unit = {}) {
        val app = if (id == abrp.id) abrp.packageName else Sample.MAPS_PACKAGE
        context.getSharedPreferences("idmate_choice", Context.MODE_PRIVATE).edit().putString("navi", app).commit()
        shoot(picture, share, setup = { activeNavAppId = id; screen = CarScreen.App(id) }, act)
    }

    /** Mate Navi's panels on the whole screen and in half of it: a list with a place picked beside it, the sign's card. */
    @Test fun naviPanels() {
        for (share in listOf(null, 50)) {
            val where = if (share == null) "voll" else "halb"
            pick = true
            navi = FakeNaviSteps(context).apply { guide(); panel = NaviStep.Recent }
            shoot("navi-liste-und-ort-$where", share, setup = {})
            pick = false
            navi = FakeNaviSteps(context).apply { guide(); signCard = true }
            shoot("navi-schild-$where", share, setup = {})
        }
    }

    @Test fun keyboardNavi() {
        navi = FakeNaviSteps(context).apply { openSearch(Purpose.NEW) }
        for (share in listOf(null, 50)) shoot("tastatur-navi-${if (share == null) "voll" else "halb"}", share, setup = {})
    }

    @Test fun keyboardMusic() {
        search = true
        for (share in listOf(null, 50)) shoot("tastatur-musik-${if (share == null) "voll" else "halb"}", share, setup = { if (share == null) screen = CarScreen.App(Sample.SPOTIFY) })
    }

    @Test fun keyboardMaps() = shoot("tastatur-maps", setup = { screen = CarScreen.App(Sample.MAPS) }) { ProjectedInput.request("Hier suchen") }
    @Test fun keyboardMapsSplit() = split(50, "maps", Sample.MAPS, "tastatur-maps-halb") { ProjectedInput.request("Hier suchen") }
}

@Config(sdk = [36], qualifiers = "de-w800dp-h480dp-mdpi")
class ScreenMatrix800Preview : ScreenMatrix(CarMeasure(800, 480, 160), listOf(25, 33, 67, 75))
@Config(sdk = [36], qualifiers = "de-w1024dp-h600dp-mdpi")
class ScreenMatrix1024Preview : ScreenMatrix(CarMeasure(1024, 600, 160))
@Config(sdk = [36], qualifiers = "de-w1280dp-h720dp-mdpi")
class ScreenMatrix1280Preview : ScreenMatrix(CarMeasure(1280, 720, 160))
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class ScreenMatrixId7Preview : ScreenMatrix(ID7, listOf(25, 33, 67, 75))
@Config(sdk = [36], qualifiers = "de-w1920dp-h1080dp-mdpi")
class ScreenMatrix240Preview : ScreenMatrix(CarMeasure(1920, 1080, 240))
@Config(sdk = [36], qualifiers = "de-w2400dp-h900dp-mdpi")
class ScreenMatrixWidePreview : ScreenMatrix(CarMeasure(2400, 900, 183))
@Config(sdk = [36], qualifiers = "de-w1080dp-h1920dp-mdpi")
class ScreenMatrixTallPreview : ScreenMatrix(CarMeasure(1080, 1920, 183))
