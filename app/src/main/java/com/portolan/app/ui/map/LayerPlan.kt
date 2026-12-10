package com.portolan.app.ui.map

/**
 * How to bring the map rasters from [installed] to [wanted] (both bottom to top) while keeping
 * every source, and so every tile MapLibre already has, that is still wanted unchanged. Pure, so
 * it can be tested without MapLibre.
 *
 * - [dropSources]: maps to remove with their source (no longer wanted, or their spec changed,
 *   for example crop or zoom limits).
 * - [detachLayers]: kept maps whose layer must come out and go back in another place, because
 *   the kept maps' order changed. Their sources stay.
 */
internal data class LayerPlan(val dropSources: List<String>, val detachLayers: List<String>) {
    companion object {
        fun of(installed: List<MapLayerSpec>, wanted: List<MapLayerSpec>): LayerPlan {
            val byId = wanted.associateBy { it.id }
            val drop = installed.filter { byId[it.id] != it }.map { it.id }
            val kept = installed.map { it.id }.filter { it !in drop }
            val keptInWantedOrder = wanted.map { it.id }.filter { it in kept }
            return LayerPlan(drop, if (kept == keptInWantedOrder) emptyList() else kept)
        }
    }
}
