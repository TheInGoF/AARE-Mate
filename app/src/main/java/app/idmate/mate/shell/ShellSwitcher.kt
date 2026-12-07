// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
/** System L-147 V1: with more tiles than the width holds they grow narrower, down to this; the names still fit. */
private val SwitcherTileMin = 112.dp
private val SwitcherGap = 12.dp
private val SwitcherList = 230.dp
/** The strip that names what plays, beside the controls on the dashboard: its height and the rounded step up to the bar. */
internal val TitleHeight = 30.dp
internal val TitleStep = 10.dp
internal val AUDIO_BOOK_APPS = Regex("audible|audiobook|storytel|bookbeat|librivox", RegexOption.IGNORE_CASE)
internal val PODCAST_APPS = Regex("podcast|podimo|pocketcast|antennapod|castbox", RegexOption.IGNORE_CASE)
/**
 * The switcher: the areas and the entry to the app overview as large tiles over the content, just
 * above the controls. A tap beside them closes it. [split]: the chip "Navi + Audio" above the tiles (System L-147 V5,
 * null: none) - on when the split is shown. [views]: the saved views as chips beside it and the chip that saves the view
 * shown (System L-151: no tile of their own any more). "Apps" carries a dot while a new version of Mate waits (V4; System L-148:
 * the settings and the sound are no tiles here any more, they lead the app overview).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun Switcher(areas: List<Area>, inOverview: Boolean, side: Alignment, close: () -> Unit, markFault: (() -> Unit)? = null,
                     drag: AppDrag? = null, hidden: Boolean = false, split: Boolean? = null,
                     toggleSplit: () -> Unit = {}, views: ViewChips? = null, openOverview: () -> Unit) {
    BoxWithConstraints(
        // while an app is held the switcher stays (its finger is on it) but is not seen: the screen is where it goes
        Modifier.fillMaxSize().graphicsLayer { alpha = if (hidden) 0f else 1f }.background(Mate.scrimSwitcher)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = close),
        contentAlignment = side,
    ) {
        val update by app.idmate.mate.update.AppUpdater.state.collectAsState()
        val tiles = (areas + Area(Icons.Rounded.Apps, stringResource(R.string.idmate_apps), inOverview,
            dot = update is app.idmate.mate.update.AppUpdater.State.Available, open = openOverview))
            .map { it.shownIn(inOverview) }
        // System L-147: the tiles in one row as wide as the screen allows
        val units = tiles.sumOf { if (it.half != null) 1.5 else 1.0 }.toFloat()
        val tileW = ((maxWidth - ControlsMargin * 2 - SwitcherGap * (tiles.size - 1)) / units).coerceIn(SwitcherTileMin, SwitcherTile)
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
        // System L-147 V5: the split one can see - a chip right above the tiles (the long press on the music sign stays);
        // System L-151: the saved views beside it as chips, a tap each, and "Ansicht speichern" last. Away while a list is
        // out, which takes that room; many views scroll sideways.
        if ((split != null || views != null) && large == null) {
            Row(Modifier.padding(start = ControlsMargin, end = ControlsMargin, bottom = ControlsHeight + ControlsMargin * 2 + SwitcherTile + SwitcherGap)
                .horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (split != null) SwitcherChip(Icons.Rounded.VerticalSplit, stringResource(R.string.idmate_split_chip), split, toggleSplit)
                if (views != null) {
                    if (split != null) Box(Modifier.padding(horizontal = 4.dp).width(1.5.dp).height(32.dp).background(TextDim.copy(alpha = 0.5f)))
                    views.saved.forEach { v -> SwitcherChip(Icons.Rounded.Bookmark, v.name, v.name == views.last) { views.pick(v) } }
                    SwitcherChip(Icons.Rounded.BookmarkAdd, stringResource(R.string.idmate_view_save), false, views.save)
                }
            }
        }
        Row(
            Modifier.padding(start = ControlsMargin, end = ControlsMargin, bottom = ControlsHeight + ControlsMargin * 2),
            horizontalArrangement = Arrangement.spacedBy(SwitcherGap),
            verticalAlignment = Alignment.Bottom,
        ) {
            (if (side == Alignment.BottomEnd) tiles.reversed() else tiles).forEach { tile ->
                // The apps of an area come out with a swipe up on its tile - marked by a grabber, as on a phone's
                // home bar - and go back with a swipe down; no long press, nothing open all the time (O164). They are
                // the apps chosen for the area in the phone app (its pins), all of them when none is chosen; the
                // pinning itself is done there, not here. Below them what plays at once (L-147 V3: the lists heard last).
                // a list heard last plays where the screen is: the switcher folds away, as it does for an app
                val list = (tile.choices.ifEmpty { tile.all }).map { Choice(it.app, it.selected, pick = it.pick, draggable = it.draggable, glyph = it.glyph) } +
                    tile.lists.map { c -> Choice(c.app, c.selected, draggable = false, glyph = c.glyph) { large = null; close(); c.pick() } }
                val split = tile.half
                val hasList = list.isNotEmpty() || (split != null && tile.people.isNotEmpty())
                val open = large == tile.label && hasList
                val density = androidx.compose.ui.platform.LocalDensity.current
                val swipe = with(density) { 36.dp.toPx() }
                // one width, open or not: the other tiles stay where they are. Square and of a reachable size, lined up
                // from the driver's side - not stretched over the whole width of ever wider car screens (O196)
                Column(Modifier.width(if (split != null) tileW * 1.5f else tileW), verticalArrangement = Arrangement.spacedBy(8.dp),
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
                            Modifier.size(tileW * 1.5f, SwitcherTile).clip(RoundedCornerShape(18.dp)).background(if (open) PanelHigh else Panel)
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
                                        TileSign(part.badge, part.dot) { Icon(part.icon, null, tint = if (part.selected) Teal else Mate.text, modifier = Modifier.size(34.dp)) }
                                        Spacer(Modifier.height(10.dp))
                                        Text(part.label, color = Mate.text, fontSize = Mate.body, fontWeight = if (part.selected) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                                    }
                                }
                            }
                        } else Column(
                            Modifier.size(tileW, SwitcherTile).dragApp(tile.dragApp, drag).clip(RoundedCornerShape(18.dp)).background(if (tile.selected || open) PanelHigh else Panel)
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
                                .clickable(onClick = tile.open)
                                .padding(top = 10.dp, bottom = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            // the grabber: where the area has more apps to swipe up; a quiet space where it has none
                            Box(Modifier.width(36.dp).height(5.dp).clip(RoundedCornerShape(3.dp))
                                .background(if (list.isEmpty()) Color.Transparent else if (open) Teal else TextDim))
                            Spacer(Modifier.height(10.dp))
                            val logo = tile.logo
                            TileSign(tile.badge, tile.dot) {
                                if (logo != null) Image(logo.asImageBitmap(), null, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)))
                                else Icon(tile.icon, null, tint = if (tile.selected) Teal else Mate.text, modifier = Modifier.size(34.dp))
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(tile.label, color = Mate.text, fontSize = Mate.body, fontWeight = if (tile.selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp))
                        }
                    }
                }
            }
        }
    }
}
/**
 * A tile's sign with what waits behind it (System L-147): a count of messages not read ([badge]), or a dot ([dot]: a new
 * version of Mate). Its words go to the screen reader and to the tests ("2 ungelesen", "Neue Version").
 */
@Composable
private fun TileSign(badge: Int, dot: Boolean, sign: @Composable () -> Unit) {
    Box {
        sign()
        if (badge > 0) {
            val said = stringResource(R.string.idmate_unread_count, badge)
            Box(Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-6).dp).heightIn(min = 20.dp).widthIn(min = 20.dp)
                .clip(CircleShape).background(Teal).semantics { contentDescription = said }.padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center) {
                Text(if (badge > 99) "99+" else badge.toString(), color = Ink, fontSize = Mate.caption, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        } else if (dot) {
            val said = stringResource(R.string.idmate_update_dot)
            Box(Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-4).dp).size(12.dp).clip(CircleShape).background(Teal)
                .semantics { contentDescription = said })
        }
    }
}
/** A chip of the switcher above its tiles ("Navi + Audio", a saved view, "Ansicht speichern"), marked while what it does is on. */
@Composable
private fun SwitcherChip(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.height(52.dp).clip(shape).background(if (on) PanelHigh else Panel).then(if (on) Modifier.border(1.5.dp, Teal, shape) else Modifier)
        .clickable(onClick = onClick).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = if (on) Teal else Mate.text, modifier = Modifier.size(24.dp))
        Text(label, color = Mate.text, fontSize = Mate.body, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
    }
}
/** A favourite of the phone half (System L-094): the name and a green call button over the whole row. */
@Composable
private fun PersonChip(name: String, call: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().height(52.dp).clip(shape).background(Panel).clickable(onClick = call).padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = Mate.text, fontSize = Mate.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Box(Modifier.size(40.dp).clip(CircleShape).background(CallGreen), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Call, stringResource(R.string.idmate_call), tint = Mate.text, modifier = Modifier.size(22.dp))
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
        val glyph = c.glyph
        // System L-147: something to play or do, not an app - its sign in the accent colour
        if (glyph != null) Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(Mate.accentContainer), contentAlignment = Alignment.Center) {
            Icon(glyph, null, tint = Mate.onAccentContainer, modifier = Modifier.size(20.dp))
        }
        else if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)))
        else Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(Line), contentAlignment = Alignment.Center) {
            Text(c.app.label.take(1), color = Mate.text, fontSize = Mate.body, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(8.dp))
        // an app that refused this host stays in the list, dimmed: it may work on another system
        Text(c.app.label, color = if (c.app.packageName in net.prototux.aare.host.HostRejections.packages) TextDim else Mate.text,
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
    Text(CoreClock.short(now), color = Mate.text, fontSize = Mate.body, fontWeight = FontWeight.Medium)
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
                // System L-148: Mate's settings and its sound first, on the first page - three or four taps from anywhere
                compareBy<CarAppEntry> { when (it.kind) { CarAppKind.SETTINGS -> 0; CarAppKind.MATE_EQ -> 1; else -> 2 } }
                    .thenByDescending { usage.of(it.id) }
                    .thenBy { state.recentAppIds.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }
                    .thenBy { it.label.lowercase() },
            )
    }
    val update by app.idmate.mate.update.AppUpdater.state.collectAsState()
    AppGrid(apps, open, dotted = if (update is app.idmate.mate.update.AppUpdater.State.Available) { a -> a.kind == CarAppKind.SETTINGS } else null)
}
/** Apps as tiles, page by page, clear of the controls (the overview, the cinema's menu). */
@Composable
internal fun AppGrid(apps: List<CarAppEntry>, open: (CarAppEntry) -> Unit, dotted: ((CarAppEntry) -> Boolean)? = null) {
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
                            row.forEach { app -> Tile(app, Modifier.weight(1f).fillMaxHeight(), dotted?.invoke(app) == true) { open(app) } }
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
private fun Tile(app: CarAppEntry, modifier: Modifier, dot: Boolean = false, onClick: () -> Unit) {
    val icon = app.icon
    val color = remember(app.id, icon) { tileColor(icon) }
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(color).clickable(onClick = onClick).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box {
            if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(60.dp).clip(RoundedCornerShape(16.dp)))
            else Box(Modifier.size(60.dp).clip(RoundedCornerShape(16.dp)).background(PanelHigh), contentAlignment = Alignment.Center) {
                Text(app.label.take(1), color = Mate.text, fontSize = Mate.display, fontWeight = FontWeight.SemiBold)
            }
            // System L-148: a new version of Mate waits - the dot moved here with the settings (V4)
            if (dot) {
                val said = stringResource(R.string.idmate_update_dot)
                Box(Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-4).dp).size(14.dp).clip(CircleShape).background(Teal)
                    .semantics { contentDescription = said })
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(app.label, color = Mate.text, fontSize = Mate.body, fontWeight = FontWeight.Medium, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
