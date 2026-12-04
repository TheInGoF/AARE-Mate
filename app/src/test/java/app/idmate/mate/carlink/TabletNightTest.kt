// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

import org.junit.Assert.assertEquals
import org.junit.Test

/** System L-140: the tablet's own design follows the car's day/night. */
class TabletNightTest {
    @Test fun command() {
        assertEquals("cmd uimode night yes", SelfAdb.nightCommand(true))
        assertEquals("cmd uimode night no", SelfAdb.nightCommand(false))
    }
}
