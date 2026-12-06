package com.portolan.app.domain.tiles

import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.nav.Geodesy
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

/**
 * Quilting: which ready maps to draw together, in which order, and which map to offer when the
 * position leaves the opened one. Pure geometry, no Android.
 */
object Quilt {

    /**
     * A ready map: its id, its neatline footprint in WGS 84, and its place in the user's map
     * order (0 = top of the map list, drawn on top).
     */
    data class Sheet(val id: String, val footprint: List<LatLon>, val rank: Int = 0)

    /** A box in WGS 84 degrees. */
    data class Bounds(val west: Double, val south: Double, val east: Double, val north: Double)

    /**
     * The ids of [maps] whose footprint intersects [viewBounds], bottom to top in the user's map
     * order: the top of the map list is drawn on top, the opened map included. Sheets with the
     * same rank keep the old order: the opened map on top, then larger ground area below.
     * [openedId] is always included, whether or not it is in view. [maps] must hold only READY
     * maps.
     */
    fun order(maps: List<Sheet>, openedId: String, viewBounds: Bounds): List<String> =
        maps
            .filter { it.id == openedId || (it.footprint.size >= 3 && intersects(boundsOf(it.footprint), viewBounds)) }
            .sortedWith(
                compareByDescending<Sheet> { it.rank }
                    .thenBy { it.id == openedId }
                    .thenByDescending { areaM2(it.footprint) }
                    .thenBy { it.id },
            )
            .map { it.id }

    /**
     * The map to offer when [position] is outside the opened map: the largest-scale (smallest
     * area) of the other [maps] whose footprint contains it; null when the position is still on
     * the opened map or on no other map. [maps] must hold only READY maps.
     */
    fun switchTarget(maps: List<Sheet>, openedId: String, position: LatLon): String? {
        val opened = maps.firstOrNull { it.id == openedId }
        if (opened != null && opened.footprint.size >= 3 && Geodesy.polygonContains(opened.footprint, position)) {
            return null
        }
        return maps
            .filter { it.id != openedId && it.footprint.size >= 3 && Geodesy.polygonContains(it.footprint, position) }
            .minWithOrNull(compareBy<Sheet> { areaM2(it.footprint) }.thenBy { it.id })
            ?.id
    }

    /**
     * Whether [top] hides a real part of [below], not just a shared edge: some point well inside
     * [below] (its centre, or halfway or 90 % of the way from the centre to a corner) is inside
     * [top]. Used for the "another map is drawn over this one" hint.
     */
    fun covers(top: List<LatLon>, below: List<LatLon>): Boolean {
        if (top.size < 3 || below.size < 3) return false
        val centre = LatLon(below.sumOf { it.lat } / below.size, below.sumOf { it.lon } / below.size)
        val samples = listOf(centre) + below.flatMap { v ->
            listOf(0.5, 0.9).map { t -> LatLon(centre.lat + (v.lat - centre.lat) * t, centre.lon + (v.lon - centre.lon) * t) }
        }
        return samples.any { Geodesy.polygonContains(top, it) }
    }

    /**
     * A box that holds everything a map view centred on ([lat], [lon]) at MapLibre [zoom] shows,
     * at any bearing: a circle of the view's half-diagonal, in a 512-unit world at zoom 0.
     * [widthPx] and [heightPx] are in the same logical pixels as MapLibre's (dp).
     */
    fun viewBounds(lat: Double, lon: Double, zoom: Double, widthPx: Double, heightPx: Double): Bounds {
        val world = WORLD_PX * 2.0.pow(zoom)
        val cx = (lon + 180.0) / 360.0 * world
        val latRad = Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT))
        val cy = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * world
        val r = hypot(widthPx, heightPx) / 2.0
        val west: Double
        val east: Double
        if (2 * r >= world) {
            west = -180.0
            east = 180.0
        } else {
            west = ((cx - r) / world * 360.0 - 180.0).coerceAtLeast(-180.0)
            east = ((cx + r) / world * 360.0 - 180.0).coerceAtMost(180.0)
        }
        fun latAt(y: Double): Double {
            val n = PI * (1.0 - 2.0 * y.coerceIn(0.0, world) / world)
            return Math.toDegrees(atan(0.5 * (exp(n) - exp(-n))))
        }
        return Bounds(west = west, south = latAt(cy + r), east = east, north = latAt(cy - r))
    }

    /** The footprint's ground area in square metres (shoelace on a local equirectangular plane). */
    fun areaM2(footprint: List<LatLon>): Double {
        if (footprint.size < 3) return 0.0
        val meanLat = Math.toRadians(footprint.sumOf { it.lat } / footprint.size)
        val k = Math.toRadians(1.0) * Geodesy.EARTH_RADIUS_M
        val kx = k * cos(meanLat)
        var sum = 0.0
        for (i in footprint.indices) {
            val a = footprint[i]
            val b = footprint[(i + 1) % footprint.size]
            sum += (a.lon * kx) * (b.lat * k) - (b.lon * kx) * (a.lat * k)
        }
        return abs(sum) / 2.0
    }

    private fun boundsOf(footprint: List<LatLon>) = Bounds(
        west = footprint.minOf { it.lon },
        south = footprint.minOf { it.lat },
        east = footprint.maxOf { it.lon },
        north = footprint.maxOf { it.lat },
    )

    private fun intersects(a: Bounds, b: Bounds): Boolean =
        a.west < b.east && a.east > b.west && a.south < b.north && a.north > b.south

    private const val WORLD_PX = 512.0
    private const val MAX_LAT = 85.05112878
}
