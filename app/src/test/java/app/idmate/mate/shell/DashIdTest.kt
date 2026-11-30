// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import app.idmate.mate.link.IdmateCarService
import app.idmate.mate.theme.Mate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 21.11.2026: with its own app id (2.1) Mate no longer found its dashboard - the id is written out in full since. */
class DashIdTest {
    @Test fun bothFormsOfTheId() {
        assertTrue(isDashId("car:net.prototux.aare/.dash.IdmateCarService"))          // up to 2.0, app id = code package
        assertTrue(isDashId("car:app.idmate.mate/net.prototux.aare.dash.IdmateCarService"))   // 2.1, own app id
        assertTrue(isDashId("car:app.idmate.mate.probe/net.prototux.aare.dash.IdmateCarService"))
        assertTrue(isDashId("car:app.idmate.mate/.link.IdmateCarService"))   // 2.5.38, own code under app.idmate.mate
        assertTrue(isDashId("car:app.idmate.mate.probe/app.idmate.mate.link.IdmateCarService"))
        assertFalse(isDashId("car:app.idmate.mate/.music.MusicService"))
    }

    @Test fun othersAreNot() {
        assertFalse(isDashId("car:de.fredersdorf.idmate.auto/.IdmateCarService"))
        assertFalse(isDashId("car:de.fredersdorf.idmate.auto/.dash.IdmateCarService"))
        assertFalse(isDashId("car:com.iternio.abrpapp/.car.AbrpCarService"))
    }
}
