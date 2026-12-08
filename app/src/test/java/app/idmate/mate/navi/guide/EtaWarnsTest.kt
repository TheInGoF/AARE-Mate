// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.guide

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** System I-181: a late arrival is a warning when it is new - not the same delay every two minutes. */
class EtaWarnsTest {
    @Test fun aNewDelayWarnsTheSameOneDoesNot() {
        assertFalse("on time", etaWarns(2.0, 0.0))
        assertTrue("first delay", etaWarns(71.0, 0.0))
        assertFalse("same delay", etaWarns(73.0, 71.0))
        assertTrue("grew", etaWarns(75.0, 71.0))
        assertTrue("shrank by much", etaWarns(41.0, 78.0))
    }

    /** Navi I-113: a wait at the start before driving off (64 min in the log of 08.12.2026) starts the drive anew, a light does not. */
    @Test fun aLongWaitAtTheStartStartsTheDriveAnew() {
        assertTrue("an hour", etaStartsAnew(64 * 60.0))
        assertTrue("two and a half minutes", etaStartsAnew(150.0))
        assertFalse("a red light", etaStartsAnew(60.0))
        assertFalse("off at once", etaStartsAnew(0.0))
    }
}
