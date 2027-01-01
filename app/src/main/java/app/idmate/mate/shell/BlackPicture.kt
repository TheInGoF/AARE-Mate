// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import android.graphics.Bitmap
import android.media.AudioManager
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.idmate.mate.theme.Mate
import kotlinx.coroutines.delay
import net.prototux.aare.R

/**
 * System L-155 (Prime Video): film apps may allow their films on the device's own screen only; on Mate's display for the car
 * Android then shows black while the sound goes on. Mate leaves that protection alone, but says what it is: [look] by look,
 * black for a while with sound is such a film - a short dark scene is not.
 */
internal class BlackPicture {
    private var dark = 0
    private var bright = 0
    var protected = false
        private set

    fun look(black: Boolean, sounds: Boolean): Boolean {
        if (black && sounds) { dark++; bright = 0 } else if (!black) { bright++; dark = 0 }
        if (dark >= DARK_LOOKS) protected = true
        // the app's own controls over the film are seen for a moment: the hint does not come and go with them
        else if (bright >= BRIGHT_LOOKS) protected = false
        return protected
    }

    companion object {
        const val EVERY_MS = 2_000L
        /** 10 seconds without any light at all. */
        private const val DARK_LOOKS = 5
        private const val BRIGHT_LOOKS = 4
        private const val LIGHT = 10

        /** Not one pixel with light. */
        fun black(pixels: IntArray): Boolean = pixels.all { (it shr 16 and 0xFF) < LIGHT && (it shr 8 and 0xFF) < LIGHT && (it and 0xFF) < LIGHT }

        /** Looks at the small picture of [view] until cancelled; [tell]: the film is protected, or is seen again. */
        suspend fun watch(view: () -> TextureView?, tell: (Boolean) -> Unit) {
            val seen = BlackPicture()
            val small = Bitmap.createBitmap(48, 27, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(small.width * small.height)
            while (true) {
                delay(EVERY_MS)
                val v = view()?.takeIf { it.isAvailable } ?: continue
                val before = seen.protected
                v.getBitmap(small)
                small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
                val now = seen.look(black(pixels), v.context.getSystemService(AudioManager::class.java)?.isMusicActive == true)
                if (now != before) tell(now)
            }
        }
    }
}

/** On the black picture: why nothing is seen. No touch is taken from the app. */
@Composable
internal fun ProtectedHint(small: Boolean) {
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(if (small) R.string.cinema_protected_short else R.string.cinema_protected), color = Mate.text,
            fontSize = if (small) Mate.caption else Mate.heading, textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 760.dp).clip(RoundedCornerShape(20.dp)).background(Mate.cardSolid).padding(if (small) 12.dp else 24.dp))
    }
}
