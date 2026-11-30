// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SpaceDashboard
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.idmate.mate.carlink.ProjectedInput
import app.idmate.mate.kit.Mate
import app.idmate.mate.navi.guide.NaviKeep
import app.idmate.mate.speech.VoiceAssistant
import kotlinx.coroutines.delay
import net.prototux.aare.R
import net.prototux.aare.ui.car.CarActions
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarScreen
import net.prototux.aare.ui.car.CarUiState
import net.prototux.aare.ui.car.PhoneStatusIcons
import net.prototux.aare.ui.car.TitleLine

/**
 * The keyboard for a projected app's text field (O97): Maps' search, typed here and handed to Maps as a search.
 * While driving it works in bursts like the music search - 5 s of typing from the first key, then 5 s of rest.
 */
@Composable
internal fun ProjectedKeyboard(driving: Boolean, modifier: Modifier) {
    val input = ProjectedInput
    var typing by remember { mutableStateOf(false) }
    var rest by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(typing, driving) { if (typing && driving) { delay(5_000); typing = false; rest = 5 } }
    LaunchedEffect(rest > 0) { while (rest > 0) { delay(1_000); rest-- } }
    // the width comes from the caller: the driver's part of the screen (test drive U1)
    Column(modifier.fillMaxHeight(0.88f).padding(16.dp).clip(RoundedCornerShape(22.dp)).background(Ink).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(Mate.plate).clickable { input.close() }, contentAlignment = Alignment.Center) {
                Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.idmate_dictate_cancel), tint = Color.White, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.width(16.dp))
            Text(input.text.ifEmpty { input.hint.orEmpty() }, color = if (input.text.isEmpty()) TextDim else Color.White, fontSize = Mate.display, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Mate.plate).padding(horizontal = 20.dp, vertical = 12.dp))
        }
        Spacer(Modifier.height(12.dp))
        if (driving && rest > 0) Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.search_attention, rest), color = TextDim, fontSize = Mate.title)
        } else net.prototux.aare.media.CarKeyboard(
            onText = { input.text += it; if (driving) typing = true },
            onBackspace = { input.text = input.text.dropLast(1) },
            onClear = { input.text = "" },
            onSearch = { input.submit() },
            searchEnabled = input.text.isNotBlank(),
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
    }
}
/** The controls on their dimmed patch. Left-hand drive: voice, area, time, status from the left; mirrored otherwise. */
@Composable
internal fun Controls(
    state: CarUiState, actions: CarActions, areas: List<Area>, overview: Boolean, switcher: Boolean, modifier: Modifier,
    mediaFront: Boolean, title: TitleLine?, playing: Boolean?, toggleSplit: () -> Unit, showPlaying: () -> Unit, call: (() -> Unit)?,
    naviFront: Boolean = false, toggle: () -> Unit,
) {
    val current = if (overview) null else areas.firstOrNull { it.selected }
    // The one microphone (O103): what it listens for follows the area in front - a destination for the navigation
    // app on screen, a music wish in Mate Musik; elsewhere, and on a long press, the phone's assistant.
    val voice: @Composable () -> Unit = {
        val ctx = LocalContext.current
        val va = VoiceAssistant.phase
        val thinking = va == VoiceAssistant.Phase.THINK
        val on = state.listening || va in setOf(VoiceAssistant.Phase.THINK,
            VoiceAssistant.Phase.LISTEN, VoiceAssistant.Phase.ASK)
        val musicFront = mediaFront && net.prototux.aare.media.MediaControls.voice
        // the face stays 40 dp; it is hit over the bar's whole height and 56 dp wide (18.11.2026: 8 mm were too small)
        Box(Modifier.fillMaxHeight().widthIn(min = 56.dp)
            .pointerInput(naviFront, musicFront) {
                detectTapGestures(
                    // 18.11.2026 ("ich möchte mich von Googles Spracherkennung trennen"): Whisper and Mate's commands; what is
                    // said without a command word goes where the screen is (a place, music). A long press: the phone's assistant.
                    onTap = {
                        VoiceAssistant.tap(ctx, when {
                            naviFront -> VoiceAssistant.Hint.NAVI
                            musicFront -> VoiceAssistant.Hint.MUSIC
                            else -> VoiceAssistant.Hint.NONE
                        })
                    },
                    onLongPress = { actions.assistant() },
                )
            }, contentAlignment = Alignment.Center) {
          Box(Modifier.size(40.dp).clip(CircleShape).background(if (on) Teal else PanelHigh), contentAlignment = Alignment.Center) {
            if (thinking) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = Ink, strokeWidth = 2.5.dp)
            else Icon(Icons.Rounded.Mic, stringResource(R.string.idmate_voice), tint = if (on) Ink else Color.White, modifier = Modifier.size(20.dp))
          }
        }
    }
    // The one button: names what is in front, opens the switcher.
    val areaButton: @Composable () -> Unit = {
        BarHit(toggle) { Row(
            Modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(if (switcher) PanelHigh else Mate.plate)
                .clickable(onClick = toggle).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // The app that fills the area, by its own name and logo - "Podimo", not "Musik" (O163); the area's name
            // where none is in front (dashboard, messenger, the overview).
            val front = (state.screen as? CarScreen.App)?.let { state.app(it.appId) }
                ?.takeIf { current != null && (current.icon == Icons.Rounded.Navigation || current.icon == Icons.Rounded.MusicNote) }
            val logo = front?.icon ?: current?.logo
            if (logo != null) Image(logo.asImageBitmap(), null, Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)))
            else Icon(current?.icon ?: if (overview) Icons.Rounded.Apps else Icons.Rounded.SpaceDashboard, null, tint = Teal, modifier = Modifier.size(20.dp))
            Text(front?.label ?: current?.label ?: stringResource(if (overview) R.string.idmate_apps else R.string.idmate_areas), color = Color.White, fontSize = Mate.body, fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
            Icon(Icons.Rounded.ExpandLess, null, tint = Mate.textSoft, modifier = Modifier.size(18.dp))
        } }
    }
    // Something is playing: its sign in the controls. A tap opens what is playing, a long press puts it next to the navigation.
    val nowPlaying: @Composable () -> Unit = {
        val on = playing == true
        Box(Modifier.fillMaxHeight().widthIn(min = 56.dp)
            .pointerInput(Unit) { detectTapGestures(onTap = { showPlaying() }, onLongPress = { toggleSplit() }) }, contentAlignment = Alignment.Center) {
          Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (on) Teal else Mate.plate), contentAlignment = Alignment.Center) {
            Icon(if (state.nowPlaying?.playing == true) Icons.Rounded.GraphicEq else Icons.Rounded.MusicNote,
                stringResource(R.string.idmate_split), tint = if (on) Ink else Teal, modifier = Modifier.size(22.dp))
          }
        }
    }
    // A call is on: its green sign; a tap shows the call card.
    val onCall: @Composable () -> Unit = {
        BarHit(call ?: {}) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(CallGreen).clickable(onClick = call ?: {}), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Call, stringResource(R.string.idmate_call_on), tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
    }
    val rhd = state.driverOnRight
    val gap: @Composable () -> Unit = { Spacer(Modifier.width(12.dp)) }
    // Play/pause and next always at the driver's corner, on every screen: no reaching across a wide display.
    // They stay while something plays and after a pause too (B9: one tap on play goes on after a call or a few
    // kilometres); they shrink to nothing only when the app has ended its session.
    val np = state.nowPlaying
    var mediaShown by remember { mutableStateOf(false) }
    LaunchedEffect(playing != null, np?.playing) {
        when {
            playing == null || np == null -> mediaShown = false
            else -> mediaShown = true
        }
    }
    val playPause: @Composable () -> Unit = {
        val on = np?.playing == true
        BarHit({ actions.mediaPlayPause() }) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(Teal).clickable { actions.mediaPlayPause() }, contentAlignment = Alignment.Center) {
                Icon(if (on) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(if (on) R.string.media_action_pause else R.string.media_action_play),
                    tint = Ink, modifier = Modifier.size(26.dp))
            }
        }
    }
    val next: @Composable () -> Unit = {
        BarHit({ actions.mediaNext() }) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(Mate.plate).clickable { actions.mediaNext() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.SkipNext, stringResource(R.string.media_action_next), tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
    }
    // audio books and podcasts are wound, not skipped (O158): -10 s before, +30 s after play/pause
    val longForm = np != null && (np.durationMs >= 15 * 60_000L || state.app(np.appId)?.packageName?.let { pkg ->
        AUDIO_BOOK_APPS.containsMatchIn(pkg) || PODCAST_APPS.containsMatchIn(pkg) } == true)
    val back10: @Composable () -> Unit = {
        BarHit({ actions.mediaSeekBy(-10_000) }) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(Mate.plate).clickable { actions.mediaSeekBy(-10_000) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Replay10, stringResource(R.string.media_action_back10), tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
    }
    val fwd30: @Composable () -> Unit = {
        BarHit({ actions.mediaSeekBy(30_000) }) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(Mate.plate).clickable { actions.mediaSeekBy(30_000) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Forward30, stringResource(R.string.media_action_forward30), tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
    }
    val media: @Composable () -> Unit = {
        androidx.compose.animation.AnimatedVisibility(
            visible = mediaShown,
            // in: the bar makes room, then the buttons grow; out: the buttons shrink to a point, then the bar closes
            enter = androidx.compose.animation.expandHorizontally(androidx.compose.animation.core.tween(280)) +
                androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(240, delayMillis = 240), initialScale = 0.02f),
            exit = androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(260), targetScale = 0.02f) +
                androidx.compose.animation.shrinkHorizontally(androidx.compose.animation.core.tween(320, delayMillis = 260)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val inner = when {
                    longForm && mediaFront -> listOf(back10, gap, playPause, gap, fwd30)
                    longForm -> listOf(back10, gap, playPause, gap, fwd30, gap, nowPlaying)
                    mediaFront -> listOf(playPause, gap, next)
                    else -> listOf(playPause, gap, next, gap, nowPlaying)
                }
                if (!rhd) gap()
                (if (rhd) inner.reversed() else inner).forEach { it() }
                if (rhd) gap()
            }
        }
    }
    // from the driver's edge inwards; the gaps are parts of their own so that nothing is left behind by a part that is gone
    val parts = ArrayList<@Composable () -> Unit>()
    parts += voice
    parts += gap
    parts += areaButton
    // Mate Navi guiding behind another area: the next turn in the bar, as Android Auto shows it; a tap brings the map
    // read only with another area in front: the bar is not redrawn for every 10 m while the map shows the turn itself
    val turn = if (naviFront || !NaviKeep.guiding.value) null else NaviKeep.nextTurn.value
    // System L-004 ("Das soll für alle Navi-Apps gelten, insbesondere für die Google-Navigation"): another navigation
    // app's next turn the same way - a hosted app's trip (ABRP, Waze), else the phone app's guidance read from its
    // notification (Google Maps): its own arrow and the distance
    val hostedTurn = if (naviFront || turn != null) null else state.trip?.let { t ->
        val m = t.steps.firstOrNull()?.maneuver
        val d = t.stepTravelEstimates.firstOrNull()?.remainingDistance
        if (m != null && d != null) NaviKeep.NextTurn(m.type, m.roundaboutExitAngle, d) else null
    }
    val phoneTurn = if (naviFront || turn != null || hostedTurn != null) null else state.phoneGuidance
    if (hostedTurn != null || phoneTurn != null) {
        val navi = areas.firstOrNull { it.icon == Icons.Rounded.Navigation }
        parts += gap
        parts += {
          // the whole height of the bar is hit, as with its buttons (10 mm in the car; the 40 dp chip alone was 8 mm)
          BarHit({ navi?.open?.invoke() }) {
            Row(Modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(Mate.plate).clickable { navi?.open?.invoke() }
                .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hostedTurn != null) {
                    net.prototux.aare.host.templates.TurnGlyph(hostedTurn.type, hostedTurn.angle, 24.dp, Teal)
                    Text(net.prototux.aare.host.templates.CarFormat.distance(hostedTurn.distance.displayDistance, hostedTurn.distance.displayUnit),
                        color = Color.White, fontSize = Mate.body, fontWeight = FontWeight.SemiBold, maxLines = 1)
                } else phoneTurn?.let { g ->
                    g.arrow?.let { a -> androidx.compose.foundation.Image(remember(a) { a.asImageBitmap() }, null, Modifier.size(24.dp),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Teal)) }
                    Text(g.distance?.let { d -> d.shown + " " + d.unit.short } ?: g.primary.take(24),
                        color = Color.White, fontSize = Mate.body, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
          }
        }
    }
    if (turn != null) {
        val navi = areas.firstOrNull { it.icon == Icons.Rounded.Navigation }
        parts += gap
        parts += {
          BarHit({ navi?.open?.invoke() }) {
            Row(Modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(Mate.plate).clickable { navi?.open?.invoke() }
                .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // with a roundabout's exit angle, as the map and the head-up display show it
                net.prototux.aare.host.templates.TurnGlyph(turn.type, turn.angle, 24.dp, Teal)
                Text(net.prototux.aare.host.templates.CarFormat.distance(turn.distance.displayDistance, turn.distance.displayUnit),
                    color = Color.White, fontSize = Mate.body, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
          }
        }
    }
    val mc = net.prototux.aare.media.MediaControls
    if (mediaFront && (mc.search != null || mc.nowPlaying != null || mc.browse != null)) { parts += gap; parts += { net.prototux.aare.media.HostedMediaControls() } }
    if (call != null) { parts += gap; parts += onCall }
    // The player itself is on screen with its own play/pause and next: no second pair in the bar (O154). With the
    // navigation in front the music looks as everywhere else - buttons, sign and title (O191, decision of 16.11.2026)
    if (!(mediaFront && mc.playerShown)) parts += media
    // While a route is driven the car shows the time and the map the arrival: no clock, no message sign, no
    // reception and battery here (O154). What listens or watches stays - that is never hidden.
    if (!naviFront) {
        parts += gap
        parts += { Time() }
    }
    // Messages wait unread in the background: a teal sign beside the phone's status; a tap opens them.
    if (state.unseen > 0 && !naviFront) {
        val messages = areas.firstOrNull { it.icon == Icons.Rounded.Chat }
        parts += gap
        parts += {
            BarHit({ messages?.open?.invoke() }) {
                Box(Modifier.size(40.dp).clip(CircleShape).clickable { messages?.open?.invoke() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Chat, stringResource(R.string.idmate_tab_messages), tint = Teal, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
    parts += gap
    // beside reception and battery: what is listening or watching right now
    parts += { InUseDots() }
    if (!naviFront) parts += { PhoneStatusIcons(offline = Mate.warn) }
    // a film in front (Kino, 18.11.2026: "Ich hätte dann unten links eigentlich nur noch den Mikrofonknopf und das
    // Mate-Bedienfeld ohne die ganzen Zusatzinfos. Alles andere wäre aus"): the microphone and the area button, nothing else
    val cinemaFront = (state.screen as? CarScreen.App)?.let { sc -> state.app(sc.appId)?.kind == CarAppKind.STANDALONE } == true
    if (cinemaFront) { parts.clear(); parts += voice; parts += gap; parts += areaButton }
    // The bar, and - when a title is to be named - a slim strip that runs on from its lower edge, away from the
    // driver: the same dimmed patch, the bar's corner there left square and the step between them rounded.
    val r = 18.dp
    val barShape = when {
        title == null -> RoundedCornerShape(r)
        rhd -> RoundedCornerShape(topStart = r, topEnd = r, bottomEnd = r, bottomStart = 0.dp)
        else -> RoundedCornerShape(topStart = r, topEnd = r, bottomEnd = 0.dp, bottomStart = r)
    }
    val bar: @Composable () -> Unit = {
        Row(
            Modifier.height(ControlsHeight).clip(barShape).background(Dim).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            (if (rhd) parts.reversed() else parts).forEach { it() }
        }
    }
    val strip: @Composable () -> Unit = {
        if (title != null) Column(horizontalAlignment = if (rhd) Alignment.End else Alignment.Start) {
            val dim = Dim
            // the rounded step: what lies between the bar's side and the strip's top, less a quarter circle
            androidx.compose.foundation.Canvas(Modifier.size(TitleStep).then(if (rhd) Modifier.graphicsLayer { scaleX = -1f } else Modifier)) {
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(0f, 0f); lineTo(0f, size.height); lineTo(size.width, size.height)
                    arcTo(androidx.compose.ui.geometry.Rect(0f, -size.height, size.width * 2, size.height), 90f, 90f, false)
                    close()
                }
                drawPath(p, dim)
            }
            Row(
                Modifier.height(TitleHeight).widthIn(max = 560.dp)
                    .clip(if (rhd) RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp) else RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp))
                    .background(dim).padding(start = 12.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.GraphicEq, null, tint = Teal, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                // artist · title whole first (measured first, so it keeps its room), the album in what is left, dimmed
                Text(title.main, color = Mate.text, fontSize = Mate.caption, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                title.album?.let { a -> Text(" · $a", color = TextDim, fontSize = Mate.caption, maxLines = 1, softWrap = false,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)) }
            }
        }
    }
    Row(modifier.padding(ControlsMargin), verticalAlignment = Alignment.Bottom) {
        if (rhd) { strip(); bar() } else { bar(); strip() }
    }
}
/**
 * O211 (17.11.2026): a button of the bar is hit over the bar's whole height (56 dp), not only on its 40 dp face -
 * Google asks for 76 dp in the car; the look stays, a tap above or below the face counts too.
 */
@Composable
private fun BarHit(onClick: () -> Unit, content: @Composable () -> Unit) {
    // at least 56 dp wide too (18.11.2026, car with 183 dpi: the 40 dp faces were 8 mm - now 11.6 mm each way)
    Box(Modifier.fillMaxHeight().widthIn(min = 56.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center) { content() }
}
