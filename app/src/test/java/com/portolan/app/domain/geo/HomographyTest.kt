package com.portolan.app.domain.geo

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HomographyTest {

    private fun assertPoint(expected: Pair<Double, Double>, actual: Pair<Double, Double>, tol: Double) {
        assertEquals(expected.first, actual.first, tol)
        assertEquals(expected.second, actual.second, tol)
    }

    @Test
    fun pureScaleAndOffsetMapsExactly() {
        val src = listOf(0.0 to 0.0, 100.0 to 0.0, 100.0 to 200.0, 0.0 to 200.0)
        val dst = src.map { (x, y) -> (3.0 * x + 10.0) to (2.0 * y - 5.0) }
        val h = Homography.fit(src, dst)
        for (k in src.indices) assertPoint(dst[k], h.apply(src[k].first, src[k].second), 1e-9)
        assertPoint(160.0 to 95.0, h.apply(50.0, 50.0), 1e-9)
        assertEquals(0.0, h.h[6], 1e-12)
        assertEquals(0.0, h.h[7], 1e-12)
    }

    @Test
    fun projectiveCaseRoundTrips() {
        val h = Homography(doubleArrayOf(1.2, 0.1, 30.0, -0.05, 0.9, 12.0, 1e-4, -2e-4, 1.0))
        val inv = h.inverse()
        for ((x, y) in listOf(0.0 to 0.0, 100.0 to 50.0, -40.0 to 300.0, 612.0 to 792.0)) {
            val (u, v) = h.apply(x, y)
            assertPoint(x to y, inv.apply(u, v), 1e-9)
        }
        // Fitting the mapped points recovers the same transform.
        val src = listOf(0.0 to 0.0, 612.0 to 0.0, 612.0 to 792.0, 0.0 to 792.0, 300.0 to 400.0)
        val fitted = Homography.fit(src, src.map { h.apply(it.first, it.second) })
        for (k in 0 until 9) assertEquals(h.h[k], fitted.h[k], 1e-9)
    }

    @Test
    fun fourExactPointsReproduceFifth() {
        val h = Homography(doubleArrayOf(0.8, -0.2, 5.0, 0.3, 1.1, -7.0, 2e-4, 1e-4, 1.0))
        val src = listOf(10.0 to 10.0, 500.0 to 20.0, 480.0 to 700.0, 30.0 to 650.0)
        val fitted = Homography.fit(src, src.map { h.apply(it.first, it.second) })
        assertPoint(h.apply(250.0, 333.0), fitted.apply(250.0, 333.0), 1e-9)
    }

    @Test
    fun fewerThanFourPointsThrows() {
        val src = listOf(0.0 to 0.0, 1.0 to 0.0, 0.0 to 1.0)
        assertThrows(IllegalArgumentException::class.java) { Homography.fit(src, src) }
    }

    @Test
    fun collinearPointsThrow() {
        val src = listOf(0.0 to 0.0, 1.0 to 1.0, 2.0 to 2.0, 3.0 to 3.0)
        assertThrows(IllegalArgumentException::class.java) { Homography.fit(src, src) }
    }

    @Test
    fun webMercatorRoundTrips() {
        val ll = LatLon(45.5, -122.6)
        val (x, y) = WebMercator.toMeters(ll)
        val back = WebMercator.toLatLon(x, y)
        assertEquals(ll.lat, back.lat, 1e-9)
        assertEquals(ll.lon, back.lon, 1e-9)
    }

    @Test
    fun geoReferenceMapsAndSerializes() {
        val corners = listOf(PagePoint(0.0, 0.0), PagePoint(600.0, 0.0), PagePoint(600.0, 800.0), PagePoint(0.0, 800.0))
        val lls = listOf(LatLon(45.0, -123.0), LatLon(45.0, -122.9), LatLon(45.1, -122.9), LatLon(45.1, -123.0))
        val geo = GeoReference(corners.zip(lls), corners, "WGS 84", Encoding.OGC_BP, false)
        val c = geo.latLonToPage(LatLon(45.05, -122.95))
        assertEquals(300.0, c.x, 1.0)
        assertTrue(geo.contains(LatLon(45.05, -122.95)))
        assertTrue(!geo.contains(LatLon(46.0, -122.95)))
        assertEquals(4, geo.footprint().size)
        // 0.1° lon at 45° ≈ 7.87 km over 600 pt ≈ 13 m/pt; 0.1° lat ≈ 11.1 km over 800 pt ≈ 14 m/pt.
        assertEquals(13.5, geo.metersPerPagePoint(), 1.0)

        val json = Json.encodeToString(geo)
        val decoded = Json.decodeFromString<GeoReference>(json)
        assertEquals(geo, decoded)
        assertEquals(geo.pageToLatLon(PagePoint(100.0, 100.0)), decoded.pageToLatLon(PagePoint(100.0, 100.0)))
    }
}
