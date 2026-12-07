// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind

// The saved views in the switcher: calling one, and saving what the car screen shows now.

/** The words a view's name is made of, in the language of the screen. */
internal class ViewWords(val navi: String, val dashboard: String, val messages: String)

/**
 * System L-147 V6 (B03: seven steps in the tablet's form): what the car screen shows now as a view, under a name made
 * from it - "Navi + Spotify" for the split (Mate Navi called "Navi", another navigation app by its name), the app's name
 * for the navigation or the music alone, "Messenger", "Dashboard". [splitNavi]/[splitMusic]: the apps of the split;
 * [naviFront]/[musicFront]: the app in front when it is a navigation or a music app.
 */
internal fun currentView(split: Boolean, messages: Boolean, splitNavi: CarAppEntry?, splitMusic: CarAppEntry?, naviFront: CarAppEntry?,
                         musicFront: CarAppEntry?, naviRight: Boolean, share: Float, words: ViewWords): MateViews.View {
    fun naviName(a: CarAppEntry) = if (a.kind == CarAppKind.MATE_NAVI) words.navi else a.label
    val v = when {
        split && splitNavi != null && splitMusic != null -> MateViews.View("${naviName(splitNavi)} + ${splitMusic.label}", MateViews.START_SPLIT,
            splitNavi.packageName, splitMusic.packageName, naviRight, share)
        messages -> MateViews.View(words.messages, MateViews.START_MESSAGES, null, null)
        naviFront != null -> MateViews.View(naviName(naviFront), MateViews.START_NAVI, naviFront.packageName, null)
        musicFront != null -> MateViews.View(musicFront.label, MateViews.START_MUSIC, null, musicFront.packageName)
        else -> MateViews.View(words.dashboard, MateViews.START_DASHBOARD, null, null)
    }
    // as long as the tablet's form allows
    return v.copy(name = v.name.take(30))
}

/** The saved views in the switcher's bookmark menu (System L-152): each with its tap, the one called last marked, and the key that saves. */
internal class ViewChips(val saved: List<MateViews.View>, val last: String?, val pick: (MateViews.View) -> Unit, val save: () -> Unit)

/**
 * The saved views (18.11.2026: "im Bedienfeld eine Möglichkeit, gespeicherte Ansichten aufzurufen"): each view takes its
 * apps and its start, a split view its side and share; "Ansicht speichern" keeps what shows now (System L-147 V6). No
 * tile of their own (System L-151: "Kann man die Ansichten Tab nicht auch anders einbinden? Finde das so unschön"), but
 * a menu folding out of one bookmark above the first tile (System L-152). Read anew each time the switcher opens.
 */
@Composable
internal fun viewChips(lastView: String?, pick: (MateViews.View) -> Unit, saveCurrent: () -> Unit): ViewChips {
    val context = LocalContext.current
    val saved = remember { MateViews(context).all }
    return ViewChips(saved, lastView, pick, saveCurrent)
}

/**
 * System L-152: the bookmark above the first tile (Dashboard) - "Lesezeichen als einzelnes Menü …, was dann erst ausklappt,
 * wo man neue Lesezeichen hinzufügen kann und abgespeicherte dann auswählen". [open]: folded out - above it "Navi + Audio"
 * ([split], null: no navigation and music to lay side by side; marked while the split shows) and the saved views, the
 * one called last marked; beside it the bookmark with the plus that saves the view shown (no words, the sign says it).
 * [atEnd]: the switcher stands at the right, the bookmark at the edge as its first tile. Long lists scroll within [listMax].
 */
@Composable
internal fun ViewsMenu(open: Boolean, toggle: () -> Unit, split: Boolean?, toggleSplit: () -> Unit, views: ViewChips?, atEnd: Boolean,
                       listMax: Dp, modifier: Modifier) {
    Column(modifier, horizontalAlignment = if (atEnd) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (open) {
            Column(Modifier.width(ViewsMenuWidth).heightIn(max = (listMax - ViewKey - 8.dp).coerceAtLeast(ViewKey))
                .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (split != null) ViewRow(Icons.Rounded.VerticalSplit, stringResource(R.string.idmate_split_chip), split, toggleSplit)
                views?.saved?.forEach { v -> ViewRow(Icons.Rounded.Bookmark, v.name, v.name == views.last) { views.pick(v) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val save: @Composable () -> Unit = {
                if (open && views != null) ViewKey(Icons.Rounded.BookmarkAdd, stringResource(R.string.idmate_view_save), false, views.save)
            }
            if (atEnd) save()
            ViewKey(Icons.Rounded.Bookmarks, stringResource(R.string.idmate_views), open, toggle)
            if (!atEnd) save()
        }
    }
}

private val ViewKey = 56.dp
private val ViewsMenuWidth = 340.dp

/** A key of the bookmark menu: only its sign, its name for the screen reader; marked while its menu is out. */
@Composable
private fun ViewKey(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.size(width = ViewKey + 8.dp, height = ViewKey).clip(shape).background(if (on) PanelHigh else Panel)
        .then(if (on) Modifier.border(1.5.dp, Teal, shape) else Modifier).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = if (on) Teal else Mate.text, modifier = Modifier.size(28.dp))
    }
}

/** A view of the bookmark menu ("Navi + Audio", a saved one), as wide as the menu, marked while it is the one shown. */
@Composable
private fun ViewRow(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().height(52.dp).clip(shape).background(if (on) PanelHigh else Panel).then(if (on) Modifier.border(1.5.dp, Teal, shape) else Modifier)
        .clickable(onClick = onClick).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = if (on) Teal else Mate.text, modifier = Modifier.size(24.dp))
        Text(label, color = Mate.text, fontSize = Mate.body, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/** System L-147 V6: the view just saved, named for a few seconds above the controls; a tap takes it away. */
@Composable
internal fun SavedViewCard(name: String, modifier: Modifier, gone: () -> Unit) {
    LaunchedEffect(name) { kotlinx.coroutines.delay(4_000); gone() }
    Row(modifier.widthIn(max = 620.dp).clip(RoundedCornerShape(18.dp)).background(Mate.cardSolid).clickable(onClick = gone).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Rounded.Bookmarks, null, tint = Teal, modifier = Modifier.size(28.dp))
        Text(stringResource(R.string.idmate_view_saved, name), color = Mate.text, fontSize = Mate.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
