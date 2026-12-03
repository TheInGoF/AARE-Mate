// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** System L-132: when Mate joins the car's Wi-Fi itself, for Shizuku's start only. */
class ShizukuWifiTest {
    private fun why(running: Boolean = false, installed: Boolean = true, paired: Boolean = true, usable: Boolean = true,
                    wifiOn: Boolean = true, onWifi: Boolean = false) = ShizukuWifi.whyNot(running, installed, paired, usable, wifiOn, onWifi)

    @Test fun `joined when Shizuku is missing, Mate may start it and the tablet is on no Wi-Fi`() = assertNull(why())

    @Test fun `not while Shizuku runs - the other apps' internet is never touched for nothing`() = assertEquals("Shizuku runs", why(running = true))

    @Test fun `not without Shizuku, the pairing or a lock Mate can join`() {
        assertTrue(why(installed = false)!!.contains("not installed"))
        assertTrue(why(paired = false)!!.contains("not paired"))
        assertTrue(why(usable = false)!!.contains("cannot join"))
    }

    @Test fun `the tablet's Wi-Fi switched off is named - an app cannot switch it on`() = assertTrue(why(wifiOn = false)!!.contains("switch it on once"))

    @Test fun `a Wi-Fi joined already serves`() = assertTrue(why(onWifi = true)!!.contains("already"))
}
