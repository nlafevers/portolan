package com.portolan.app.domain.nav

import com.portolan.app.domain.geo.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CogVectorTest {

    private val start = LatLon(45.0, -122.0)

    @Test
    fun circularMeanOf350And10IsZero() {
        val mean = CogSmoother.circularMeanDeg(listOf(350.0, 10.0))
        assertNotNull(mean)
        assertEquals(0.0, mean!!, 1e-6)
    }

    @Test
    fun smootherKeepsLastFiveAndIgnoresSlowBearings() {
        val s = CogSmoother()
        s.add(0.2, 180.0) // slow: bearing ignored, dropped later anyway
        listOf(350.0, 10.0, 0.0, 350.0, 10.0).forEach { s.add(2.0, it) }
        val c = s.current()
        assertEquals(2.0, c.sogMps!!, 1e-9)
        assertEquals(0.0, c.cogDeg!!, 1e-6)

        val slow = CogSmoother()
        slow.add(0.3, 90.0)
        assertNull(slow.current().cogDeg)
        assertEquals(0.3, slow.current().sogMps!!, 1e-9)
    }

    @Test
    fun endPointAt30MinutesIs3600mAt2Mps() {
        val v = CogVector.build(start, 45.0, 2.0)!!
        assertEquals(3600.0, Geodesy.distanceM(start, v.line.last()), 1.0)
        assertEquals(45.0, Geodesy.initialBearingDeg(start, v.line.last()), 0.01)
    }

    @Test
    fun ticksSitAt600_1800_3600m() {
        val v = CogVector.build(start, 120.0, 2.0)!!
        assertEquals(listOf(5, 15, 30), v.ticks.map { it.minutes })
        val expected = listOf(600.0, 1800.0, 3600.0)
        v.ticks.zip(expected).forEach { (t, d) ->
            assertEquals(d, t.distanceM, 1e-9)
            assertEquals(d, Geodesy.distanceM(start, t.point), 1.0)
        }
    }

    @Test
    fun hiddenBelowHalfMetrePerSecond() {
        assertNull(CogVector.build(start, 0.0, 0.49))
    }
}
