// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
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

/**
 * The tile of the saved views (18.11.2026: "im Bedienfeld eine Möglichkeit, gespeicherte Ansichten aufzurufen"): a tap
 * shows its list - each view takes its apps and its start, a split view its side and share - and, nearest to the tile,
 * "Aktuelle Ansicht speichern" (System L-147 V6), so the tile is always there. Read anew each time the switcher opens.
 */
@Composable
internal fun viewsArea(lastView: String?, pick: (MateViews.View) -> Unit, saveCurrent: () -> Unit): Area {
    val context = LocalContext.current
    val saved = remember { MateViews(context).all }
    val save = Choice(CarAppEntry(SAVE_VIEW_ID, "", stringResource(R.string.idmate_view_save), null, CarAppKind.TEMPLATED), false,
        draggable = false, glyph = Icons.Rounded.BookmarkAdd, pick = saveCurrent)
    val choices = saved.map { v ->
        Choice(CarAppEntry("view:" + v.name, "", v.name, null, CarAppKind.TEMPLATED), v.name == lastView, draggable = false) { pick(v) }
    } + save
    return Area(Icons.Rounded.Bookmarks, stringResource(R.string.idmate_views), false, choices = choices, tapShowsList = true, open = {})
}

private const val SAVE_VIEW_ID = "view-save"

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
