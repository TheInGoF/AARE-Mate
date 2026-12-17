// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import net.prototux.aare.R
import net.prototux.aare.ui.car.CarUiState

// The messenger area: the people who wrote, and what can be done with a conversation.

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
    val resources = LocalResources.current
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
                Text(stringResource(if (listener == null) R.string.idmate_messages_no_access else R.string.idmate_messages_empty), color = Mate.text, fontSize = Mate.title,
                    textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(if (listener == null) R.string.idmate_messages_no_access_hint else R.string.idmate_messages_empty_hint), color = TextDim,
                    fontSize = Mate.body, textAlign = TextAlign.Center)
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
                            Text(n.name.take(1).uppercase(), color = Mate.text, fontSize = Mate.title, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(n.name, color = if (on) Mate.onAccentContainer else Mate.text, fontSize = Mate.body, fontWeight = FontWeight.Medium,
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
                    Text(stringResource(R.string.idmate_dictate_answer), color = Ink, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                }
                actions.forEach { (label, act) ->
                    Box(Modifier.weight(1f).height(72.dp).clip(RoundedCornerShape(18.dp)).background(PanelHigh).clickable(onClick = act),
                        contentAlignment = Alignment.Center) {
                        // three keys share the width: a long word ("Als gelesen markieren") takes a second line or ends in "…",
                        // never cut off unseen on a narrow screen (I-192)
                        Text(label, color = Mate.text, fontSize = Mate.heading, fontWeight = FontWeight.SemiBold, maxLines = 2,
                            lineHeight = Mate.heading * 1.15f, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 8.dp))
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
                say(resources.getString(if (ok) R.string.idmate_dictate_sent else R.string.idmate_dictate_not_sent))
            }, close = { answering = null })
    }
    }
}
