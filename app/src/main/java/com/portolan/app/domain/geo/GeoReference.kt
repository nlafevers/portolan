package com.portolan.app.domain.geo

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** How the georeferencing was encoded in the source PDF. */
@Serializable
enum class Encoding { ISO32000, OGC_BP }

/**
 * Georeferencing of one PDF page. Page ↔ ground goes through the map's own CRS: the projective
 * transform [pageToCrs] maps page user space to CRS coordinates (metres when projected; x = lon,
 * y = lat in degrees when geographic), then Proj4J (the CRS recreated from [crsProj]) maps those
 * to WGS 84.
 *
 * @property controlPoints page positions paired with WGS 84 positions, for display and tests;
 *   they do not drive the transform.
 * @property neatline the map frame in page space.
 * @property pageToCrs 9 values, row-major 3 × 3 homography page → CRS coordinates.
 */
@Serializable
data class GeoReference(
    val controlPoints: List<Pair<PagePoint, LatLon>>,
    val neatline: List<PagePoint>,
    val crsName: String,
    val crsProj: String,
    val pageToCrs: List<Double>,
    val encoding: Encoding,
    val datumApproximate: Boolean,
) {
    @Transient
    private val homography: Homography by lazy { Homography(pageToCrs.toDoubleArray()) }

    @Transient
    private val inverseHomography: Homography by lazy { homography.inverse() }

    @Transient
    private val crs: ResolvedCrs by lazy { CrsResolver.fromProj(crsName, crsProj, datumApproximate) }

    fun pageToLatLon(p: PagePoint): LatLon {
        val (x, y) = homography.apply(p.x, p.y)
        return crs.toWgs84(x, y)
    }

    fun latLonToPage(ll: LatLon): PagePoint {
        val (x, y) = crs.fromWgs84(ll)
        val (px, py) = inverseHomography.apply(x, y)
        return PagePoint(px, py)
    }

    /** Web Mercator metres → page user space. */
    fun metersToPage(mx: Double, my: Double): PagePoint = latLonToPage(WebMercator.toLatLon(mx, my))

    /**
     * Clockwise turn (0, 90, 180 or 270 degrees) that brings north closest to the top of an image
     * of the unrotated page (image y down), measured at the neatline centre. 0 when it can't be
     * worked out.
     */
    fun northUpTurnDegrees(): Int {
        val pts = neatline.ifEmpty { return 0 }
        val c = PagePoint(pts.sumOf { it.x } / pts.size, pts.sumOf { it.y } / pts.size)
        val ll = pageToLatLon(c)
        val north = latLonToPage(LatLon(ll.lat + NORTH_STEP_DEG, ll.lon))
        val dx = north.x - c.x
        val dy = north.y - c.y // page y is up
        if (!dx.isFinite() || !dy.isFinite() || (dx == 0.0 && dy == 0.0)) return 0
        // Clockwise angle of north from the image's up direction, then the turn that cancels it.
        val angle = Math.toDegrees(kotlin.math.atan2(dx, dy))
        val turn = Math.round(-angle / 90.0).toInt() * 90
        return ((turn % 360) + 360) % 360
    }

    /** The neatline corners mapped to WGS 84. */
    fun footprint(): List<LatLon> = neatline.map { pageToLatLon(it) }

    /** True if [ll] falls inside the neatline polygon (tested in page space). */
    fun contains(ll: LatLon): Boolean {
        if (neatline.size < 3) return false
        val p = latLonToPage(ll)
        if (!p.x.isFinite() || !p.y.isFinite()) return false
        var inside = false
        var j = neatline.size - 1
        for (i in neatline.indices) {
            val a = neatline[i]
            val b = neatline[j]
            if ((a.y > p.y) != (b.y > p.y) &&
                p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x
            ) {
                inside = !inside
            }
            j = i
        }
        return inside
    }

    /**
     * Mean ground metres (haversine) of a 1-point step in x and in y at the neatline centre
     * (vertex centroid; control-point centroid if there is no neatline).
     */
    fun metersPerPagePoint(): Double {
        val pts = neatline.ifEmpty { controlPoints.map { it.first } }
        val cx = pts.sumOf { it.x } / pts.size
        val cy = pts.sumOf { it.y } / pts.size
        val c = pageToLatLon(PagePoint(cx, cy))
        val dx = haversine(c, pageToLatLon(PagePoint(cx + 1.0, cy)))
        val dy = haversine(c, pageToLatLon(PagePoint(cx, cy + 1.0)))
        return (dx + dy) / 2
    }

    companion object {
        private const val EARTH_RADIUS = 6_371_008.8
        private const val NORTH_STEP_DEG = 0.001

        /**
         * Builds a georeference from page points paired with CRS coordinates: a homography for
         * 4 or more points, an affine transform for exactly 3. Control points are the page
         * points paired with their CRS points in WGS 84.
         */
        fun fromCrsPoints(
            page: List<PagePoint>,
            crsPoints: List<Pair<Double, Double>>,
            crs: ResolvedCrs,
            neatline: List<PagePoint>,
            encoding: Encoding,
        ): GeoReference {
            require(page.size == crsPoints.size) { "page and crsPoints sizes differ: ${page.size} vs ${crsPoints.size}" }
            val src = page.map { it.x to it.y }
            val h = when {
                page.size >= 4 -> Homography.fit(src, crsPoints)
                page.size == 3 -> Homography.fitAffine(src, crsPoints)
                else -> throw IllegalArgumentException("Need at least 3 control points, got ${page.size}")
            }
            return GeoReference(
                controlPoints = page.zip(crsPoints.map { (x, y) -> crs.toWgs84(x, y) }),
                neatline = neatline,
                crsName = crs.name,
                crsProj = crs.projString,
                pageToCrs = h.h.toList(),
                encoding = encoding,
                datumApproximate = crs.datumApproximate,
            )
        }

        /**
         * Builds a georeference from a known page → CRS transform (e.g. an LGIDict `/CTM`).
         * Control points are the neatline vertices plus the neatline centroid.
         */
        fun fromTransform(
            pageToCrs: Homography,
            crs: ResolvedCrs,
            neatline: List<PagePoint>,
            encoding: Encoding,
        ): GeoReference {
            val base = GeoReference(
                controlPoints = emptyList(),
                neatline = neatline,
                crsName = crs.name,
                crsProj = crs.projString,
                pageToCrs = pageToCrs.h.toList(),
                encoding = encoding,
                datumApproximate = crs.datumApproximate,
            )
            val pts = if (neatline.isEmpty()) {
                emptyList()
            } else {
                neatline + PagePoint(neatline.sumOf { it.x } / neatline.size, neatline.sumOf { it.y } / neatline.size)
            }
            return base.copy(controlPoints = pts.map { it to base.pageToLatLon(it) })
        }

        internal fun haversine(a: LatLon, b: LatLon): Double {
            val dLat = Math.toRadians(b.lat - a.lat)
            val dLon = Math.toRadians(b.lon - a.lon)
            val s = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
            return 2 * EARTH_RADIUS * asin(min(1.0, sqrt(s)))
        }
    }
}
