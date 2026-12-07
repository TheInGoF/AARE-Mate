// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import net.prototux.aare.R
import java.util.Locale
import kotlin.math.roundToInt

/**
 * A distance as Mate's lists show it, one way for all (I-187: places, route strip and search each had their own, the
 * places list showed "0,0 km" under 50 m and "10,0 km" just under 10 km): metres below a kilometre in [step]s (to the
 * nearest step, or cut down when not [rounded]), never "1000 m"; one decimal below 9.95 km, whole kilometres above.
 */
object Distances {
    fun text(res: Resources, m: Double, step: Int = 10, rounded: Boolean = true, locale: Locale = Locale.getDefault()): String {
        val metres = ((if (rounded) (m / step).roundToInt() else (m / step).toInt()) * step).coerceAtLeast(0)
        return when {
            metres < 1000 -> res.getString(R.string.distance_m, metres)
            m < 9_950 -> res.getString(R.string.distance_km, String.format(locale, "%.1f", m / 1000))
            else -> res.getString(R.string.distance_km, String.format(locale, "%d", (m / 1000).roundToInt()))
        }
    }
}

/** [Distances.text] in a composable. */
@Composable
@ReadOnlyComposable
fun distance(m: Double, step: Int = 10, rounded: Boolean = true): String = Distances.text(LocalContext.current.resources, m, step, rounded)
