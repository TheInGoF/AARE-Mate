// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import org.junit.Assert.assertEquals
import org.junit.Test
import org.maplibre.spatialk.geojson.Position

class GeoMathTest {
    private val a = Position(longitude = 10.0, latitude = 53.5)

    @Test fun metresAlongAndAcross() {
        assertEquals(111_320.0, GeoMath.metres(a, Position(longitude = 10.0, latitude = 54.5)), 1e-6)
        // one degree east at 53.5° N: shorter by the cosine of the latitude
        assertEquals(111_320.0 * Math.cos(Math.toRadians(53.5)), GeoMath.metres(a, Position(longitude = 11.0, latitude = 53.5)), 1e-6)
    }

    @Test fun bearingRunsFromNorthClockwise() {
        assertEquals(0.0, GeoMath.bearing(a, Position(longitude = 10.0, latitude = 54.0)), 1e-9)
        assertEquals(90.0, GeoMath.bearing(a, Position(longitude = 10.1, latitude = 53.5)), 1e-9)
        assertEquals(180.0, GeoMath.bearing(a, Position(longitude = 10.0, latitude = 53.0)), 1e-9)
        assertEquals(270.0, GeoMath.bearing(a, Position(longitude = 9.9, latitude = 53.5)), 1e-9)
    }
}
