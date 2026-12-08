package com.portolan.app.domain.maps

import com.portolan.app.domain.geo.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapSortTest {
    private fun box(west: Double, south: Double, east: Double, north: Double) =
        listOf(LatLon(south, west), LatLon(south, east), LatLon(north, east), LatLon(north, west))

    // Stack order: far, here, near, none (no footprint).
    private val entries = listOf(
        MapSort.Entry("far", "alpha", 3_000L, box(-120.0, 40.0, -119.9, 40.1)),
        MapSort.Entry("here", "Charlie", null, box(-71.3, 44.2, -71.2, 44.3)),
        MapSort.Entry("near", "bravo", 1_000L, box(-71.1, 44.2, -71.0, 44.3)),
        MapSort.Entry("none", "delta", 2_000L, null),
    )
    private val position = LatLon(44.25, -71.25)

    @Test
    fun stackOrderIsKept() {
        assertEquals(listOf("far", "here", "near", "none"), MapSort.sorted(entries, MapSort.STACK, position))
    }

    @Test
    fun nearestPutsTheMapYouAreOnFirstAndMapsWithoutAFootprintLast() {
        assertEquals(listOf("here", "near", "far", "none"), MapSort.sorted(entries, MapSort.NEAREST, position))
    }

    @Test
    fun nearestWithoutAPositionKeepsTheStackOrder() {
        assertEquals(listOf("far", "here", "near", "none"), MapSort.sorted(entries, MapSort.NEAREST, null))
    }

    @Test
    fun nameIgnoresCase() {
        assertEquals(listOf("far", "near", "here", "none"), MapSort.sorted(entries, MapSort.NAME, position))
    }

    @Test
    fun recentPutsNeverOpenedLast() {
        assertEquals(listOf("far", "none", "near", "here"), MapSort.sorted(entries, MapSort.RECENT, position))
    }

    @Test
    fun distanceIsZeroOnTheMapAndToTheBorderOffIt() {
        assertEquals(0.0, MapSort.distanceM(entries[1].footprint!!, position), 0.0)
        // From -71.25 to the near map's west edge at -71.1: 0.15 degrees of longitude at 44.25 N.
        val d = MapSort.distanceM(entries[2].footprint!!, position)
        assertTrue("distance $d", d in 11_500.0..12_500.0)
    }
}
