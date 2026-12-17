// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.sound

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import net.prototux.aare.R

/**
 * Mate EQ (System L-118, E-056, 29.11.2026: "am obersten Bereich erstmal den Equalizer einstellen … die vorgespeicherten
 * und seine eigenen Presets … wenn man etwas ändert, kommt ein Speichern-Knopf … nicht von den voreingestellten etwas
 * ändern. Darunter die Anzeige, welches Preset-Modul gerade läuft, Hörbuch, Sprache oder Musik, damit man das
 * kontrollieren oder umschalten kann"): the presets of the kind that plays and the ten bands, heard at once while
 * shaped; "Speichern" keeps them as an own preset (a built-in one stays as it is); below, the kind that plays now and
 * by which app - switched by hand until the next app plays, the automatic choice unchanged. Usable while driving.
 */
@Composable
internal fun MateEqScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    // what plays changes from outside (another app, a kind by hand): looked at again every second
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1_000); tick++ } }
    val playing = CarSound.playing
    val kind = remember(tick, playing) { CarSound.kindNow(ctx) }
    val byHand = CarSound.handKind != null
    val presetKey = remember(tick, kind) { CarSound.presetKey(ctx, kind) }
    val presets = remember(tick) { CarSound.presets(ctx) }
    val current = presets.firstOrNull { it.key == presetKey } ?: CarSound.BUILT_IN.first()
    // the bands being shaped, heard at once; null: the preset as it is
    var draft by remember(presetKey, kind) { mutableStateOf<FloatArray?>(null) }
    val shown = draft ?: current.gains
    var filterOn by remember(tick) { mutableStateOf(CarSound.filterOn(ctx)) }
    // leaving Mate EQ without saving: the preset as it was
    DisposableEffect(Unit) { onDispose { CarSound.tryGains(ctx, null) } }
    val appLabel = remember(playing) { playing?.let { p -> runCatching {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(p, 0)).toString() }.getOrNull() } }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = net.prototux.aare.host.templates.LocalCarBottomInset.current + 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.mate_eq_label), style = MaterialTheme.typography.headlineSmall, color = Mate.text,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.mate_eq_filter), style = MaterialTheme.typography.titleMedium, color = Mate.textDim)
            Spacer(Modifier.size(12.dp))
            Switch(filterOn, { on -> filterOn = on; CarSound.setFilter(ctx, on) })
        }
        if (!filterOn) Text(stringResource(R.string.mate_eq_off_hint), style = MaterialTheme.typography.bodyMedium, color = Mate.warn)

        // the presets: the built-in ones, then the driver's own
        Text(stringResource(R.string.mate_eq_preset_for, kindName(kind)), style = MaterialTheme.typography.labelLarge, color = Mate.textDim)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (p in presets) {
                val on = p.key == presetKey && draft == null
                Box(Modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).background(if (on) Mate.accent else Mate.surface)
                    .clickable { draft = null; CarSound.tryGains(ctx, null); CarSound.setPreset(ctx, kind, p.key); tick++ }
                    .padding(horizontal = 20.dp, vertical = 14.dp), contentAlignment = Alignment.Center) {
                    Text((if (p.own) "★ " else "") + presetName(p), style = MaterialTheme.typography.titleMedium,
                        color = if (on) Mate.onAccent else Mate.text, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }

        // the ten bands
        Row(Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(20.dp)).background(Mate.surface).padding(vertical = 12.dp, horizontal = 8.dp)) {
            CarEq.BANDS.forEachIndexed { i, hz ->
                Column(Modifier.weight(1f).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    val db = shown.getOrElse(i) { 0f }
                    Text(CarEq.bandLabel(db, resources.configuration.locales[0]),
                        style = MaterialTheme.typography.labelLarge, color = if (draft != null) Mate.accent else Mate.text)
                    BandSlider(db, Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp)) { v ->
                        val g = (draft ?: current.gains).copyOf().also { it[i] = v }
                        draft = g; CarSound.tryGains(ctx, g)
                    }
                    Text(if (hz >= 1000) "${hz / 1000}k" else "$hz", style = MaterialTheme.typography.labelMedium, color = Mate.textDim)
                }
            }
        }

        // shaped: saved as an own preset (a built-in one is never changed), or dropped
        draft?.let { g ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EqButton(stringResource(if (current.own) R.string.mate_eq_save else R.string.mate_eq_save_new), true, Modifier.weight(1f)) {
                    val name = if (current.own) current.name.orEmpty() else resources.getString(R.string.mate_eq_own_name, CarSound.ownPresets(ctx).size + 1)
                    val key = CarSound.saveOwn(ctx, name, g)
                    CarSound.tryGains(ctx, null); CarSound.setPreset(ctx, kind, key); draft = null; tick++
                    net.prototux.aare.DiagLog.add("Mate EQ: own preset \"$name\" saved for ${kind.key}", area = "AUDIO")
                }
                if (current.own) EqButton(stringResource(R.string.mate_eq_save_new), false, Modifier.weight(1f)) {
                    val name = resources.getString(R.string.mate_eq_own_name, CarSound.ownPresets(ctx).size + 1)
                    val key = CarSound.saveOwn(ctx, name, g)
                    CarSound.tryGains(ctx, null); CarSound.setPreset(ctx, kind, key); draft = null; tick++
                }
                EqButton(stringResource(R.string.mate_eq_discard), false, Modifier.weight(1f)) { draft = null; CarSound.tryGains(ctx, null) }
            }
        }

        // what plays now and the kind it goes by; switched by hand until the next app plays
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Mate.surface).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.mate_eq_now, listOfNotNull(kindName(kind), appLabel).joinToString(" · ") +
                if (byHand) " (" + stringResource(R.string.mate_eq_by_hand) + ")" else ""),
                style = MaterialTheme.typography.titleMedium, color = Mate.text)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (k in listOf(CarSound.Kind.MUSIC, CarSound.Kind.BOOK, CarSound.Kind.PODCAST, CarSound.Kind.FILM))
                    EqButton(kindName(k), k == kind, Modifier.weight(1f)) {
                        CarSound.setHandKind(ctx, if (playing != null && CarSound.kind(ctx, playing) == k) null else k); draft = null; tick++
                    }
            }
            Text(stringResource(R.string.mate_eq_kind_hint), style = MaterialTheme.typography.bodySmall, color = Mate.textDim)
        }
    }
}

@Composable
private fun kindName(k: CarSound.Kind) = stringResource(when (k) {
    CarSound.Kind.MUSIC, CarSound.Kind.NAVI -> R.string.sound_kind_music
    CarSound.Kind.BOOK -> R.string.sound_kind_book
    CarSound.Kind.PODCAST -> R.string.sound_kind_podcast
    CarSound.Kind.FILM -> R.string.sound_kind_film
})

@Composable
private fun presetName(p: CarSound.Preset): String = p.name?.takeIf { p.own } ?: stringResource(when (p.key) {
    "bass" -> R.string.sound_preset_bass; "treble" -> R.string.sound_preset_treble; "voice" -> R.string.sound_preset_voice
    "jazz" -> R.string.sound_preset_jazz; "rock" -> R.string.sound_preset_rock; "pop" -> R.string.sound_preset_pop
    "classic" -> R.string.sound_preset_classic; "book" -> R.string.sound_preset_book
    "podcast" -> R.string.sound_preset_podcast; else -> R.string.sound_preset_flat
})

@Composable
private fun EqButton(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp)).background(if (on) Mate.accent else Mate.surfaceHigh)
        .clickable(onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.titleMedium, color = if (on) Mate.onAccent else Mate.text,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1)
    }
}

/**
 * One band, upright: [CarEq.MIN_DB] at the bottom, [CarEq.MAX_DB] at the top, half decibels; a touch sets it where the
 * finger is and drags it on. The line at 0 dB, the bar from there to the value.
 */
@Composable
private fun BandSlider(db: Float, modifier: Modifier, onChange: (Float) -> Unit) {
    val change by rememberUpdatedState(onChange)
    val accent = Mate.accent; val track = Mate.textDim.copy(alpha = 0.35f); val zero = Mate.textDim
    Box(modifier.pointerInput(Unit) {
        fun at(y: Float): Float {
            val f = 1f - (y / size.height).coerceIn(0f, 1f)
            val v = CarEq.MIN_DB + f * (CarEq.MAX_DB - CarEq.MIN_DB)
            return (Math.round(v * 2f) / 2f).coerceIn(CarEq.MIN_DB.toFloat(), CarEq.MAX_DB.toFloat())
        }
        awaitEachGesture {
            val down = awaitFirstDown()
            change(at(down.position.y)); down.consume()
            while (true) {
                val e = awaitPointerEvent()
                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                change(at(c.position.y)); c.consume()
            }
        }
    }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 10.dp.toPx(); val x = size.width / 2 - w / 2
            fun y(v: Float) = size.height * (1f - (v - CarEq.MIN_DB) / (CarEq.MAX_DB - CarEq.MIN_DB))
            drawRoundRect(track, Offset(x, 0f), Size(w, size.height), CornerRadius(w / 2))
            val y0 = y(0f); val y1 = y(db)
            drawRoundRect(accent, Offset(x, minOf(y0, y1)), Size(w, kotlin.math.abs(y1 - y0).coerceAtLeast(2f)), CornerRadius(w / 2))
            drawLine(zero, Offset(x - 8.dp.toPx(), y0), Offset(x + w + 8.dp.toPx(), y0), strokeWidth = 2.dp.toPx())
            drawCircle(accent, radius = 14.dp.toPx(), center = Offset(size.width / 2, y1))
        }
    }
}
