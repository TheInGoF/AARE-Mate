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
}
