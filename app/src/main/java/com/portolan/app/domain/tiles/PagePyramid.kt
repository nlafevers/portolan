package com.portolan.app.domain.tiles

import kotlin.math.max

/**
 * A pyramid of unrotated page images. Level 0 is the page rendered at `level0Scale` pixels per
 * PDF point, [level0Width] × [level0Height] pixels; each further level halves both sides
 * (rounded up). Every level is cut into [tileSize]-pixel square tiles.
 */
data class PagePyramid(
    val level0Width: Int,
    val level0Height: Int,
    val levels: Int,
    val tileSize: Int = 512,
) {
    init {
        require(level0Width > 0 && level0Height > 0) { "Empty level 0: $level0Width × $level0Height" }
        require(levels >= 1) { "Need at least one level, got $levels" }
    }

    /** Width and height in pixels of level [l]. */
    fun levelSize(l: Int): Pair<Int, Int> {
        require(l in 0 until levels) { "No level $l in a $levels-level pyramid" }
        val f = 1 shl l
        return TileMath.ceilDiv(level0Width, f) to TileMath.ceilDiv(level0Height, f)
    }

    /** Number of tile columns and rows at level [l]. */
    fun tileGrid(l: Int): Pair<Int, Int> {
        val (w, h) = levelSize(l)
        return TileMath.ceilDiv(w, tileSize) to TileMath.ceilDiv(h, tileSize)
    }

    /**
     * The finest level whose pixel (2^l level-0 pixels) is not smaller than half an output
     * pixel, i.e. the smallest l with 2^l ≥ [pagePixelsPerOutputPixel] / 2, clamped to the
     * pyramid.
     */
    fun levelFor(pagePixelsPerOutputPixel: Double): Int {
        val half = pagePixelsPerOutputPixel / 2
        var l = 0
        while (l < levels - 1 && (1 shl l) < half) l++
        return l
    }

    /** Column and row of the tile at level [l] holding level pixel ([px], [py]). */
    fun tileIndex(l: Int, px: Int, py: Int): Pair<Int, Int> {
        require(l in 0 until levels) { "No level $l in a $levels-level pyramid" }
        return Math.floorDiv(px, tileSize) to Math.floorDiv(py, tileSize)
    }

    companion object {
        /** Levels needed so that the coarsest level's long side is at most [tileSize]. */
        fun levelCount(level0Width: Int, level0Height: Int, tileSize: Int = 512): Int {
            var n = 1
            var side = max(level0Width, level0Height)
            while (side > tileSize) {
                side = TileMath.ceilDiv(side, 2)
                n++
            }
            return n
        }
    }
}
