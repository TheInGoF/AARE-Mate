// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.search

import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.SortByAlpha
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.core.distance
import app.idmate.mate.language.Clock
import app.idmate.mate.navi.map.NaviPins
import app.idmate.mate.navi.map.PanelHeader
import app.idmate.mate.theme.Mate
import net.prototux.aare.R

/**
 * Choosing a destination in the car (O169, O228): the lists are tiles (NaviSteps); a list's places (Navi L-030): the pinned ones on top (O201), then the others in the list's order - by use (the
 * last 30 days by how often, then by when last), A to Z, or by distance from the car (the distance on each row). The
 * order is chosen in the row under the title and kept for the list (a holiday list stays by distance).
 */
@Composable
internal fun NaviPlaces(book: Places.Book, category: Places.Category, here: org.maplibre.spatialk.geojson.Position?,
                        onPlace: (Places.Place) -> Unit, onOrder: (Places.Order) -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    PanelHeader(category.name, onBack, onClose)
    Spacer(Modifier.size(12.dp))
    // the position only for "by distance", and taken once (I-188: while guiding the list was sorted anew 30-60 times a
    // second, by name and use too, and by distance its rows moved under the finger); a new one when the order changes
    // or the position comes or goes
    val at = remember(category.order, here != null) { here?.takeIf { category.order == Places.Order.DISTANCE }?.let { it.latitude to it.longitude } }
    val sorted = remember(book, category, at) { Places.sorted(book, category.id, category.order, at) }
    if (sorted.pinned.isEmpty() && sorted.others.isEmpty()) {
        Text(stringResource(R.string.mate_navi_list_empty), style = MaterialTheme.typography.titleMedium, color = Mate.textDim)
        return
    }
    OrderRow(category.order, onOrder)
    // by distance without a position: by use, and said so
    if (category.order == Places.Order.DISTANCE && sorted.order != Places.Order.DISTANCE)
        Text(stringResource(R.string.mate_navi_order_no_position), Modifier.padding(top = 8.dp, start = 4.dp),
            style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
    Spacer(Modifier.size(8.dp))
    val km = { p: Places.Place -> if (sorted.order == Places.Order.DISTANCE && at != null) Places.metres(at.first, at.second, p.lat, p.lon) / 1000 else null }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (sorted.pinned.isNotEmpty()) {
            item { SectionLabel(stringResource(R.string.mate_navi_pinned)) }
            items(sorted.pinned, key = { "p" + it.id }) { PlaceRow(it, Mate.accent, km(it)) { onPlace(it) } }
            if (sorted.others.isNotEmpty()) item { SectionLabel(stringResource(R.string.mate_navi_other_places)) }
        }
        items(sorted.others, key = { it.id }) { PlaceRow(it, Mate.text, km(it)) { onPlace(it) } }
    }
}

/** The list's order: three wide buttons in a row, the chosen one lit (at least 56 dp high, as all tap areas in the car). */
@Composable
private fun OrderRow(order: Places.Order, onOrder: (Places.Order) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Triple(Places.Order.USE, Icons.Rounded.History, R.string.places_order_use),
            Triple(Places.Order.NAME, Icons.Rounded.SortByAlpha, R.string.places_order_name),
            Triple(Places.Order.DISTANCE, Icons.Rounded.NearMe, R.string.places_order_distance)).forEach { (o, icon, label) ->
            val on = o == order
            Row(Modifier.weight(1f).heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp)).background(if (on) Mate.accentContainer else Mate.surface)
                .clickable { onOrder(o) }.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                Icon(icon, null, tint = if (on) Mate.onAccentContainer else Mate.textDim, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(label), style = MaterialTheme.typography.titleMedium, color = if (on) Mate.text else Mate.textDim,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, Modifier.padding(top = 8.dp, bottom = 2.dp, start = 4.dp), style = MaterialTheme.typography.labelLarge, color = Mate.textDim)
}

@Composable
private fun PlaceRow(p: Places.Place, color: Color, km: Double? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).clip(RoundedCornerShape(16.dp)).background(Mate.surface).clickable(onClick = onClick)
        .padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(p.name, style = MaterialTheme.typography.titleLarge, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.address.isNotBlank()) Text(p.address, style = MaterialTheme.typography.bodyMedium, color = Mate.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // by distance: how far, as the crow flies
        if (km != null) Text(distance(km * 1000),
            Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium, color = Mate.textDim)
    }
}

/** The destinations reached of late, newest first; their pins stand on the map while this list is open. */
@Composable
internal fun NaviRecent(pins: List<NaviPins.Pin>, onPick: (NaviPins.Pin) -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    PanelHeader(stringResource(R.string.mate_navi_recent), onBack, onClose)
    Spacer(Modifier.size(12.dp))
    // "Heute, 22:24" / "Gestern, 18:35" / "16.11.2026" - quicker to read than a full stamp (O211)
    val today = stringResource(R.string.mate_navi_today); val yesterday = stringResource(R.string.mate_navi_yesterday)
    val l = LocalConfiguration.current.locales[0]
    fun whenText(t: Long): String {
        val d = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault())
        val days = java.time.temporal.ChronoUnit.DAYS.between(d.toLocalDate(), java.time.LocalDate.now())
        val time = Clock.format(t)
        return when (days) { 0L -> "$today, $time"; 1L -> "$yesterday, $time"
            else -> d.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.SHORT).withLocale(l)) }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // keyed by place in the list: older pins were all saved with the same time (a duplicate key brought Mate down)
        items(pins.size, key = { it }) { i -> val p = pins[i]
            Column(Modifier.fillMaxWidth().heightIn(min = 76.dp).clip(RoundedCornerShape(16.dp)).background(Mate.surface).clickable { onPick(p) }
                .padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
                Text(p.name.ifBlank { stringResource(R.string.places_on_map) }, style = MaterialTheme.typography.titleLarge, color = Mate.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (p.time > 0) Text(whenText(p.time), style = MaterialTheme.typography.bodyMedium, color = Mate.textDim)
            }
        }
    }
}


