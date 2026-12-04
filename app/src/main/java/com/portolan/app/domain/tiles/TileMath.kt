package com.portolan.app.domain.tiles

import com.portolan.app.domain.geo.GeoReference
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.geo.WebMercator
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt

/** One XYZ Web Mercator tile (y counts down from the north edge). */
data class TileId(val z: Int, val x: Int, val y: Int)

/** An axis-aligned box in Web Mercator metres. */
data class MercatorBounds(val minX: Double, val minY: Double, val maxX: Double, val maxY: Double) {
    val width: Double get() = maxX - minX
    val height: Double get() = maxY - minY
}

/** Web Mercator (EPSG:3857) XYZ tile arithmetic for 256-pixel tiles. */
object TileMath {
    const val TILE_SIZE = 256
    const val MAX_ZOOM = 20

    /** Half the width of the Web Mercator world in metres (π·R). */
    const val ORIGIN_SHIFT = PI * WebMercator.R

    private const val WORLD = 2 * ORIGIN_SHIFT

    /** Ground resolution at the equator of zoom [z]: 2πR / (256·2^z). */
    fun metersPerPixel(z: Int): Double = WORLD / (TILE_SIZE * (1L shl z).toDouble())

    /** Bounds of tile [x], [y] at zoom [z] in Web Mercator metres. */
    fun tileBoundsMeters(z: Int, x: Int, y: Int): MercatorBounds {
        val size = WORLD / (1L shl z).toDouble()
        val minX = -ORIGIN_SHIFT + x * size
        val maxY = ORIGIN_SHIFT - y * size
        return MercatorBounds(minX, maxY - size, minX + size, maxY)
    }

    /** The tile at zoom [z] holding Web Mercator point ([mx], [my]), clamped to the world. */
    fun tileFor(mx: Double, my: Double, z: Int): TileId {
        val n = 1 shl z
        val size = WORLD / n
        val x = floor((mx + ORIGIN_SHIFT) / size).toInt().coerceIn(0, n - 1)
        val y = floor((ORIGIN_SHIFT - my) / size).toInt().coerceIn(0, n - 1)
        return TileId(z, x, y)
    }

    /** Web Mercator bounding box of a WGS 84 polygon. */
    fun boundsOf(footprint: List<LatLon>): MercatorBounds {
        require(footprint.isNotEmpty()) { "Empty footprint" }
        val pts = footprint.map { WebMercator.toMeters(it) }
        return MercatorBounds(
            pts.minOf { it.first }, pts.minOf { it.second },
            pts.maxOf { it.first }, pts.maxOf { it.second },
        )
    }

    /** Every tile at zoom [z] that touches the bounding box of [footprint]. */
    fun tilesCovering(footprint: List<LatLon>, z: Int): Set<TileId> {
        val b = boundsOf(footprint)
        val topLeft = tileFor(b.minX, b.maxY, z)
        val bottomRight = tileFor(b.maxX, b.minY, z)
        val out = LinkedHashSet<TileId>()
        for (y in topLeft.y..bottomRight.y) {
            for (x in topLeft.x..bottomRight.x) out += TileId(z, x, y)
        }
        return out
    }

    /**
     * The smallest zoom whose [metersPerPixel] is at most the ground size of one level-0 pixel
     * (`geo.metersPerPagePoint() / level0Scale`), plus 1 for overzoom, capped at [MAX_ZOOM].
     */
    fun maxZoomFor(geo: GeoReference, level0Scale: Double): Int {
        val ground = geo.metersPerPagePoint() / level0Scale
        var z = 0
        while (z < MAX_ZOOM && metersPerPixel(z) > ground) z++
        return (z + 1).coerceAtMost(MAX_ZOOM)
    }

    /** The zoom at which the footprint spans about 256 pixels, minus 2, floored at 0. */
    fun minZoomFor(geo: GeoReference): Int {
        val b = boundsOf(geo.footprint())
        val extent = max(b.width, b.height)
        if (!(extent > 0)) return 0
        val z = (ln(WORLD / extent) / ln(2.0)).roundToInt()
        return (z - 2).coerceIn(0, MAX_ZOOM)
    }

    internal fun ceilDiv(a: Int, b: Int): Int = ceil(a.toDouble() / b).toInt()
}
