// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare

import androidx.core.content.edit
import app.idmate.mate.sound.CarEq
import net.prototux.aare.Settings.Companion.APP_SCALES
import net.prototux.aare.Settings.Companion.SHELL_BASE

/** Cars AARE connected to: name to the last connection time (ms). */
val Settings.knownCars: Map<String, Long>
    get() = prefs.getStringSet("known_cars", emptySet()).orEmpty().mapNotNull { e ->
        val i = e.lastIndexOf('\t')
        if (i <= 0) null else e.substring(0, i) to (e.substring(i + 1).toLongOrNull() ?: 0L)
    }.toMap()

fun Settings.rememberCar(name: String) {
    if (name.isBlank()) return
    val cars = knownCars + (name to System.currentTimeMillis())
    prefs.edit { putStringSet("known_cars", cars.map { (n, t) -> "$n\t$t" }.toSet()) }
}

/**
 * The one size of the car screen for a car, in percent (O134): Mate's own screen, the cards and lists Mate
 * draws for other apps, their maps and apps that draw themselves all follow it. Kept for each car, since
 * screens differ; a car not set yet takes the value set last. A car set with the two earlier sizes
 * ("Mate" and "foreign apps") keeps how it looked: its size comes from Mate's, see [SHELL_BASE].
 */
fun Settings.size(car: String): Int {
    val stored = prefs.getInt("size:$car", prefs.getInt("size", 0))
    if (stored > 0) return stored.coerceIn(APP_SCALES.first(), APP_SCALES.last())
    val mate = prefs.getInt("mate_scale:$car", prefs.getInt("mate_scale", (100 * SHELL_BASE).toInt()))
    return APP_SCALES.minBy { kotlin.math.abs(it - mate / SHELL_BASE) }
}

fun Settings.setSize(car: String, percent: Int) = prefs.edit {
    // the trim is fixed first, or it would be worked out anew from the earlier sizes against the new size
    val trim = appTrim(car)
    if (car.isNotBlank()) { putInt("size:$car", percent); putInt("app_trim:$car", trim) }
    putInt("size", percent); putInt("app_trim", trim)
}

/**
 * Foreign apps against Mate, in steps from -2 (smaller) to 2 (larger), per car: the fine tuning beside
 * the one size, for an app that comes out too large or too small in this car ([TRIMS]).
 */
fun Settings.appTrim(car: String): Int {
    // A car set with the earlier "size of foreign apps" starts at "same": that size was lowered against cards
    // drawn too large, which are in the common measure now (O151).
    return prefs.getInt("app_trim:$car", prefs.getInt("app_trim", 0)).coerceIn(-2, 2)
}

fun Settings.setAppTrim(car: String, steps: Int) = prefs.edit {
    val size = size(car)
    if (car.isNotBlank()) { putInt("app_trim:$car", steps); putInt("size:$car", size) }
    putInt("app_trim", steps); putInt("size", size)
}

/** Mate's sound filter (O50) for this car: on or off, and the gain of each band in dB; per car like [size]. */
fun Settings.eqOn(car: String): Boolean = prefs.getBoolean("eq_on:$car", prefs.getBoolean("eq_on", false))

fun Settings.eqGains(car: String): FloatArray {
    val v = prefs.getString("eq_gains:$car", null) ?: prefs.getString("eq_gains", null).orEmpty()
    val parts = v.split(',').mapNotNull { it.trim().toFloatOrNull() }
    return FloatArray(CarEq.BANDS.size) { parts.getOrElse(it) { 0f } }
}

fun Settings.setEq(car: String, on: Boolean, gains: FloatArray) = prefs.edit {
    val v = gains.joinToString(",") { if (it % 1f == 0f) it.toInt().toString() else it.toString() }
    if (car.isNotBlank()) { putBoolean("eq_on:$car", on); putString("eq_gains:$car", v) }
    putBoolean("eq_on", on)
    putString("eq_gains", v)
}

/** The settings kept per car, as "<key>:<car>". */
internal val PER_CAR_KEYS = listOf("size", "app_trim", "mate_scale", "eq_on", "eq_gains")

fun Settings.forgetCar(name: String) {
    prefs.edit {
        putStringSet("known_cars", (knownCars - name).map { (n, t) -> "$n\t$t" }.toSet())
        // System I-172: forgotten means its own values too, or the same car connected again has them back
        if (name.isNotBlank()) PER_CAR_KEYS.forEach { remove("$it:$name") }
    }
}
