package com.portolan.app.domain.maps

import org.junit.Assert.assertEquals
import org.junit.Test

class MapOrderTest {
    private fun arrange(items: List<String>, order: List<String>) = MapOrder.arrange(items, order) { it }

    @Test
    fun itemsFollowTheStoredOrder() {
        assertEquals(listOf("c", "a", "b"), arrange(listOf("a", "b", "c"), listOf("c", "a", "b")))
    }

    @Test
    fun mapsAddedSinceTheLastReorderGoOnTopInTheirOwnOrder() {
        assertEquals(listOf("new2", "new1", "b", "a"), arrange(listOf("new2", "a", "new1", "b"), listOf("b", "a")))
    }

    @Test
    fun deletedMapsInTheStoredOrderAreIgnored() {
        assertEquals(listOf("b", "a"), arrange(listOf("a", "b"), listOf("gone", "b", "a")))
    }

    @Test
    fun moveTakesAnItemToItsNewIndex() {
        assertEquals(listOf("b", "c", "a"), MapOrder.move(listOf("a", "b", "c"), 0, 2))
        assertEquals(listOf("c", "a", "b"), MapOrder.move(listOf("a", "b", "c"), 2, 0))
        assertEquals(listOf("a", "b"), MapOrder.move(listOf("a", "b"), 0, 5))
    }
}
