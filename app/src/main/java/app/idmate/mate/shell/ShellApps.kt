// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SpaceDashboard
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import net.prototux.aare.ui.car.CarActions
import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarScreen
import net.prototux.aare.ui.car.CarUiState
import net.prototux.aare.ui.car.phoneFavourites
// The apps of the car screen's areas: the navigation and music apps there are, how often each was opened, the areas themselves.

/** How often each app was opened from this shell, kept across drives: the order of the app overview. */
internal class AppUsage(context: Context) {
    private val prefs = context.getSharedPreferences("idmate_usage", Context.MODE_PRIVATE)
    var version by mutableStateOf(0)
        private set

    fun of(id: String): Int = prefs.getInt(id, 0)

    fun count(id: String) {
        prefs.edit().putInt(id, of(id) + 1).apply()
        version++
    }
}
/**
 * One of several apps that can fill an area: offered above the area's tile in the switcher. [glyph]: not an app but
 * something to play or do (System L-147: a list heard last, "Aktuelle Ansicht speichern"), drawn with this sign.
 */
internal class Choice(val app: CarAppEntry, val selected: Boolean, val pinned: Boolean? = null, val togglePin: () -> Unit = {},
                     val draggable: Boolean = true, val glyph: ImageVector? = null, val pick: () -> Unit)
/**
 * An area of the switcher. [choices] always stand above its tile (the apps pinned beside the default one);
 * [all] every app that can fill the area; a swipe up on the tile shows the pinned ones, or all of them.
 */
internal class Area(
    val icon: ImageVector, val label: String, val selected: Boolean,
    val choices: List<Choice> = emptyList(), val all: List<Choice> = emptyList(),
    /** The logo of the app filling the area (music: the service in use, O95), shown instead of [icon] when known. */
    val logo: Bitmap? = null,
    /** A tap shows the list above the tile instead of opening something (the saved views). */
    val tapShowsList: Boolean = false,
    /** The app a long press takes in the hand, to lay it into a split (the navigation's or the music's). */
    val dragApp: CarAppEntry? = null,
    /** A second half of the tile with its own tap (System L-094: messenger | phone); the swipe up then shows [people]. */
    val half: Area? = null,
    /** People to call from the swipe up of a split tile: name and the call. */
    val people: List<Pair<String, () -> Unit>> = emptyList(),
    /** System L-147 V5: a count at the sign (the messages not read yet), also while the navigation is in front. */
    val badge: Int = 0,
    /** System L-147 V4: a dot at the sign (a new version of Mate waits). */
    val dot: Boolean = false,
    /** System L-147 V3: what can be played at once, below the apps of the swipe up (the lists of Mate Musik heard last). */
    val lists: List<Choice> = emptyList(),
    val open: () -> Unit,
) {
    /** The same area as the switcher shows it: nothing is selected while the app overview is in front. */
    fun shownIn(overview: Boolean): Area = if (!overview) this else Area(icon, label, false, choices, all, logo, tapShowsList, dragApp,
        half?.shownIn(true), people, badge, dot, lists, open)
}
/** An app held in the hand from the switcher (18.11.2026): where it is, in the shell's own coordinates. */
internal class AppDrag(val start: (CarAppEntry, Offset) -> Unit, val move: (Offset) -> Unit, val end: () -> Unit, val cancel: () -> Unit)
/** A long press takes [app] in the hand; then it follows the finger until let go. */
internal fun Modifier.dragApp(app: CarAppEntry?, h: AppDrag?): Modifier = if (app == null || h == null) this else composed {
    var origin by remember { mutableStateOf(Offset.Zero) }
    this.onGloballyPositioned { origin = it.positionInRoot() }
        .pointerInput(app.id) {
            detectDragGesturesAfterLongPress(
                onDragStart = { h.start(app, origin + it) }, onDragEnd = h.end, onDragCancel = h.cancel,
            ) { c, d -> c.consume(); h.move(d) }
        }
}
/** Which app fills the navigation and the music area when several are installed; kept across drives. */
internal class AreaChoice(context: Context) {
    private val prefs = context.getSharedPreferences("idmate_choice", Context.MODE_PRIVATE)
    var navi by mutableStateOf(prefs.getString("navi", null))
        private set
    var music by mutableStateOf(prefs.getString("music", null))
        private set

    // The same choice can be made in the app on the phone (ui/MainActivity.kt): what changes there shows here at once.
    private val watch = android.content.SharedPreferences.OnSharedPreferenceChangeListener { p, _ ->
        navi = p.getString("navi", null)
        music = p.getString("music", null)
        extras = p.getStringSet("music_extra", emptySet())?.toSet() ?: emptySet()
    }

    init { prefs.registerOnSharedPreferenceChangeListener(watch) }

    fun pickNavi(pkg: String) {
        navi = pkg
        prefs.edit().putString("navi", pkg).apply()
    }

    /** The music app that played last, kept across restarts (B8): the music button opens it when nothing plays now. */
    var lastPlayed by mutableStateOf(prefs.getString("music_last", null))
        private set

    fun played(pkg: String) {
        if (pkg == lastPlayed) return
        lastPlayed = pkg
        prefs.edit().putString("music_last", pkg).apply()
    }

    fun pickMusic(pkg: String) {
        music = pkg
        prefs.edit().putString("music", pkg).apply()
    }

    /** The apps shown beside the default music app at all times: an audio book app, a podcast app. */
    var extras by mutableStateOf<Set<String>>(prefs.getStringSet("music_extra", emptySet())?.toSet() ?: emptySet())
        private set

    fun toggleExtra(pkg: String) {
        extras = if (pkg in extras) extras - pkg else extras + pkg
        prefs.edit().putStringSet("music_extra", HashSet(extras)).apply()
    }
}
/**
 * What can fill the navigation area: the navigation apps with a car screen of their own and, of the phone apps
 * allowed onto the car screen, the map apps (Google Maps has no car screen for other hosts than Google's).
 */
internal fun naviApps(state: CarUiState, pm: android.content.pm.PackageManager): List<CarAppEntry> = state.apps.filter {
    it.packageName != GOOGLE_AUTO_PACKAGE && it.packageName != IDMATE_PACKAGE && !isDash(it) && when (it.kind) {
        CarAppKind.NAVIGATION, CarAppKind.PROJECTED, CarAppKind.MATE_NAVI -> true
        CarAppKind.STANDALONE -> runCatching {
            pm.getApplicationInfo(it.packageName, 0).category == android.content.pm.ApplicationInfo.CATEGORY_MAPS
        }.getOrDefault(false)
        else -> false
    }
}
/**
 * The app of the navigation area: the one chosen, else Google Maps, else ABRP when installed, else any other - among the apps that
 * take this host. An app that refused it (HostRejections) is stepped over while another one works.
 */
internal fun naviApp(list: List<CarAppEntry>, choice: AreaChoice): CarAppEntry? {
    val refused = net.prototux.aare.host.HostRejections.packages
    val working = list.filter { it.packageName !in refused }.ifEmpty { list }
    return working.firstOrNull { it.packageName == choice.navi } ?: working.firstOrNull { it.packageName == GOOGLE_MAPS_PACKAGE }
        ?: working.firstOrNull { it.packageName == ABRP_PACKAGE } ?: working.firstOrNull()
}
/**
 * What can fill the music area: the media apps, the built-in music (the own Plex server, package [own]) first.
 * A music app may come with a car screen of its own (Spotify, YouTube Music) and is then listed as a car app, not
 * as a media app: it still belongs here - told by the media service it offers besides.
 */
internal fun musicApps(state: CarUiState, own: String, pm: android.content.pm.PackageManager): List<CarAppEntry> =
    state.apps.filter {
        it.packageName !in NO_MUSIC_PACKAGES &&
            (it.kind == CarAppKind.MEDIA || it.kind == CarAppKind.TEMPLATED && offersMedia(pm, it.packageName))
    }.distinctBy { it.packageName }.map { app ->
        // A car screen's entry carries the name of its service ("SETTINGS" for YouTube Music): here the app's own name counts.
        if (app.kind != CarAppKind.TEMPLATED) app else {
            val name = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(app.packageName, 0)).toString() }.getOrNull()
            if (name.isNullOrBlank() || name == app.label) app else CarAppEntry(app.id, app.packageName, name, app.icon, app.kind)
        }
    }.sortedByDescending { it.packageName == own }
private val mediaOffer = HashMap<String, Boolean>()
/** Whether [pkg] has a media browser or media library service (asked once per package). */
private fun offersMedia(pm: android.content.pm.PackageManager, pkg: String): Boolean = mediaOffer.getOrPut(pkg) {
    listOf("android.media.browse.MediaBrowserService", "androidx.media3.session.MediaLibraryService").any { action ->
        runCatching { pm.queryIntentServices(android.content.Intent(action).setPackage(pkg), 0).isNotEmpty() }.getOrDefault(false)
    }
}
/** The areas this shell draws itself, not an app's screen. */
internal enum class Inner { MESSAGES, CINEMA_MISSING, CINEMA }
/**
 * The areas of this style, in their fixed order: dashboard, navigation, music, messages.
 * The dashboard is the IDmate car app when installed (AARE's own dashboard otherwise) and music is the
 * media app in use; navigation and messages are drawn by this shell. Music is left out without a media app.
 */
@Composable
internal fun areas(
    state: CarUiState, actions: CarActions, open: (CarAppEntry) -> Unit, inner: Inner?,
    naviList: List<CarAppEntry>, musicList: List<CarAppEntry>, choice: AreaChoice, show: (Inner?) -> Unit,
): List<Area> {
    val shown = if (inner == null) (state.screen as? CarScreen.App)?.appId else null
    val idmate = state.apps.firstOrNull { isDash(it) }
    // Music: the default app chosen in the switcher, IDmate Musik without a choice.
    val media = musicList.firstOrNull { it.packageName == choice.music } ?: musicList.firstOrNull()
    val out = ArrayList<Area>(5)
    // The dashboard is the start view: the IDmate app when installed (see IdmateShell), AARE's own otherwise.
    out += Area(Icons.Rounded.SpaceDashboard, stringResource(R.string.idmate_tab_dashboard),
        inner == null && (if (idmate != null) shown == idmate.id else state.screen == CarScreen.Dashboard)) {
        show(null)
        if (idmate != null) open(idmate) else actions.goHome()
    }
    // Navigation: the chosen navigation app; Mate Navi is built in, so the area is there without any other one.
    val navi = naviApp(naviList, choice)
    // One navigation app wins. With several installed, a swipe up on the tile shows the choice.
    val naviAll = if (naviList.size < 2) emptyList() else naviList.map { app ->
        Choice(app, app.id == navi?.id) { choice.pickNavi(app.packageName); open(app) }
    }
    if (navi != null) out += Area(Icons.Rounded.Navigation, stringResource(R.string.idmate_tab_navigation), naviList.any { it.id == shown }, all = naviAll, dragApp = navi) { open(navi) }
    // Music has one default app too, and beside it the apps pinned in the large choice (audio books, podcasts).
    val musicPinned = musicList.filter { it.id != media?.id && it.packageName in choice.extras }.map { app ->
        Choice(app, shown == app.id) { open(app) }
    }.let { pinned ->
        // the service in use stands with the others (O95): no app of the row seems to be missing
        if (pinned.isEmpty() || media == null) pinned else listOf(Choice(media, shown == media.id) { open(media) }) + pinned
    }
    // Its logo on the tile and the area button: the music app in front, else the one playing, else the default.
    // One source for logo and tap (B8): in front, playing now, played last (kept across restarts), the default.
    val playingNow = musicList.firstOrNull { it.id == state.activeMediaAppId }
    if (playingNow != null && state.nowPlaying?.playing == true) choice.played(playingNow.packageName)
    val musicNow = musicList.firstOrNull { it.id == shown } ?: playingNow
        ?: musicList.firstOrNull { it.packageName == choice.lastPlayed } ?: media
    val musicAll = if (musicList.size < 2) emptyList() else musicList.map { app ->
        Choice(app, app.id == media?.id, pinned = app.packageName in choice.extras, togglePin = { choice.toggleExtra(app.packageName) }) {
            choice.pickMusic(app.packageName); open(app)
        }
    }
    if (media != null) out += Area(Icons.Rounded.MusicNote, stringResource(R.string.idmate_tab_music), musicList.any { it.id == shown }, musicPinned, musicAll, musicNow?.icon,
        dragApp = musicNow ?: media, lists = recentLists(musicList, open)) { open(musicNow ?: media) }
    // System L-094 (22.11.2026: "den Button Messenger teilen in Messenger und Telefon, damit ich nicht jedes Mal auf Apps
    // gehen muss … Wenn ich dann nach oben wische … zeigt er mir meine Favoriten an. Maria, anrufen"): one tile, two halves
    val ctx = LocalContext.current
    val phoneApp = state.apps.firstOrNull { it.kind == CarAppKind.PHONE }
    // read off the main thread, and only with the rights to read them (a missing right left the list empty unseen)
    val people by androidx.compose.runtime.produceState(emptyList<Pair<String, String>>(), phoneApp != null) {
        val allowed = listOf(android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.READ_CALL_LOG)
            .any { ctx.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
        value = if (phoneApp == null || !allowed) emptyList()
            else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { phoneFavourites(ctx) }
    }
    // System L-147 V5: the messages not read yet counted on the tile - the bar hides its sign while the navigation is in front
    out += Area(Icons.Rounded.Chat, stringResource(R.string.idmate_tab_messages), inner == Inner.MESSAGES,
        half = phoneApp?.let { p -> Area(Icons.Rounded.Call, stringResource(R.string.idmate_tab_phone), shown == p.id) { show(null); open(p) } },
        people = people.map { (name, number) -> name to { actions.placeCall(number) } }, badge = state.unseen) { show(Inner.MESSAGES) }
    // Kino (18.11.2026: "dass ich die YouTube-App dann quasi einfasse in das Mate-System"): the phone apps allowed onto the
    // car screen that are no map apps - shown only while the car stands parked for sure (ParkedGate, CarRuntime)
    val pm = LocalContext.current.packageManager
    val cinema = state.apps.filter { it.kind == CarAppKind.STANDALONE && !DrivingApps.allowed(it.packageName) && runCatching {
        pm.getApplicationInfo(it.packageName, 0).category != android.content.pm.ApplicationInfo.CATEGORY_MAPS }.getOrDefault(true) }
    // the tile only while the car stands parked for sure (18.11.2026: "Der Bereich Kino, der sollte nur im Stand angezeigt
    // werden, wenn alle Bedingungen erfüllt sind")
    // parked, but no app can come (Shizuku not started, 19.11.2026): the area all the same, saying why
    val available = net.prototux.aare.launch.AppLauncher.available()
    // System L-141: the developer's switch counts as parked here
    val films = state.parkedForFilms || state.filmsFree
    val missing = cinema.isEmpty() && films && state.cinemaMissing != null && !available
    if (missing)
        out += Area(Icons.Rounded.Movie, stringResource(R.string.cinema_title), inner == Inner.CINEMA_MISSING) { show(Inner.CINEMA_MISSING) }
    // parked and a way to show phone apps there: the cinema's app menu (any app of the tablet, the chosen ones first)
    val canShow = cinema.isNotEmpty() || (films && state.cinemaMissing == null) || available
    if (films && canShow && !missing)
        out += Area(Icons.Rounded.Movie, stringResource(R.string.cinema_title), inner == Inner.CINEMA || cinema.any { it.id == shown }) { show(Inner.CINEMA) }
    return out
}
/**
 * System L-147 V3: the playlists and albums of Mate Musik heard last, to play again with one tap from the swipe up on the
 * audio tile (three taps instead of six). Only with Mate Musik among the music apps; other apps tell nothing reliable.
 */
@Composable
private fun recentLists(musicList: List<CarAppEntry>, open: (CarAppEntry) -> Unit): List<Choice> {
    val ctx = LocalContext.current
    val own = musicList.firstOrNull { it.packageName == ctx.packageName } ?: return emptyList()
    val recent by app.idmate.mate.music.MusicRecent.lists(ctx).collectAsState()
    return recent.take(app.idmate.mate.music.MusicRecent.SHOWN).map { item ->
        Choice(CarAppEntry("list:" + item.id, own.packageName, item.title, null, CarAppKind.MEDIA), false, draggable = false,
            glyph = if (item.album) Icons.Rounded.Album else Icons.AutoMirrored.Rounded.QueueMusic) {
            app.idmate.mate.music.MusicRecent.play(ctx, item) { open(own) }
        }
    }
}
/**
 * System L-147 V1 (06.12.2026: "jede Bedienung in höchstens 3–5 Taps"): the car's settings and Mate EQ ("Klang") as fixed
 * tiles after "Apps" - every setting in the car three taps away, not on a page of the overview sorted by use. Both stay
 * in the app overview too. V4: the settings' tile carries a dot while a new version of Mate waits.
 */
@Composable
internal fun toolAreas(state: CarUiState, open: (CarAppEntry) -> Unit, inner: Inner?): List<Area> {
    val shown = if (inner == null) (state.screen as? CarScreen.App)?.appId else null
    val update by app.idmate.mate.update.AppUpdater.state.collectAsState()
    val out = ArrayList<Area>(2)
    state.apps.firstOrNull { it.kind == CarAppKind.SETTINGS }?.let { s ->
        out += Area(Icons.Rounded.Settings, stringResource(R.string.setup_app_entry_settings), shown == s.id,
            dot = update is app.idmate.mate.update.AppUpdater.State.Available) { open(s) }
    }
    state.apps.firstOrNull { it.kind == CarAppKind.MATE_EQ }?.let { eq ->
        out += Area(Icons.Rounded.Equalizer, stringResource(R.string.mate_page_sound), shown == eq.id) { open(eq) }
    }
    return out
}
