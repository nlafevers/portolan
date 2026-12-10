package com.portolan.app.ui.map

import org.junit.Assert.assertEquals
import org.junit.Test

class LayerPlanTest {
    private fun spec(id: String, crop: Boolean = true) =
        MapLayerSpec(id, "http://127.0.0.1/tiles/$id/${if (crop) 1 else 0}/{z}/{x}/{y}.png", GeoBounds(0.0, 0.0, 1.0, 1.0), 10, 16)

    @Test
    fun addingAMapKeepsEverySource() {
        val plan = LayerPlan.of(listOf(spec("a"), spec("b")), listOf(spec("a"), spec("c"), spec("b")))
        assertEquals(LayerPlan(emptyList(), emptyList()), plan)
    }

    @Test
    fun aMapThatLeavesOrChangesLosesItsSource() {
        val plan = LayerPlan.of(listOf(spec("a"), spec("b"), spec("c")), listOf(spec("a", crop = false), spec("c")))
        assertEquals(listOf("a", "b"), plan.dropSources)
        assertEquals(emptyList<String>(), plan.detachLayers)
    }

    @Test
    fun reorderingDetachesLayersButKeepsSources() {
        val plan = LayerPlan.of(listOf(spec("a"), spec("b")), listOf(spec("b"), spec("a")))
        assertEquals(emptyList<String>(), plan.dropSources)
        assertEquals(listOf("a", "b"), plan.detachLayers)
    }
}
