package com.portolan.app.domain.nav

import com.portolan.app.domain.geo.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeodesyTest {

    @Test
    fun oneDegreeOfLatitudeIsAbout111Km() {
        val d = Geodesy.distanceM(LatLon(44.0, -71.0), LatLon(45.0, -71.0))
        assertEquals(111_195.0, d, 111_195.0 * 0.001)
    }

    @Test
    fun distanceToSelfIsZero() {
        val p = LatLon(44.32, -71.25)
        assertEquals(0.0, Geodesy.distanceM(p, p), 1e-9)
    }

    @Test
    fun bearingDueEastAtTheEquatorIs90() {
        assertEquals(90.0, Geodesy.initialBearingDeg(LatLon(0.0, 0.0), LatLon(0.0, 1.0)), 1e-9)
    }

    @Test
    fun bearingsOfTheCardinalDirections() {
        val a = LatLon(44.0, -71.0)
        assertEquals(0.0, Geodesy.initialBearingDeg(a, LatLon(45.0, -71.0)), 1e-9)
        assertEquals(180.0, Geodesy.initialBearingDeg(a, LatLon(43.0, -71.0)), 1e-9)
        assertEquals(270.0, Geodesy.initialBearingDeg(LatLon(0.0, 0.0), LatLon(0.0, -1.0)), 1e-9)
    }

    @Test
    fun destinationRoundTripsWithDistanceAndBearing() {
        val a = LatLon(44.32095854, -71.25730332)
        for (bearing in listOf(0.0, 37.0, 90.0, 145.5, 200.0, 271.0, 333.3)) {
            for (dist in listOf(10.0, 2_400.0, 85_000.0, 1_500_000.0)) {
                val b = Geodesy.destination(a, bearing, dist)
                assertEquals("distance at $bearing° $dist m", dist, Geodesy.distanceM(a, b), 0.5)
                assertEquals("bearing at $bearing° $dist m", bearing, Geodesy.initialBearingDeg(a, b), 1e-6)
            }
        }
    }

    private val square = listOf(
        LatLon(44.0, -71.5),
        LatLon(44.0, -71.0),
        LatLon(44.5, -71.0),
        LatLon(44.5, -71.5),
    )

    @Test
    fun nearestPointOnPolygonFromOutsideLiesOnTheNearestEdge() {
        // Due south of the bottom edge: the nearest point is straight north on that edge.
        val n = Geodesy.nearestPointOnPolygon(LatLon(43.5, -71.2), square)
        assertEquals(44.0, n.lat, 1e-9)
        assertEquals(-71.2, n.lon, 1e-9)
        // Beyond the north-east corner: the corner itself.
        val c = Geodesy.nearestPointOnPolygon(LatLon(45.0, -70.0), square)
        assertEquals(44.5, c.lat, 1e-9)
        assertEquals(-71.0, c.lon, 1e-9)
    }

    @Test
    fun polygonContains() {
        assertTrue(Geodesy.polygonContains(square, LatLon(44.25, -71.25)))
        assertFalse(Geodesy.polygonContains(square, LatLon(43.9, -71.25)))
        assertFalse(Geodesy.polygonContains(square, LatLon(44.25, -70.9)))
    }
}
