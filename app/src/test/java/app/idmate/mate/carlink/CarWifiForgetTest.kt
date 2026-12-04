// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * System I-163 (04.12.2026: "Das WLAN darf er nur einmal kurz anwählen, dann soll sich Shizuku verbinden und dann muss er
 * sich das WLAN gleich wieder rauslöschen"): which Wi-Fi is forgotten while the car is connected.
 */
@RunWith(RobolectricTestRunner::class)
class CarWifiForgetTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun theCarsWifiAtOnceWhateverAndroidSaysOfItsInternet() {
        assertTrue(CarWifiForget.forgetNow(car = "Car", joined = "Car", dead = false, lastedMs = 0))
    }

    @Test fun noOtherWifiOnceTheCarsIsKnown() {
        // at home in the garage, the car connected, the home Wi-Fi without internet for minutes
        assertFalse(CarWifiForget.forgetNow(car = "Car", joined = "Home", dead = true, lastedMs = 600_000))
    }

    @Test fun theCarNeverNamedItsWifiTheOldRule() {
        assertFalse(CarWifiForget.forgetNow(car = null, joined = "X", dead = true, lastedMs = 10_000))
        assertTrue(CarWifiForget.forgetNow(car = null, joined = "X", dead = true, lastedMs = CarWifiForget.AFTER_MS))
        assertFalse(CarWifiForget.forgetNow(car = null, joined = "X", dead = false, lastedMs = 600_000))
    }

    @Test fun theNameTheCarHandsOverIsKept() {
        assertNull(CarWifiForget.known(ctx))
        CarWifiForget.named(ctx, "")
        assertNull(CarWifiForget.known(ctx))
        CarWifiForget.named(ctx, "Car")
        assertEquals("Car", CarWifiForget.known(ctx))
    }

    @Test fun forgettingIsOnFromTheStart() {
        assertTrue(net.prototux.aare.Settings(ctx).forgetCarWifi)
        assertTrue(CarWifiForget.mayForget(ctx))
    }
}
