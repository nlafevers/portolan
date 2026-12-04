package com.portolan.app.domain.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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
    fun affineMapsExactly() {
        val h = Homography.affine(2.0, 0.5, -0.25, 3.0, 100.0, -50.0)
        assertPoint(100.0 to -50.0, h.apply(0.0, 0.0), 0.0)
        // X = a·x + c·y + e, Y = b·x + d·y + f.
        assertPoint((2.0 * 10 - 0.25 * 20 + 100) to (0.5 * 10 + 3.0 * 20 - 50), h.apply(10.0, 20.0), 1e-12)
        assertEquals(0.0, h.h[6], 0.0)
        assertEquals(0.0, h.h[7], 0.0)
    }

    @Test
    fun fitAffineRecoversKnownAffine() {
        val h = Homography.affine(50.0, 1.5, -2.0, 49.0, 320000.0, 4890000.0)
        val src = listOf(0.0 to 0.0, 300.0 to 10.0, 20.0 to 400.0)
        val fitted = Homography.fitAffine(src, src.map { h.apply(it.first, it.second) })
        for (k in 0 until 9) assertEquals(h.h[k], fitted.h[k], 1e-6)
        assertPoint(h.apply(150.0, 200.0), fitted.apply(150.0, 200.0), 1e-6)
    }

    @Test
    fun fitAffineFewerThanThreeOrCollinearThrows() {
        val two = listOf(0.0 to 0.0, 1.0 to 0.0)
        assertThrows(IllegalArgumentException::class.java) { Homography.fitAffine(two, two) }
        val collinear = listOf(0.0 to 0.0, 1.0 to 1.0, 2.0 to 2.0)
        assertThrows(IllegalArgumentException::class.java) { Homography.fitAffine(collinear, collinear) }
    }
}
