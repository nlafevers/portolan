package com.portolan.app.domain.nav

import com.portolan.app.domain.geo.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RangeBearingTest {
    private val a = LatLon(44.0, -71.0)
    private val b = LatLon(45.0, -71.0)

    @Test
    fun dueNorthIsZeroTrueAndFifteenMagneticWithWestDeclination() {
        val t = RangeBearing.compute(a, b, sogMps = null, declinationDeg = -15.0, north = North.TRUE)
        assertEquals(0.0, t.bearingTrueDeg, 1e-6)
        assertEquals(0.0, t.bearingDisplayedDeg, 1e-6)
        assertFalse(t.magnetic)

        val m = RangeBearing.compute(a, b, sogMps = null, declinationDeg = -15.0, north = North.MAGNETIC)
        assertEquals(0.0, m.bearingTrueDeg, 1e-6)
        assertEquals(15.0, m.bearingDisplayedDeg, 1e-6)
        assertTrue(m.magnetic)
        assertEquals("015°M", UnitsFormat.bearing(m.bearingDisplayedDeg, m.magnetic))
    }

    @Test
    fun magneticWithoutDeclinationStaysTrue() {
        val r = RangeBearing.compute(a, b, sogMps = null, declinationDeg = null, north = North.MAGNETIC)
        assertFalse(r.magnetic)
        assertEquals(r.bearingTrueDeg, r.bearingDisplayedDeg, 0.0)
    }

    @Test
    fun eteIsDistanceOverSpeed() {
        val to = Geodesy.destination(a, 90.0, 1000.0)
        val r = RangeBearing.compute(a, to, sogMps = 2.0, declinationDeg = null, north = North.TRUE)
        assertEquals(1000.0, r.distanceM, 0.5)
        assertEquals(500L, r.eteSeconds)
    }

    @Test
    fun noEteBelowHalfAMetrePerSecond() {
        assertNull(RangeBearing.compute(a, b, 0.49, null, North.TRUE).eteSeconds)
        assertNull(RangeBearing.compute(a, b, null, null, North.TRUE).eteSeconds)
    }

    @Test
    fun eteFormatsAsHoursAndMinutes() {
        assertEquals("0:08", RangeBearing.formatEte(500))
        assertEquals("2:05", RangeBearing.formatEte(2 * 3600 + 5 * 60))
    }
}
