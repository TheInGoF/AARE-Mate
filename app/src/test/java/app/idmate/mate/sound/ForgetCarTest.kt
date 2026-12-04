// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.sound

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import net.prototux.aare.Settings
import net.prototux.aare.eqOn
import net.prototux.aare.forgetCar
import net.prototux.aare.setEq
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** System I-172: a forgotten car loses its own values, another car keeps them. */
@RunWith(RobolectricTestRunner::class)
class ForgetCarTest {
    @Test fun forgottenCarLosesItsValues() {
        val c = ApplicationProvider.getApplicationContext<Context>()
        val s = Settings(c)
        s.setEq("A", true, FloatArray(CarEq.BANDS.size))
        s.setEq("B", true, FloatArray(CarEq.BANDS.size))
        s.setEq("", false, FloatArray(CarEq.BANDS.size)) // the fallback without a car: off
        assertTrue(s.eqOn("A"))
        s.forgetCar("A")
        assertFalse(s.eqOn("A"))
        assertTrue(s.eqOn("B"))
    }
}
