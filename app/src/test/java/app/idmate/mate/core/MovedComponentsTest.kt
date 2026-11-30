// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** System L-126: settings saved before 2.5.38 name Mate's classes under net.prototux.aare. */
class MovedComponentsTest {
    @Test fun carAppIdGetsTheShortFormAndroidWrites() {
        assertEquals("car:app.idmate.mate/.link.IdmateCarService",
            MovedComponents.rewrite("car:app.idmate.mate/net.prototux.aare.dash.IdmateCarService"))
        // the test build's app id is no prefix of the class: written out in full
        assertEquals("car:app.idmate.mate.probe/app.idmate.mate.link.IdmateCarService",
            MovedComponents.rewrite("car:app.idmate.mate.probe/net.prototux.aare.dash.IdmateCarService"))
    }

    @Test fun listsAndBareNames() {
        assertEquals("navi|car:app.idmate.mate/.music.MusicService|app.idmate.mate.navi.vehicle.CarDataService",
            MovedComponents.rewrite("navi|car:app.idmate.mate/net.prototux.aare.music.MusicService|net.prototux.aare.host.CarDataService"))
    }

    @Test fun whatStaysIsLeftAlone() {
        // AARE's classes keep their place; other apps and plain text are untouched
        for (v in listOf("app.idmate.mate/net.prototux.aare.notify.CarNotificationListener", "com.spotify.music/.Service", "net.prototux.aare.", ""))
            assertEquals(v, MovedComponents.rewrite(v))
    }

    @Test fun everyNewNameIsAClass() {
        for ((old, new) in MovedComponents.MOVED) {
            assertEquals(old.substringAfterLast('.'), new.substringAfterLast('.'))
            Class.forName(new, false, javaClass.classLoader)
        }
    }
}
