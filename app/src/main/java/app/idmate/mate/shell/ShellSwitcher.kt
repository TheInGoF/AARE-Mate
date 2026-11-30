// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.dash.Clock
import app.idmate.mate.language.Clock as CoreClock
import app.idmate.mate.theme.Mate
import kotlinx.coroutines.delay
import net.prototux.aare.R
import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarUiState

// The switcher: the areas and their apps as tiles, the app drawer, the partners shown beside.

/** The switcher's tiles: square, of a size a hand reaches (O196); an area's app list is wider for the names. */
private val SwitcherTile = 128.dp
private val SwitcherList = 230.dp
/** The strip that names what plays, beside the controls on the dashboard: its height and the rounded step up to the bar. */
internal val TitleHeight = 30.dp
internal val TitleStep = 10.dp
internal val AUDIO_BOOK_APPS = Regex("audible|audiobook|storytel|bookbeat|librivox", RegexOption.IGNORE_CASE)
internal val PODCAST_APPS = Regex("podcast|podimo|pocketcast|antennapod|castbox", RegexOption.IGNORE_CASE)
/**
 * The switcher: the areas and the entry to the app overview as large tiles over the content, just
 * above the controls. A tap beside them closes it.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun Switcher(areas: List<Area>, inOverview: Boolean, side: Alignment, close: () -> Unit, markFault: (() -> Unit)? = null,
                     drag: AppDrag? = null, hidden: Boolean = false, openOverview: () -> Unit) {
    BoxWithConstraints(
        // while an app is held the switcher stays (its finger is on it) but is not seen: the screen is where it goes
        Modifier.fillMaxSize().graphicsLayer { alpha = if (hidden) 0f else 1f }.background(Mate.scrimSwitcher)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = close),
        contentAlignment = side,
    ) {
        val tiles = areas.map { Area(it.icon, it.label, it.selected && !inOverview, it.choices, it.all, it.logo, it.tapShowsList, it.dragApp,
            it.half?.let { h -> Area(h.icon, h.label, h.selected && !inOverview, open = h.open) }, it.people, it.open) } +
            Area(Icons.Rounded.Apps, stringResource(R.string.idmate_apps), inOverview, open = openOverview)
        // What a list of apps may take of the height: the screen less the controls, the tile and the hint. Longer lists scroll.
        val listMax = (maxHeight - ControlsHeight - ControlsMargin * 2 - 200.dp).coerceAtLeast(120.dp)
        if (markFault != null) {
            val end = if (side == Alignment.BottomEnd) Alignment.BottomStart else Alignment.BottomEnd
            Row(
                Modifier.align(end).padding(ControlsMargin).height(ControlsHeight).clip(RoundedCornerShape(18.dp)).background(Panel)
                    .clickable(onClick = markFault).padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.BugReport, null, tint = TextDim, modifier = Modifier.size(22.dp))
                Text(stringResource(R.string.fault_mark_action), color = TextDim, fontSize = Mate.body)
            }
        }
        // The area whose apps are out (swiped up on its tile).
        var large by remember { mutableStateOf<String?>(null) }
        Row(
            Modifier.padding(start = ControlsMargin, end = ControlsMargin, bottom = ControlsHeight + ControlsMargin * 2),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            (if (side == Alignment.BottomEnd) tiles.reversed() else tiles).forEach { tile ->
                // The apps of an area come out with a swipe up on its tile - marked by a grabber, as on a phone's
                // home bar - and go back with a swipe down; no long press, nothing open all the time (O164). They are
                // the apps chosen for the area in the phone app (its pins), all of them when none is chosen; the
                // pinning itself is done there, not here.
                val list = (tile.choices.ifEmpty { tile.all }).map { Choice(it.app, it.selected, pick = it.pick, draggable = it.draggable) }
                val split = tile.half
                val hasList = list.isNotEmpty() || (split != null && tile.people.isNotEmpty())
                val open = large == tile.label && hasList
                val density = androidx.compose.ui.platform.LocalDensity.current
                val swipe = with(density) { 36.dp.toPx() }
                // one width, open or not: the other tiles stay where they are. Square and of a reachable size, lined up
                // from the driver's side - not stretched over the whole width of ever wider car screens (O196)
                Column(Modifier.width(if (split != null) SwitcherTile * 1.5f else SwitcherTile), verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = if (side == Alignment.BottomEnd) Alignment.End else Alignment.Start) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = open,
                        // The animated box itself as wide as the list, laid from the tile's driver-side edge (18.11.2026, again:
                        // "dann geht erst die Liste auf und dann klappt sie nach rechts aus ... Habe ich schon mal angemerkt"):
                        // the box was held to the tile's width, and a wider list in it is set in its middle - half of it
                        // stood left of the tile while it opened, and jumped to its place at the end. Not cut either (P-063).
                        modifier = Modifier.wrapContentWidth(if (side == Alignment.BottomEnd) Alignment.End else Alignment.Start, unbounded = true)
                            .requiredWidth(SwitcherList),
                        enter = androidx.compose.animation.expandVertically(expandFrom = Alignment.Bottom, clip = false) + androidx.compose.animation.fadeIn(),
                        exit = androidx.compose.animation.shrinkVertically(shrinkTowards = Alignment.Bottom, clip = false) + androidx.compose.animation.fadeOut(),
                    ) {
                        // the list may be wider than its tile, so the apps' names can be read; it reaches over the neighbours
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = listMax).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            list.forEach { c -> ChoiceChip(c, if (c.draggable) drag else null) }
                            if (split != null) tile.people.forEach { (name, call) -> PersonChip(name) { large = null; close(); call() } }
                        }
                    }
                    Box {
                        if (split != null) Column(
                            Modifier.size(SwitcherTile * 1.5f, SwitcherTile).clip(RoundedCornerShape(18.dp)).background(if (open) PanelHigh else Panel)
                                .then(if (!hasList) Modifier else Modifier.pointerInput(tile.label) {
                                    var dy = 0f
                                    detectVerticalDragGestures(
                                        onDragStart = { dy = 0f },
                                        onDragEnd = {
                                            if (dy < -swipe) large = tile.label
                                            else if (dy > swipe && large == tile.label) large = null
                                        },
                                    ) { change, amount -> change.consume(); dy += amount }
                                }).padding(top = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            // one grabber over both halves: the swipe up is the tile's as a whole (the favourites)
                            Box(Modifier.width(36.dp).height(5.dp).clip(RoundedCornerShape(3.dp))
                                .background(if (!hasList) Color.Transparent else if (open) Teal else TextDim))
                            Row(Modifier.fillMaxWidth().weight(1f)) {
                                listOf(tile, split).forEachIndexed { i, part ->
                                    if (i == 1) Box(Modifier.padding(vertical = 14.dp).width(1.dp).fillMaxHeight().background(Line))
                                    Column(Modifier.weight(1f).fillMaxHeight().background(if (part.selected) PanelHigh else Color.Transparent)
                                        .clickable(onClick = part.open).padding(top = 10.dp, bottom = 18.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Top) {
                                        Icon(part.icon, null, tint = if (part.selected) Teal else Color.White, modifier = Modifier.size(34.dp))
                                        Spacer(Modifier.height(10.dp))
                                        Text(part.label, color = Color.White, fontSize = Mate.body, fontWeight = if (part.selected) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                                    }
                                }
                            }
                        } else Column(
                            Modifier.size(SwitcherTile).dragApp(tile.dragApp, drag).clip(RoundedCornerShape(18.dp)).background(if (tile.selected || open) PanelHigh else Panel)
                                .then(if (list.isEmpty()) Modifier else Modifier.pointerInput(tile.label) {
                                    var dy = 0f
                                    detectVerticalDragGestures(
                                        onDragStart = { dy = 0f },
                                        onDragEnd = {
                                            if (dy < -swipe) large = tile.label
                                            else if (dy > swipe && large == tile.label) large = null
                                        },
                                    ) { change, amount -> change.consume(); dy += amount }
                                })
                                .clickable(onClick = if (tile.tapShowsList) ({ large = if (large == tile.label) null else tile.label }) else tile.open)
                                .padding(top = 10.dp, bottom = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            // the grabber: where the area has more apps to swipe up; a quiet space where it has none
                            Box(Modifier.width(36.dp).height(5.dp).clip(RoundedCornerShape(3.dp))
                                .background(if (list.isEmpty()) Color.Transparent else if (open) Teal else TextDim))
                            Spacer(Modifier.height(10.dp))
                            val logo = tile.logo
                            if (logo != null) Image(logo.asImageBitmap(), null, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)))
                            else Icon(tile.icon, null, tint = if (tile.selected) Teal else Color.White, modifier = Modifier.size(34.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(tile.label, color = Color.White, fontSize = Mate.body, fontWeight = if (tile.selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp))
                        }
                    }
                }
            }
        }
    }
}
/** A favourite of the phone half (System L-094): the name and a green call button over the whole row. */
@Composable
private fun PersonChip(name: String, call: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().height(52.dp).clip(shape).background(Panel).clickable(onClick = call).padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = Color.White, fontSize = Mate.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Box(Modifier.size(40.dp).clip(CircleShape).background(CallGreen), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Call, stringResource(R.string.idmate_call), tint = Color.White, modifier = Modifier.size(22.dp))
        }
    }
}
/** One app of an area's choice: its icon and name, as high as a finger needs; in the large choice with the pin. */
@Composable
private fun ChoiceChip(c: Choice, drag: AppDrag? = null) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().height(52.dp).dragApp(c.app, drag).clip(shape).background(if (c.selected) PanelHigh else Panel)
            .then(if (c.selected) Modifier.border(1.5.dp, Teal, shape) else Modifier)
            .clickable(onClick = c.pick).padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = c.app.icon
        if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)))
        else Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(Line), contentAlignment = Alignment.Center) {
            Text(c.app.label.take(1), color = Color.White, fontSize = Mate.body, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(8.dp))
        // an app that refused this host stays in the list, dimmed: it may work on another system
        Text(c.app.label, color = if (c.app.packageName in net.prototux.aare.host.HostRejections.packages) TextDim else Color.White,
            fontSize = Mate.body, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (c.selected) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        if (c.pinned != null) Box(Modifier.size(52.dp).clickable(onClick = c.togglePin), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PushPin, null, tint = if (c.pinned) Teal else Line, modifier = Modifier.size(22.dp))
        } else Spacer(Modifier.width(10.dp))
    }
}
@Composable
internal fun Time() {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - now % 60_000)
        }
    }
    // the one rule for clock times (ui/Clock): 24 hours unless the device is set to 12
    Text(CoreClock.short(now), color = Color.White, fontSize = Mate.body, fontWeight = FontWeight.Medium)
}
/** The colour of a tile: the app icon's own colour, darkened so that white text stays readable. */
private fun tileColor(icon: Bitmap?): Color {
    if (icon == null || icon.width == 0 || icon.height == 0) return Panel
    var r = 0L; var g = 0L; var b = 0L; var n = 0L
    val stepX = maxOf(1, icon.width / 16); val stepY = maxOf(1, icon.height / 16)
    var y = 0
    while (y < icon.height) {
        var x = 0
        while (x < icon.width) {
            val p = icon.getPixel(x, y)
            val a = p ushr 24
            val pr = (p shr 16) and 0xff; val pg = (p shr 8) and 0xff; val pb = p and 0xff
            val max = maxOf(pr, pg, pb); val min = minOf(pr, pg, pb)
            // coloured pixels only: transparent, white, grey and black say nothing about the icon's colour
            if (a > 200 && max - min > 40) { r += pr; g += pg; b += pb; n++ }
            x += stepX
        }
        y += stepY
    }
    if (n == 0L) return PanelHigh
    val f = 0.42f / 255f
    return Color(r / n * f + 0.04f, g / n * f + 0.05f, b / n * f + 0.07f)
}
/**
 * The app overview: coloured tiles with the app's name, in pages. Sorted by how often an app was
 * opened here, then by how recently; the rest follows in alphabetical order on the pages behind.
 */
@Composable
internal fun Drawer(state: CarUiState, usage: AppUsage, open: (CarAppEntry) -> Unit) {
    val version = usage.version
    val apps = remember(state.apps.toList(), state.recentAppIds.toList(), version) {
        state.apps
            .filter { it.kind != CarAppKind.EXIT && it.packageName != GOOGLE_AUTO_PACKAGE }
            .sortedWith(
                compareByDescending<CarAppEntry> { usage.of(it.id) }
                    .thenBy { state.recentAppIds.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }
                    .thenBy { it.label.lowercase() },
            )
    }
    AppGrid(apps, open)
}
/** Apps as tiles, page by page, clear of the controls (the overview, the cinema's menu). */
@Composable
internal fun AppGrid(apps: List<CarAppEntry>, open: (CarAppEntry) -> Unit) {
    // The overview is the one screen of this shell itself: it keeps clear of the controls.
    BoxWithConstraints(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = ControlsHeight + ControlsMargin * 2)) {
        val gap = 12.dp
        val columns = maxOf(3, ((maxWidth + gap) / (168.dp + gap)).toInt())
        val rows = maxOf(1, ((maxHeight - 18.dp + gap) / (132.dp + gap)).toInt())
        val perPage = columns * rows
        val pages = maxOf(1, (apps.size + perPage - 1) / perPage)
        val pager = rememberPagerState { pages }
        Column(Modifier.fillMaxSize()) {
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), pageSpacing = gap) { page ->
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    apps.drop(page * perPage).take(perPage).chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            row.forEach { app -> Tile(app, Modifier.weight(1f).fillMaxHeight()) { open(app) } }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    repeat(rows - ((apps.size - page * perPage).coerceIn(0, perPage) + columns - 1) / columns) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (pages > 1) {
                Row(Modifier.fillMaxWidth().height(18.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.Bottom) {
                    repeat(pages) { i ->
                        Box(Modifier.padding(horizontal = 4.dp).size(8.dp).clip(CircleShape)
                            .background(if (i == pager.currentPage) Teal else Line))
                    }
                }
            }
        }
    }
}
@Composable
private fun Tile(app: CarAppEntry, modifier: Modifier, onClick: () -> Unit) {
    val icon = app.icon
    val color = remember(app.id, icon) { tileColor(icon) }
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(color).clickable(onClick = onClick).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(60.dp).clip(RoundedCornerShape(16.dp)))
        else Box(Modifier.size(60.dp).clip(RoundedCornerShape(16.dp)).background(PanelHigh), contentAlignment = Alignment.Center) {
            Text(app.label.take(1), color = Color.White, fontSize = Mate.display, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        Text(app.label, color = Color.White, fontSize = Mate.body, fontWeight = FontWeight.Medium, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
/**
 * Messages, reduced to what works at the wheel (System L-057, 19.11.2026: "die Chats aus allen Apps ... die Konversationen,
 * die Personen, keine Inhalte ... auch eine Antwortfunktion ... mit Textvoransicht, wie beim Debug Report"): every
 * conversation the phone shows now, of any app, and those of the drive ([MessagePeople]) as large
 * tiles - who, from which app, how long ago; no texts. A tap selects a person and offers what the conversation allows:
 * answer (said, with the words shown as they are worked out, as the fault note), read aloud, mark read. Without access to
 * the notifications the area says so - then no message can arrive.
 */
@Composable
internal fun Partners(state: CarUiState) {
    // Looking at the messages is having seen them, those too that come in meanwhile.
    LaunchedEffect(state.history.size) { state.unseen = 0 }
    val context = LocalContext.current
    val listener = net.prototux.aare.notify.CarNotificationListener.instance
    val changes by net.prototux.aare.notify.CarNotificationListener.changes.collectAsState()
    val people = remember(changes, state.history.toList(), listener) {
        val pm = context.packageManager
        fun appName(pkg: String) = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        MessagePeople.of(listener?.conversations().orEmpty(),
            state.history.map { MessagePeople.Seen(it.key, it.title, it.icon, it.timeMs, it.reply, it.actions) }, ::appName)
    }
    var chosen by remember { mutableStateOf<String?>(null) }
    val person = people.firstOrNull { it.key == chosen }
    var answering by remember { mutableStateOf<MessagePeople.Person?>(null) }
    LaunchedEffect(chosen) { answering = null }
    fun say(text: String) = net.prototux.aare.notify.CarNotificationListener.instance?.speak(text)
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = ControlsHeight + ControlsMargin * 2)) {
        if (people.isEmpty()) {
            // an empty page says what will come here, with its sign (O211: one small grey line on black looked broken);
            // without notification access nothing can come - said so
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Rounded.Chat, null, tint = Teal, modifier = Modifier.size(64.dp))
                Spacer(Modifier.height(16.dp))
                Text(stringResource(if (listener == null) R.string.idmate_messages_no_access else R.string.idmate_messages_empty), color = Mate.text, fontSize = Mate.title)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(if (listener == null) R.string.idmate_messages_no_access_hint else R.string.idmate_messages_empty_hint), color = TextDim,
                    fontSize = Mate.body, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            return@Column
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val gap = 12.dp
            val columns = maxOf(2, ((maxWidth + gap) / (220.dp + gap)).toInt())
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Fixed(columns),
                horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                items(people.size, key = { people[it].key }) { i ->
                    val n = people[i]
                    val on = n.key == chosen
                    Column(
                        Modifier.fillMaxWidth().height(148.dp).clip(RoundedCornerShape(18.dp))
                            .background(if (on) Mate.accentContainer else Panel)
                            .clickable { chosen = if (on) null else n.key }.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        val icon = n.icon
                        if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(56.dp).clip(CircleShape))
                        else Box(Modifier.size(56.dp).clip(CircleShape).background(PanelHigh), contentAlignment = Alignment.Center) {
                            Text(n.name.take(1).uppercase(), color = Color.White, fontSize = Mate.title, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(n.name, color = if (on) Teal else Color.White, fontSize = Mate.body, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                        // from which app and when - never what was written
                        val ago = android.text.format.DateUtils.getRelativeTimeSpanString(n.timeMs, System.currentTimeMillis(),
                            android.text.format.DateUtils.MINUTE_IN_MILLIS, android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE).toString()
                        Text(listOf(n.app, ago).filter { it.isNotBlank() }.joinToString(" · "), color = TextDim, fontSize = Mate.caption,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
            }
        }
        // what the chosen person's conversation allows, as buttons one cannot miss; answering first, at the driver's side
        if (person != null && answering == null) {
            val c = person.conversation
            val actions: List<Pair<String, () -> Unit>> = if (c != null) buildList {
                add(stringResource(R.string.msg_action_read_aloud) to { listener?.readAloud(c); Unit })
                c.markRead?.let { pi -> add(stringResource(R.string.msg_action_mark_read) to { runCatching { pi.send() }; Unit }) }
            } else person.actions
            if (person.canReply || actions.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (person.canReply) Row(
                    Modifier.weight(1f).height(72.dp).clip(RoundedCornerShape(18.dp)).background(Teal).clickable { answering = person },
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Mic, null, tint = Ink, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.idmate_dictate_answer), color = Ink, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                actions.forEach { (label, act) ->
                    Box(Modifier.weight(1f).height(72.dp).clip(RoundedCornerShape(18.dp)).background(PanelHigh).clickable(onClick = act),
                        contentAlignment = Alignment.Center) {
                        Text(label, color = Color.White, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
    // the answer: said to Mate, the words shown as they are worked out, sent with "Senden" (as the fault note)
    answering?.let { p ->
        DictateCard(Modifier.align(Alignment.BottomStart).padding(start = ControlsMargin, end = ControlsMargin, bottom = ControlsHeight + ControlsMargin * 2),
            stringResource(R.string.idmate_messages_reply_to, p.name), send = { text ->
                val ok = p.conversation?.let { c -> listener?.reply(c, text) } ?: p.replyTo?.invoke(text) ?: false
                android.util.Log.i("MateMessages", "answer to a conversation of ${p.app.ifBlank { "the drive" }}: " + if (ok) "sent" else "not sent")
                say(context.getString(if (ok) R.string.idmate_dictate_sent else R.string.idmate_dictate_not_sent))
            }, close = { answering = null })
    }
    }
}
