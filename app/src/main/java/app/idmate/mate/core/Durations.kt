// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import net.prototux.aare.R
import kotlin.math.roundToInt

/**
 * A duration as Mate shows it, one way for all (I-188: the route preview had "1 h 05" and "1:05 h" side by side, the
 * plan "1 h 05 min", each with the units in the code): "48 min" below an hour, then "1 h 05 min" - [short] "1 h 05"
 * where room is tight (route cards, figures). Never less than [atLeast] minutes.
 */
object Durations {
    fun text(res: Resources, minutes: Double, short: Boolean = false, atLeast: Int = 1): String {
        val m = minutes.roundToInt().coerceAtLeast(atLeast)
        return when {
            m < 60 -> res.getString(R.string.duration_min, m)
            short -> res.getString(R.string.duration_h_min_short, m / 60, m % 60)
            else -> res.getString(R.string.duration_h_min, m / 60, m % 60)
        }
    }
}

/** [Durations.text] in a composable. */
@Composable
@ReadOnlyComposable
fun duration(minutes: Double, short: Boolean = false, atLeast: Int = 1): String =
    Durations.text(LocalContext.current.resources, minutes, short, atLeast)
