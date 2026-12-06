package com.portolan.app.domain.tiles

import com.portolan.app.domain.geo.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuiltTest {

    private fun box(id: String, west: Double, south: Double, east: Double, north: Double) = Quilt.Sheet(
        id,
        listOf(LatLon(south, west), LatLon(south, east), LatLon(north, east), LatLon(north, west)),
    )

    // A 7.5' quad inside a 30' x 60' sheet, with a neighbouring quad to the east.
    private val small = box("quad", -71.25, 44.25, -71.125, 44.375)
    private val east = box("quad-east", -71.125, 44.25, -71.0, 44.375)
    private val large = box("sheet", -72.0, 44.0, -71.0, 44.5)
    private val far = box("far", -120.0, 40.0, -119.875, 40.125)
    private val view = Quilt.Bounds(-71.5, 44.1, -70.9, 44.45)

    @Test
    fun overlappingFootprintsSortLargeThenSmall() {
        val order = Quilt.order(listOf(small, large), openedId = "none", viewBounds = view)
        assertEquals(listOf("sheet", "quad"), order)
        val reversedInput = Quilt.order(listOf(large, small), openedId = "none", viewBounds = view)
        assertEquals(listOf("sheet", "quad"), reversedInput)
    }

    @Test
    fun openedMapIsAlwaysLast() {
        // The opened small-scale sheet goes on top of the larger-scale quads, against the area rule.
        val order = Quilt.order(listOf(small, large, east), "sheet", view)
        assertEquals(3, order.size)
        assertEquals("sheet", order.last())
        assertEquals("quad", Quilt.order(listOf(large, small, east), "quad", view).last())
        // Even when it is out of view.
        assertEquals("far", Quilt.order(listOf(large, far, small), "far", view).last())
    }

    @Test
    fun mapOutsideTheViewIsExcluded() {
        val order = Quilt.order(listOf(large, far, small), "quad", view)
        assertEquals(listOf("sheet", "quad"), order)
    }

    @Test
    fun switchTargetOnlyWhenOffTheOpenedMap() {
        val maps = listOf(small, east, large)
        // On the opened quad: nothing to offer.
        assertNull(Quilt.switchTarget(maps, "quad", LatLon(44.3, -71.2)))
        // Walked east onto the neighbour: offer it rather than the smaller-scale sheet.
        assertEquals("quad-east", Quilt.switchTarget(maps, "quad", LatLon(44.3, -71.05)))
        // Off every map.
        assertNull(Quilt.switchTarget(maps, "quad", LatLon(45.0, -70.0)))
    }

    @Test
    fun viewBoundsHoldTheCentreAndGrowWhenZoomingOut() {
        val near = Quilt.viewBounds(44.3, -71.2, 13.0, 400.0, 800.0)
        assertTrue(near.west < -71.2 && near.east > -71.2 && near.south < 44.3 && near.north > 44.3)
        val wide = Quilt.viewBounds(44.3, -71.2, 10.0, 400.0, 800.0)
        assertTrue(wide.west < near.west && wide.east > near.east && wide.south < near.south && wide.north > near.north)
        val world = Quilt.viewBounds(0.0, 0.0, 0.0, 400.0, 800.0)
        assertEquals(-180.0, world.west, 0.0)
        assertEquals(180.0, world.east, 0.0)
    }

    @Test
    fun areaOfAQuadIsAboutRight() {
        // 7.5' x 7.5' at 44.3° N: about 13.9 km x 10.0 km.
        val area = Quilt.areaM2(small.footprint)
        assertEquals(13_900.0 * 9_960.0, area, 2.0e6)
    }

    @Test
    fun theTopOfTheMapListIsDrawnOnTopTheOpenedMapIncluded() {
        // Map list: large (0), quad (1), quad-east (2). The large sheet covers the opened quad.
        val ranked = listOf(small.copy(rank = 1), large.copy(rank = 0), east.copy(rank = 2))
        assertEquals(listOf("quad-east", "quad", "sheet"), Quilt.order(ranked, "quad", view))
        assertEquals(listOf("quad-east", "quad", "sheet"), Quilt.order(ranked, "none", view))
    }

    @Test
    fun coversNeedsRealOverlapNotJustASharedEdge() {
        assertTrue(Quilt.covers(large.footprint, small.footprint))
        assertTrue(Quilt.covers(small.footprint, large.footprint).not())
        assertTrue(Quilt.covers(east.footprint, small.footprint).not())
        assertTrue(Quilt.covers(far.footprint, small.footprint).not())
    }
}
