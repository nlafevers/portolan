package com.portolan.app.domain.tiles

import com.portolan.app.domain.geo.GeoReference

/** Maps Web Mercator tile pixels to level-0 page pixels of an unrotated [PagePyramid]. */
object TileWarp {

    /**
     * A grid of level-0 pixel positions for tile [x], [y] at zoom [z]. Nodes are every [step]
     * output pixels, `n = 256 / step + 1` per side (17 × 17 for step 16), in row-major order
     * from the tile's top-left; each node holds two floats, level-0 x then y (image y down):
     * `(pageX − cropX0)·level0Scale`, `(cropY1 − pageY)·level0Scale`, where the page point
     * comes from the node's Web Mercator metres through [GeoReference.metersToPage].
     *
     * [cropBox] is `[llx lly urx ury]`. [rotate] is not applied: the pyramid is unrotated.
     * Nodes that cannot be mapped hold NaN.
     */
    @Suppress("UNUSED_PARAMETER")
    fun grid(
        geo: GeoReference,
        cropBox: DoubleArray,
        rotate: Int,
        level0Scale: Double,
        z: Int,
        x: Int,
        y: Int,
        step: Int = 16,
    ): FloatArray {
        require(step > 0 && TileMath.TILE_SIZE % step == 0) { "step must divide ${TileMath.TILE_SIZE}: $step" }
        val n = nodesPerSide(step)
        val b = TileMath.tileBoundsMeters(z, x, y)
        val res = TileMath.metersPerPixel(z)
        val cropX0 = cropBox[0]
        val cropY1 = cropBox[3]
        val out = FloatArray(n * n * 2)
        var k = 0
        for (j in 0 until n) {
            val my = b.maxY - j * step * res
            for (i in 0 until n) {
                val mx = b.minX + i * step * res
                val p = runCatching { geo.metersToPage(mx, my) }.getOrNull()
                if (p == null || !p.x.isFinite() || !p.y.isFinite()) {
                    out[k++] = Float.NaN
                    out[k++] = Float.NaN
                } else {
                    out[k++] = ((p.x - cropX0) * level0Scale).toFloat()
                    out[k++] = ((cropY1 - p.y) * level0Scale).toFloat()
                }
            }
        }
        return out
    }

    /** Grid nodes per side for a 256-pixel tile sampled every [step] pixels. */
    fun nodesPerSide(step: Int = 16): Int = TileMath.TILE_SIZE / step + 1

    /** True if page point ([pageX], [pageY]) lies inside [geo]'s neatline (true when it has none). */
    fun insideNeatline(geo: GeoReference, pageX: Double, pageY: Double): Boolean {
        val poly = geo.neatline
        if (poly.size < 3) return true
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val a = poly[i]
            val c = poly[j]
            if ((a.y > pageY) != (c.y > pageY) &&
                pageX < (c.x - a.x) * (pageY - a.y) / (c.y - a.y) + a.x
            ) {
                inside = !inside
            }
            j = i
        }
        return inside
    }
}
