// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.SpaceDashboard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.carlink.ProjectedInput
import app.idmate.mate.dash.NoticeOverlay
import app.idmate.mate.debug.ShellDebug
import app.idmate.mate.navi.charge.ChargeAsk
import app.idmate.mate.navi.charge.ChargeAskCard
import app.idmate.mate.navi.route.LocalNaviShare
import app.idmate.mate.speech.VoiceAssistant
import app.idmate.mate.theme.Mate
import kotlinx.coroutines.delay
import net.prototux.aare.R
import net.prototux.aare.ui.car.CarActions
import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarScreen
import net.prototux.aare.ui.car.CarUiState
import net.prototux.aare.ui.car.CinemaControls
import net.prototux.aare.ui.car.LocalCinemaMenu
import net.prototux.aare.ui.car.TitleLine
/**
 * The car screen in the IDmate style (the only one since E-044): the apps get the whole display. The
 * controls float over the content in the bottom corner next to the driver, on a patch dimmed to
 * 70 % so that they stay readable over any app: the voice button, one button that names the area
 * in front and opens the switcher, the time and the phone's status. With the driver on the right
 * the patch sits in the right corner and its order is mirrored.
 *
 * The switcher ("Bereiche") shows the areas (dashboard, navigation, audio, messenger, cinema) and the entry to the app
 * overview as tiles above the controls. An area only shows when there is something behind it; the
 * dashboard opens Mate's dashboard (AARE's own start view is taken out, System L-135).
 *
 * The app overview shows the apps as coloured tiles with their names, nothing else: no filter, no
 * versions. The most used come first, what is rarely used moves to the pages behind by itself.
 */
@Composable
internal fun IdmateShell(
    state: CarUiState,
    actions: CarActions,
    appContent: @Composable (CarAppEntry, Modifier) -> Unit,
    overlay: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    remember { Mate.init(context) }
    val usage = remember { AppUsage(context) }
    val choice = remember { AreaChoice(context) }
    // Combustion car (O99): no dashboard area, the start goes to navigation
    val combustion by produceCombustion(context)
    // state.apps is one list that fills while the apps are found: read it anew, never remembered by its instance.
    val naviList = naviApps(state, context.packageManager)
    val musicList = musicApps(state, context.packageName, context.packageManager)
    var switcher by remember { mutableStateOf(false) }
    // The areas this shell draws itself (see Inner); null = whatever state.screen says.
    var inner by remember { mutableStateOf<Inner?>(null) }
    // the cinema: the app shown in it (null: its app menu)
    var cinemaApp by remember { mutableStateOf<CarAppEntry?>(null) }
    // Split screen: navigation beside what is playing. Which side and how wide is remembered for the drive.
    // System L-115 (27.11.2026: "wenn er sich die Split-Screen-Einstellungen speichern würde und man die nicht jedes Mal neu
    // einstellen braucht"): whether it is on and which app lies beside are kept too - another app opened for a while (Claude)
    // hides it, going back to the navigation brings it back; only switching it off ends it
    val splitKept = remember { context.getSharedPreferences("mate_split", android.content.Context.MODE_PRIVATE) }
    // System L-136 (04.12.2026: "Wenn Mate startet, steht das Bedienfeld auf Dashboard. Stimmt allerdings gar nicht, weil er
    // startet mit Navigation im Splitscreen-Modus mit Audio"): the split kept from the last drive was drawn from the first
    // moment while the dashboard was the app in front. Now the start is the dashboard for real; the kept split comes with
    // the first drive (below), or with the navigation opened by hand.
    var split by remember { mutableStateOf(false) }
    // the driver chose a screen himself since the car connected: the start is over, nothing changes it by itself
    var touched by remember { mutableStateOf(false) }
    var naviRightState by remember { mutableStateOf<Boolean?>(null) }
    // the navigation's share of the width (18.11.2026: "Die Splitansicht sollte auch 1/3, 1/4 beherrschen"), kept on the device
    val splitPrefs = remember { context.getSharedPreferences("mate_split", android.content.Context.MODE_PRIVATE) }
    var naviShare by remember { mutableStateOf(splitPrefs.getFloat("navi_share", 0.5f)) }
    // which side the navigation is on, kept as well
    val naviRight = naviRightState ?: splitPrefs.getBoolean("navi_right", true)
    fun swapSides() { naviRightState = !naviRight; splitPrefs.edit().putBoolean("navi_right", !naviRight).apply() }
    // System L-142: the cinema's field beside the areas - its share of the width and its side (the passenger's at first), kept
    var cinemaShare by remember { mutableStateOf(cinemaShare(splitPrefs.getFloat("cinema_share", CINEMA_SHARE))) }
    var cinemaRightState by remember { mutableStateOf<Boolean?>(null) }
    val cinemaRight = cinemaRightState ?: splitPrefs.getBoolean("cinema_right", !state.driverOnRight)

    // the saved view called last from the switcher, marked in its list
    var lastView by remember { mutableStateOf<String?>(null) }
    // a fault was marked: the card that takes its description (18.11.2026)
    var faultNote by remember { mutableStateOf(false) }
    // the music app of the split, when one was laid in or a view named one (else what plays); kept on the device (L-115)
    var splitMusic by remember { mutableStateOf(splitKept.getString("split_music", null)) }
    // System I-176: the navigation app opened last - the split shows this one, not always the chosen one
    var splitNavi by remember { mutableStateOf<String?>(null) }
    // it belongs to the split it was laid into: once that is switched off, the next split shows what plays again (it kept
    // the app of an earlier split or view beside the navigation, whatever was playing by then) - another app opened for a
    // while is no switching off
    fun keepSplit(on: Boolean) {
        split = on
        if (!on) splitMusic = null
        splitKept.edit().putBoolean("split_on", on).apply { if (on) putString("split_music", splitMusic) else remove("split_music") }.apply()
    }
    // an app in the hand (18.11.2026: "mit langem Druck auf eine App greift man die und zieht sie nach links oder rechts")
    var dragged by remember { mutableStateOf<CarAppEntry?>(null) }
    var dragAt by remember { mutableStateOf(Offset.Zero) }
    var shellOrigin by remember { mutableStateOf(Offset.Zero) }
    val settingsAnim = remember { net.prototux.aare.Settings(context) }
    var applyView: (MateViews.View) -> Unit = {}
    // The card of a call that is on: shown only when asked for (the green sign in the controls).
    var callOpen by remember { mutableStateOf(false) }
    if (state.call == null && callOpen) callOpen = false
    // The media screen's search and now-playing buttons sit in this shell's controls, at the driver's corner.
    androidx.compose.runtime.DisposableEffect(Unit) {
        net.prototux.aare.media.MediaControls.hosted = true
        onDispose { net.prototux.aare.media.MediaControls.hosted = false; net.prototux.aare.media.MediaControls.split = false }
    }
    val open: (CarAppEntry) -> Unit = { app ->
        usage.count(app.id)
        touched = true
        // L-136: the area in front, kept for the next start while driving
        (if (naviList.any { it.id == app.id }) "navi" else if (musicList.any { it.id == app.id }) "music" else if (isDash(app)) "dash" else null)
            ?.let { splitKept.edit().putString("front", it).apply() }
        switcher = false
        // L-115: back to the navigation with the split kept on: the split again; any other app hides it for now.
        // System I-154 (29.11.2026: "beim Drücken des Dashboards komme ich nicht auf das Dashboard. Er öffnet es einfach
        // nicht"): the dashboard is a car app of the projected kind as well - it brought the split back instead of itself;
        // only an app of the navigation list does now
        split = splitAgain(splitKept.getBoolean("split_on", false), app, naviList)
        if (naviList.any { it.id == app.id }) splitNavi = app.id
        if (split) android.util.Log.i("IdmateShell", "split again: ${app.label} beside the music")
        inner = null
        actions.openApp(app)
    }
    MaterialTheme(colorScheme = remember(Mate.accent, Mate.night) { idmateColors() }, typography = MaterialTheme.typography) {
        // Text without a colour of its own takes the content colour: light, as everything here is on dark.
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Mate.text) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Ink).then(modifier).onGloballyPositioned { shellOrigin = it.positionInRoot() }
            // System L-124, L-125: any touch on the car's screen (the app, its black edges, the controls) brings the cinema's
            // controls back - watched before anyone takes it, nothing taken from it
            .pointerInput(Unit) { awaitPointerEventScope { while (true) {
                awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                if (CinemaControls.keys.value != null) CinemaControls.touched() } } }) {
            val anim = remember(switcher, split, dragged) { settingsAnim.carAnimations }
            val idmate = state.apps.firstOrNull { isDash(it) }
            // One dashboard, not two: wherever AARE would show its own start view, the IDmate app comes up instead.
            val atStart = inner == null && state.screen == CarScreen.Dashboard
            // the navigation app is keyed as well: state.apps may still be empty when the car connects
            val startNaviApp = naviApp(naviList, choice)
            LaunchedEffect(atStart, idmate?.id, combustion, startNaviApp?.id) {
                if (!atStart) return@LaunchedEffect
                if (combustion) startNaviApp?.let { actions.openApp(it) }
                else if (idmate != null) actions.openApp(idmate)
            }
            // The navigation app in front refused this host: the next one that works takes its place by itself.
            val refused = net.prototux.aare.host.HostRejections.packages
            val front = (state.screen as? CarScreen.App)?.let { state.app(it.appId) }
            val instead = if (inner == null && front != null && front.packageName in refused && naviList.any { it.id == front.id })
                naviApp(naviList, choice)?.takeIf { it.packageName !in refused } else null
            LaunchedEffect(instead?.id) { instead?.let { actions.openApp(it) } }
            val areas = areas(state, actions, open, inner, naviList, musicList, choice) { inner = it; switcher = false; split = false; touched = true }
                .let { all -> if (combustion) all.filter { it.icon != Icons.Rounded.SpaceDashboard } else all }
            val player = splitMusic?.let { id -> musicList.firstOrNull { it.id == id } }
                ?: state.app(state.activeMediaAppId)?.takeIf { it.packageName != GOOGLE_AUTO_PACKAGE }
                ?: musicList.firstOrNull()
            // System L-142: the cinema's picture in its field beside the area - the area keeps clear of it
            val cinemaPane = state.filmsFree && cinemaApp != null && inner != Inner.CINEMA
            // System I-178 (06.12.2026: "Jetzt habe ich quasi den Music Player und den Kinomodus, was keinen Sinn macht, weil
            // ich nicht ein YouTube-Video gucke und gleichzeitig Musik höre"): the picture's field takes the music's place -
            // no split while it shows; the split kept on is back when the cinema's app is closed
            val splitOn = split && player != null && !cinemaPane
            androidx.compose.runtime.SideEffect { net.prototux.aare.media.MediaControls.split = splitOn }
            val overview = inner == null && state.screen == CarScreen.Launcher
            // Saved view (O6): once per connection, the area it names comes to the front, after the dashboard has started.
            // System L-136 ("im Stand, wenn das Auto im Park ist, dass wir dann im Dashboard sind und in der Fahrt, dass wir
            // dann auf unseren Standard-Screen wechseln"): parked, the start stays the dashboard; with the first drive - or at
            // once when the car connects while driving - the screen of the saved view comes, without one the screen of the
            // last drive (the split kept, else the area last in front). Not once the driver chose a screen himself.
            val startView = remember { MateViews(context).active }
            val startKept = remember { if (splitKept.getBoolean("split_on", false)) MateViews.START_SPLIT else when (splitKept.getString("front", null)) {
                "navi" -> MateViews.START_NAVI; "music" -> MateViews.START_MUSIC; else -> MateViews.START_DASHBOARD } }
            val startWith = startView?.start ?: startKept
            var started by remember { mutableStateOf(startWith == MateViews.START_DASHBOARD) }
            val startNavi = naviApp(naviList, choice)
            val startMusic = musicList.firstOrNull { it.packageName == choice.music } ?: musicList.firstOrNull()
            applyView = { v ->
                MateViews(context).apply(v)
                v.navi?.let { choice.pickNavi(it) }
                val navi = naviList.firstOrNull { it.packageName == v.navi } ?: naviApp(naviList, choice)
                val music = musicList.firstOrNull { it.packageName == v.music } ?: startMusic
                android.util.Log.i("IdmateShell", "view from bar: ${v.name} -> ${v.start}")
                when (v.start) {
                    MateViews.START_NAVI -> navi?.let(open)
                    MateViews.START_MUSIC -> music?.let(open)
                    MateViews.START_MESSAGES -> { inner = Inner.MESSAGES; split = false }
                    MateViews.START_SPLIT -> {
                        // the music app first, so it is the one playing beside; then the navigation in front, split
                        music?.let { actions.openApp(it); splitMusic = it.id }
                        naviShare = v.share; naviRightState = v.naviRight
                        navi?.let(open); keepSplit(true)
                    }
                    else -> { inner = null; split = false; idmate?.let { actions.openApp(it) } ?: actions.goHome() }
                }
            }
            val startReady = when (startWith) {
                MateViews.START_NAVI -> startNavi != null
                MateViews.START_MUSIC -> startMusic != null
                MateViews.START_SPLIT -> startNavi != null && player != null
                else -> true
            }
            LaunchedEffect(startReady, started, state.carDriving, touched) {
                if (started || touched || !startReady || !state.carDriving) return@LaunchedEffect
                kotlinx.coroutines.delay(1200)
                if (started || touched) return@LaunchedEffect
                started = true
                when (startWith) {
                    MateViews.START_NAVI -> startNavi?.let(open)
                    MateViews.START_MUSIC -> startMusic?.let(open)
                    MateViews.START_MESSAGES -> { inner = Inner.MESSAGES }
                    // a saved view names its music app; the split of the last drive keeps its own (splitMusic)
                    MateViews.START_SPLIT -> { if (startView != null) startMusic?.let { actions.openApp(it) }; startNavi?.let(open); keepSplit(true) }
                }
                net.prototux.aare.DiagLog.add("start screen: driving - ${startView?.name ?: "the screen of the last drive"} -> $startWith")
            }
            val side = if (state.driverOnRight) Alignment.BottomEnd else Alignment.BottomStart
            // The content has the whole display; nothing is reserved for a bar.
            BoxWithConstraints(Modifier.fillMaxSize()) {
            val cinemaRoom = if (cinemaPane) cinemaRoom(maxWidth, cinemaShare) else 0.dp
            Box(Modifier.fillMaxSize().padding(start = if (cinemaRight) 0.dp else cinemaRoom, end = if (cinemaRight) cinemaRoom else 0.dp)) {
            androidx.compose.runtime.CompositionLocalProvider(LocalNaviShare provides if (cinemaPane) 1f - cinemaShare else 1f) {
            if (splitOn && player != null) {
                val clear = ControlsHeight + ControlsMargin * 2
                val music: @Composable (Modifier) -> Unit = { m ->
                    // 18.11.2026 (split views tested at every share): the controls reach into the music pane on the far side
                    // as well when the navigation is narrow - the music always keeps clear of them
                    Box(m.fillMaxHeight()) { appContent(player, Modifier.fillMaxSize().padding(bottom = clear)) }
                }
                // System I-176 (06.12.2026: "dann zuckt es quasi nur einmal. Er sagt, die App wäre offen ... aber sie ist nicht
                // offen, zumindest nicht im Vordergrund"): a second navigation app brought the split back (I-154), the split
                // drew the chosen one all the same - the one opened last is drawn now
                val naviEntry = splitNaviEntry(splitNavi, naviList, naviApp(naviList, choice))
                val navi: @Composable (Modifier) -> Unit = { m ->
                    Box(m.fillMaxHeight().clip(RoundedCornerShape(0.dp))) {
                        // 18.11.2026 ("Die Navigation ist in der Split-Ansicht hinter dem Bedienfeld"): the navigation is told
                        // what the controls cover, as on the full screen - its panels stay above them
                        androidx.compose.runtime.CompositionLocalProvider(
                            net.prototux.aare.host.templates.LocalCarBottomInset provides clear,
                            LocalNaviShare provides naviShare,
                        ) {
                            if (naviEntry != null) appContent(naviEntry, Modifier.fillMaxSize())
                        }
                    }
                }
                // animated (switchable): a new split opens from the navigation's full width, a new share glides there
                // 18.11.2026 ("andere Apps, z. B. Google Navi, brauchen mindestens eine 2/3-Ansicht"): a navigation app that is
                // not Mate's own gets two thirds at least - its own layout is made for a wide screen. The music pane is drawn by
                // Mate for every music app, so it may be narrow.
                val minShare = if (naviEntry != null && naviEntry.kind != CarAppKind.MATE_NAVI) FOREIGN_MIN_SHARE else 0.2f
                val target = naviShare.coerceIn(minShare, 0.8f)
                val glide by androidx.compose.animation.core.animateFloatAsState(target,
                    if (anim) androidx.compose.animation.core.tween(380) else androidx.compose.animation.core.snap(), label = "share")
                val open01 = remember { androidx.compose.animation.core.Animatable(if (anim) 0f else 1f) }
                LaunchedEffect(Unit) { if (anim) open01.animateTo(1f, androidx.compose.animation.core.tween(450)) else open01.snapTo(1f) }
                val share = (1f + (glide - 1f) * open01.value).coerceIn(0.001f, 0.999f)
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    // 18.11.2026 ("Der Ziehbalken kann schmaler dargestellt werden, die Hitbox kann gleich bleiben"): a narrow
                    // gap between the panes; the bar to touch lies over it as wide as before
                    val leftShare = if (naviRight) 1f - share else share
                    val leftW = (maxWidth - SplitGap) * leftShare
                    Row(Modifier.fillMaxSize()) {
                        if (naviRight) music(Modifier.weight(1f - share)) else navi(Modifier.weight(share))
                        Box(Modifier.fillMaxHeight().width(SplitGap).background(Ink))
                        if (naviRight) navi(Modifier.weight(share)) else music(Modifier.weight(1f - share))
                    }
                    // 18.11.2026 ("Sollte eigentlich der Verschiebe-Slider funktionieren, dass der das live verschiebt, wenn man's
                    // anfasst und greift, dass man dann jede Stufe direkt festlegen kann. Da müssen sich die Apps ja nicht sofort
                    // ändern, aber vielleicht wieder dieses Overlay mit den türkisen Flächen wie beim App-Reinschieben"): the bar
                    // taken (held or drawn) shows both areas as they would be, at the step nearest to the finger; let go, the
                    // split takes that share - the apps change once, then
                    var grabAt by remember { mutableStateOf<Float?>(null) }
                    val widthPx = constraints.maxWidth.toFloat()
                    val barPx = with(androidx.compose.ui.platform.LocalDensity.current) { (leftW + SplitGap / 2).toPx() }
                    fun shareAt(x: Float): Float {
                        val left = (x / widthPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val want = if (naviRight) 1f - left else left
                        return SHARES.filter { it >= minShare - 0.01f }.minByOrNull { kotlin.math.abs(it - want) } ?: target
                    }
                    grabAt?.let { x ->
                        SplitPreview(shareAt(x), naviRight, naviEntry?.label ?: stringResource(R.string.idmate_tab_navigation), player.label, anim)
                    }
                    SplitBar(Modifier.offset(x = leftW + SplitGap / 2 - SplitTouch / 2), swap = { swapSides() },
                        grab = { grabAt = barPx }, move = { dx -> grabAt = grabAt?.plus(dx) },
                        letGo = { take ->
                            val x = grabAt
                            grabAt = null
                            if (take && x != null) { val s = shareAt(x); naviShare = s; splitPrefs.edit().putFloat("navi_share", s).apply() }
                        })
                }
            } else Box(Modifier.fillMaxSize()) {
                when (inner) {
                    Inner.MESSAGES -> Partners(state)
                    // parked, but no phone app can be shown: why, and what to do
                    Inner.CINEMA_MISSING -> Box(Modifier.fillMaxSize().padding(bottom = ControlsHeight + ControlsMargin * 2), contentAlignment = Alignment.Center) {
                        Column(Modifier.widthIn(max = 720.dp).clip(RoundedCornerShape(24.dp)).background(Mate.cardSolid).padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.Movie, null, tint = Teal, modifier = Modifier.size(48.dp))
                            Spacer(Modifier.height(16.dp))
                            Text(stringResource(R.string.cinema_title), color = Mate.text, fontSize = Mate.title, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(state.cinemaMissing ?: "", color = TextDim, fontSize = Mate.body, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                    Inner.CINEMA -> {
                        val pm = LocalContext.current.packageManager
                        // the apps allowed for the drive (Claude, System L-114) are no films: in the Apps, not in the cinema
                        val chosen = state.apps.filter { it.kind == CarAppKind.STANDALONE && !DrivingApps.allowed(it.packageName) && runCatching {
                            pm.getApplicationInfo(it.packageName, 0).category != android.content.pm.ApplicationInfo.CATEGORY_MAPS }.getOrDefault(true) }
                        val app = cinemaApp
                        if (app == null || !(state.parkedForFilms || state.filmsFree)) CinemaMenu(chosen) { cinemaApp = it }
                        // System L-141: with the developer's switch the app lives in one place over all areas (CinemaFloat, below)
                        else if (state.filmsFree) Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black))
                        else androidx.compose.runtime.CompositionLocalProvider(LocalCinemaMenu provides { cinemaApp = null }) {
                            androidx.compose.runtime.key(app.packageName) { appContent(app, Modifier.fillMaxSize()) }
                        }
                    }
                    null -> when (val screen = state.screen) {
                        // With the IDmate app installed its dashboard is the start view; it opens by itself (below).
                        // System L-135 (04.12.2026: "Wenn Mate startet, dann öffnet zuerst immer die AARE-Standardoberfläche ...
                        // Und dann lädt erst die Mate-Oberfläche"): AARE's own start view showed for the moment the list of
                        // apps took to fill. Mate's dashboard is part of Mate itself and always comes: the screen stays Mate's
                        // dark ground until then; where it really never came, the list of the areas
                        CarScreen.Dashboard -> if (idmate == null) {
                            var never by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) { kotlinx.coroutines.delay(8_000); never = true }
                            // AARE's own start view is gone (L-135, second step): the list of the areas instead
                            LaunchedEffect(never) { if (never) { net.prototux.aare.DiagLog.add("start: Mate's dashboard did not come within 8 s - the list of areas shown"); actions.openLauncher() } }
                        }
                        CarScreen.Launcher -> Drawer(state, usage, open)
                        is CarScreen.App -> state.app(screen.appId)?.let { app ->
                            // Screens AARE draws for a media app (lists, now playing) keep clear of the controls:
                            // their own buttons reach into the bottom corners.
                            // The dashboard too: its map shall not lie half hidden behind the controls.
                            // Every other screen as well (phone, settings, browser...). Only car apps with templates keep the
                            // whole display - they are told what the controls cover instead (below).
                            val templated = !isDash(app) && (app.kind == CarAppKind.NAVIGATION || app.kind == CarAppKind.TEMPLATED || app.kind == CarAppKind.PROJECTED || app.kind == CarAppKind.MATE_NAVI)
                            val clear = if (templated) 0.dp else ControlsHeight + ControlsMargin * 2
                            // Car apps with templates (navigation and others) keep the whole display for their map and are
                            // told what the controls cover: their panels and what matters on the map stay out of there.
                            val told = if (templated) ControlsHeight + ControlsMargin * 2 else 0.dp
                            // System L-125: the cinema's app the whole height, beside the rail of controls on the driver's side
                            val cinemaApp = app.kind == CarAppKind.STANDALONE
                            androidx.compose.runtime.CompositionLocalProvider(net.prototux.aare.host.templates.LocalCarBottomInset provides told) {
                                appContent(app, if (cinemaApp) Modifier.fillMaxSize().padding(start = if (state.driverOnRight) 0.dp else CinemaRailRoom,
                                    end = if (state.driverOnRight) CinemaRailRoom else 0.dp) else Modifier.fillMaxSize().padding(bottom = clear))
                            }
                        } ?: Drawer(state, usage, open)
                    }
                }
            }
            } } }
            // System L-141, L-142: the cinema's app with the developer's switch - full in the cinema, in its field beside
            // every other area; the car driving off puts it there by itself
            if (state.filmsFree) {
                LaunchedEffect(state.parkedForFilms) { if (!state.parkedForFilms && inner == Inner.CINEMA && cinemaApp != null) inner = null }
                cinemaApp?.let { app ->
                    androidx.compose.runtime.key(app.packageName) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalCinemaMenu provides { cinemaApp = null }) {
                            CinemaFloat(pane = inner != Inner.CINEMA, share = cinemaShare, right = cinemaRight, clear = ControlsHeight + ControlsMargin * 2,
                                area = stringResource(R.string.idmate_tab_navigation), label = app.label, anim = anim,
                                expand = { switcher = false; inner = Inner.CINEMA }, shrink = { switcher = false; inner = null }, close = { cinemaApp = null },
                                setShare = { v -> cinemaShare = v; splitPrefs.edit().putFloat("cinema_share", v).apply() },
                                swap = { cinemaRightState = !cinemaRight; splitPrefs.edit().putBoolean("cinema_right", !cinemaRight).apply() }) { m -> appContent(app, m) }
                        }
                    }
                }
            }
            // an app let go over the screen: a new split 50:50 with it on that side, or in an open split it takes the place
            // of the app on that side (18.11.2026)
            // the split an app let go would make (System I-062): the open split's widths as shown, a new one 50:50; the side
            // keeps its width, only a navigation app of another maker takes two thirds at least
            fun dropAt(app: CarAppEntry, right: Boolean?): DropLayout {
                val isNavi = naviList.any { it.id == app.id }
                val current = naviApp(naviList, choice)
                return dropLayout(splitOn, naviShare, naviRight, right, isNavi,
                    foreign = (if (isNavi) app else current)?.let { it.kind != CarAppKind.MATE_NAVI } == true,
                    currentForeign = current?.let { it.kind != CarAppKind.MATE_NAVI } == true)
            }
            // an app let go over the screen: a new split 50:50 with it on that side, or in an open split it takes the place
            // of the app on that side, in that side's width (18.11.2026, I-062)
            fun drop(app: CarAppEntry, x: Float, width: Float) {
                val isNavi = naviList.any { it.id == app.id }
                val isMusic = musicList.any { it.id == app.id }
                if (!isNavi && !isMusic) return
                val wasSplit = splitOn
                val right = x > dropAt(app, null).boundary * width
                val lay = dropAt(app, right)
                naviRightState = lay.naviRight
                naviShare = lay.naviShare
                splitPrefs.edit().putBoolean("navi_right", lay.naviRight).putFloat("navi_share", lay.naviShare).apply()
                if (isNavi) choice.pickNavi(app.packageName) else { choice.pickMusic(app.packageName); splitMusic = app.id; actions.openApp(app) }
                val navi = if (isNavi) app else naviApp(naviList, choice)
                android.util.Log.i("IdmateShell", "app dropped: ${app.label} ${if (right) "right" else "left"}" + (if (wasSplit) " (replaced)" else " (new split)") +
                    String.format(java.util.Locale.ROOT, ", navi share %.2f", lay.naviShare))
                navi?.let(open)
                keepSplit(true)
            }
            val appDrag = AppDrag(
                start = { app, at -> dragged = app; dragAt = at - shellOrigin },
                move = { d -> dragAt += d },
                end = { val a = dragged; dragged = null; switcher = false; if (a != null) drop(a, dragAt.x, constraints.maxWidth.toFloat()) },
                cancel = { dragged = null },
            )
            // the switcher folds in and out animated (switchable, 18.11.2026)
            androidx.compose.animation.AnimatedVisibility(visible = switcher,
                enter = if (anim) androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) +
                    androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(260)) { it / 8 } else androidx.compose.animation.EnterTransition.None,
                exit = if (anim) androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) +
                    androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(200)) { it / 8 } else androidx.compose.animation.ExitTransition.None) {
                val settings = remember { net.prototux.aare.Settings(context) }
                // "Fehler markieren" (test drive T1, O159): in the switcher, at its bottom right, if the phone app shows it
                val markFault = if (settings.faultMarkButton) ({ switcher = false; actions.markFault(); faultNote = true }) else null
                // the saved views (18.11.2026: "im Bedienfeld eine Möglichkeit, gespeicherte Ansichten aufzurufen"): a tile whose
                // list holds them; one tapped takes its apps and its start, a split view with its side and share
                val saved = remember(switcher) { MateViews(context).all }
                val viewArea = if (saved.isEmpty()) emptyList() else listOf(Area(androidx.compose.material.icons.Icons.Rounded.Bookmarks, stringResource(R.string.idmate_views), false,
                    choices = saved.map { v -> Choice(CarAppEntry("view:" + v.name, "", v.name, null, CarAppKind.TEMPLATED), v.name == lastView, draggable = false) {
                        switcher = false; lastView = v.name; applyView(v) } }, tapShowsList = true, open = {}))
                Switcher(areas + viewArea, overview, side, close = { switcher = false }, markFault = markFault, drag = appDrag, hidden = dragged != null) {
                    switcher = false
                    inner = null
                    // the split view ends here as it does for every other area (19.11.2026: "Im Bedienfeld steht Apps, aber er hat
                    // immer noch die geteilte Ansicht auf von Navi und Musik" - with the split as the saved start view the
                    // overview never came, so the phone and the other apps could not be reached)
                    split = false
                    actions.openLauncher()
                }
            }
            // A media app fills the screen: its own buttons join the controls, the sign for what plays would be double.
            val mediaFront = !splitOn && inner == null && (state.screen as? CarScreen.App)?.let { state.app(it.appId)?.kind } == CarAppKind.MEDIA
            // The controls grow a slim strip that names what plays - wherever that cannot be read otherwise: in every
            // area, and in the music lists too; only not where the player itself is on screen (cover, title, progress).
            // For the kinds of audio chosen in the settings.
            val settings = remember { net.prototux.aare.Settings(context) }
            val heard = state.nowPlaying?.takeIf { it.playing }
            val musicInFront = splitOn || inner == null && net.prototux.aare.media.MediaControls.playerShown &&
                (state.screen as? CarScreen.App)?.let { s -> state.app(s.appId)?.kind } == CarAppKind.MEDIA
            val onDashboard = !musicInFront
            val playingTitle = if (musicInFront || heard == null) null else {
                val pkg = state.app(heard.appId)?.packageName.orEmpty()
                val wanted = when {
                    AUDIO_BOOK_APPS.containsMatchIn(pkg) -> settings.dashTitleBooks
                    PODCAST_APPS.containsMatchIn(pkg) -> settings.dashTitlePodcasts
                    heard.durationMs >= 15 * 60_000L -> settings.dashTitleBooks
                    else -> settings.dashTitleMusic
                }
                // System I-156: artist · title, then the album dimmed (it is the one cut short)
                if (wanted) TitleLine.of(heard) else null
            }
            androidx.compose.runtime.SideEffect { ShellDebug.onDashboard = onDashboard; ShellDebug.title = playingTitle?.toString(); ShellDebug.titleShown = playingTitle != null }
            // The navigation app is in front (O154): no clock, message sign, reception or battery - the map shows the
            // arrival and the car the time; the music as everywhere else (O191). Not only while a route runs: Google Maps tells
            // no host that it guides (no notification, no call), and the time and reception are the car's anyway.
            val naviFront = !splitOn && inner == null && (state.screen as? CarScreen.App)?.let { s -> naviList.any { it.id == s.appId } } == true
            // A projected app's text field asked for a keyboard (Maps' search, O97): ours, German, in bursts while driving
            if (naviFront && ProjectedInput.hint != null) ProjectedKeyboard(state.drivingRestricted, Modifier.align(if (state.driverOnRight) Alignment.TopEnd else Alignment.TopStart).fillMaxWidth(net.prototux.aare.media.KEYBOARD_SHARE))
            else if (ProjectedInput.hint != null && !naviFront) ProjectedInput.close()
            // what the voice heard and did, above the controls at the driver's side; a tap closes it
            androidx.compose.runtime.DisposableEffect(Unit) {
                VoiceAssistant.host = object : VoiceAssistant.Host {
                    override val apps get() = state.apps.toList()
                    override val playing get() = state.nowPlaying?.playing == true
                    override fun open(app: CarAppEntry) = open(app)
                    override fun navigateTo(place: String) = actions.navigateTo(place)
                    override fun playPause() = actions.mediaPlayPause()
                    override fun next() = actions.mediaNext()
                    override fun previous() = actions.mediaPrevious()
                }
                onDispose { VoiceAssistant.host = null }
            }
            val vp = VoiceAssistant.phase
            if (vp != VoiceAssistant.Phase.IDLE) {
                val va = VoiceAssistant
                Column(Modifier.align(side).padding(start = ControlsMargin, end = ControlsMargin, bottom = ControlsHeight + ControlsMargin * 2)
                    .widthIn(max = 620.dp).clip(RoundedCornerShape(18.dp)).background(Mate.cardSolid).clickable { va.cancel() }.padding(16.dp)) {
                    val head = when (vp) {
                        VoiceAssistant.Phase.LISTEN -> stringResource(R.string.voice_listening)
                        VoiceAssistant.Phase.THINK -> stringResource(R.string.voice_thinking)
                        VoiceAssistant.Phase.ASK -> va.answer
                        else -> if (va.heard.isNotBlank()) stringResource(R.string.quoted, va.heard.trim()) else ""
                    }
                    if (vp == VoiceAssistant.Phase.CONFIRM) {
                        // a call waits: the contact's own name, the seconds left, X and "Jetzt anrufen" (18.11.2026)
                        Text(stringResource(R.string.voice_call_confirm, va.answer), color = Mate.text, fontSize = Mate.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (va.secondsLeft > 0) stringResource(R.string.voice_call_in, va.secondsLeft) else stringResource(R.string.voice_call_cancel_hint),
                            color = TextDim, fontSize = Mate.body, modifier = Modifier.padding(top = 4.dp))
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(72.dp).clip(CircleShape).background(Mate.callEnd).clickable { va.cancel() }, contentAlignment = Alignment.Center) {
                                Icon(androidx.compose.material.icons.Icons.Rounded.Close, stringResource(R.string.idmate_dictate_cancel), tint = Mate.text, modifier = Modifier.size(36.dp))
                            }
                            Box(Modifier.weight(1f).height(72.dp).clip(RoundedCornerShape(16.dp)).background(Teal).clickable { va.now() }, contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.voice_call_now), color = Ink, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    } else if (head.isNotBlank()) Text(head, color = Mate.text, fontSize = Mate.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if ((vp == VoiceAssistant.Phase.DONE || vp == VoiceAssistant.Phase.FAILED) && va.answer.isNotBlank())
                        Text(va.answer, color = if (vp == VoiceAssistant.Phase.DONE) Teal else TextDim, fontSize = Mate.body, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                }
            }
            // Navi L-001: "Wie war die Ladung?" after a charge noticed, over the controls at the driver's side; not over
            // the fault's card
            val chargeAsk = ChargeAsk.pending.value
            if (chargeAsk != null && !faultNote) ChargeAskCard(chargeAsk,
                Modifier.align(side).padding(start = ControlsMargin, end = ControlsMargin, bottom = ControlsHeight + ControlsMargin * 2)) {
                ChargeAsk.pending.value = null }
            if (faultNote) FaultNoteCard(Modifier.align(side).padding(start = ControlsMargin, end = ControlsMargin, bottom = ControlsHeight + ControlsMargin * 2),
                send = { actions.faultNote(it) }, close = { faultNote = false })
            // System L-125 (29.11.2026: "die Bedienmenüs vertikal links anordnen … Navigationsanzeige brauche ich, während ich
            // ein Video gucke, nicht"): in the cinema a rail at the driver's side instead of the bar
            val cinemaNow = (state.screen as? CarScreen.App)?.let { sc -> state.app(sc.appId)?.kind == CarAppKind.STANDALONE } == true
            if (cinemaNow) CinemaRail(state, actions, Modifier.align(if (state.driverOnRight) Alignment.CenterEnd else Alignment.CenterStart)) { switcher = !switcher }
            else Controls(state, actions, areas, overview, switcher, Modifier.align(side), mediaFront, playingTitle,
                playing = if (player != null && state.nowPlaying != null) splitOn else null, toggleSplit = { keepSplit(!split); switcher = false },
                showPlaying = { player?.let { net.prototux.aare.media.NowPlayingRequest.count++; if (!splitOn) open(it) } },
                call = if (state.call?.ringing == false) ({ callOpen = !callOpen; switcher = false }) else null, naviFront = naviFront) { switcher = !switcher }
            overlay(Modifier.align(Alignment.BottomCenter).padding(bottom = ControlsHeight + ControlsMargin * 2))
            NoticeOverlay(state, actions, Modifier.align(Alignment.TopCenter))
            // Calls never lie over the middle of the map: a small card right above the controls.
            CallCorner(state, actions, callOpen, Modifier.align(side).padding(start = ControlsMargin, end = ControlsMargin, bottom = ControlsHeight + ControlsMargin * 2)) { callOpen = false }
            dragged?.let { app -> DragLayer(app, dragAt, naviList.any { it.id == app.id } || musicList.any { it.id == app.id }, splitOn, anim) { r -> dropAt(app, r) } }
        }
        }
    }
}
