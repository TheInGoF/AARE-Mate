// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** System I-159 ("dass man akustisch hört: okay, es ist wirklich zu Ende, das Telefonat"): the end sound - short, audible. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class CarRingtoneEndedTest {
    @Test fun aShortAudibleSound() {
        val pcm = CarRingtone.renderEnded()
        assertEquals("three quarters of a second", (0.75 * 44_100).toInt(), pcm.size)
        assertTrue("loud enough to be heard", pcm.maxOf { kotlin.math.abs(it.toInt()) } > 20_000)
        assertEquals("quiet at its end (no click)", 0, pcm.takeLast(200).maxOf { kotlin.math.abs(it.toInt()) } / 1000)
    }
}
