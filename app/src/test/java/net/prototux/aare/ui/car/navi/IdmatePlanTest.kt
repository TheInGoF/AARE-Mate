// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.ui.car.navi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Navi L-057 (IDMate L-017): the trip sent from IDmate's route tab read as a trip to go on with - destination, stops,
 * speeds per stretch, the line. Made-up places on a line north.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class IdmatePlanTest {
    private val telegram = """{"v":1,"src":"backend","type":"route_plan","data":{"id":42,"sent":"2026-11-29T10:00:00Z",
        "from":{"lat":52.0,"lon":13.0},"to":{"lat":54.0,"lon":13.0,"name":"Ziel"},"kind":"fast","soc":80,
        "stops":[{"name":"IONITY","operator":"IONITY GmbH","network":"ionity","kw":350,"points":6,"lat":52.9,"lon":13.0,
                  "at_m":100000,"arrive_pct":12,"leave_pct":60,"charge_min":18,"leg_kmh":140}],
        "via":[{"lat":53.5,"lon":13.0,"name":"Freunde"}],
        "speed":[140,130],"line":[[52.0,13.0],[53.0,13.0],[54.0,13.0]]}}"""

    @Test fun readAsATripToGoOnWith() {
        val p = IdmatePlan.parse(telegram)!!
        assertEquals(42L, p.id)
        assertEquals("Ziel", p.saved.place.name)
        assertEquals(1, p.saved.stops.size)
        assertEquals(350, p.saved.stops[0].charger.kw)
        assertEquals(60.0, p.saved.stops[0].leavePercent, 1e-9)
        assertEquals(3, p.saved.line.size)
        assertEquals(listOf(140, 130), p.saved.speeds!!.of(p.saved.stops))
        assertEquals("FAST", p.saved.kind)
        assertEquals("the own stop kept as one", "Freunde", p.saved.own.single().second)
    }

    @Test fun nothingWaiting() = assertNull(IdmatePlan.parse("""{"v":1,"type":"route_plan","data":{}}"""))
}
