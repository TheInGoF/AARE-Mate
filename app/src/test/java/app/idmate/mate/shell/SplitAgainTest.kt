// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.shell

import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * System I-154 (29.11.2026: "beim Drücken des Dashboards komme ich nicht auf das Dashboard. Er öffnet es einfach nicht"):
 * the split kept on (L-115) comes back with a navigation app only - the dashboard, a car app of the projected kind as
 * well, opens as itself.
 */
class SplitAgainTest {
    private val dash = CarAppEntry("car:net.prototux.aare/.dash.IdmateCarService", "net.prototux.aare", "Dashboard", null, CarAppKind.PROJECTED)
    private val maps = CarAppEntry("car:com.google.android.apps.maps/x", "com.google.android.apps.maps", "Maps", null, CarAppKind.PROJECTED)
    private val music = CarAppEntry("media:music", "app.music", "Musik", null, CarAppKind.MEDIA)
    private val navi = listOf(maps)

    @Test fun theDashboardOpensAsItself() = assertFalse(splitAgain(true, dash, navi + dash))

    @Test fun theNavigationBringsTheSplitBack() {
        assertTrue(splitAgain(true, maps, navi))
        assertFalse("split switched off", splitAgain(false, maps, navi))
        assertFalse("music alone", splitAgain(true, music, navi))
    }

    /** System I-176: a second navigation app opened with the split kept on is the one the split shows. */
    @Test fun theSplitShowsTheNavigationOpenedLast() {
        val second = CarAppEntry("car:app.second/x", "app.second", "Second", null, CarAppKind.PROJECTED)
        val list = navi + second
        org.junit.Assert.assertEquals(second, splitNaviEntry(second.id, list, maps, emptySet()))
        org.junit.Assert.assertEquals("nothing opened yet", maps, splitNaviEntry(null, list, maps, emptySet()))
        org.junit.Assert.assertEquals("gone from the list", maps, splitNaviEntry(second.id, navi, maps, emptySet()))
        org.junit.Assert.assertEquals("refused this host", maps, splitNaviEntry(second.id, list, maps, setOf("app.second")))
    }
}
