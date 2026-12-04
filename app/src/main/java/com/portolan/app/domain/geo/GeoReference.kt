package com.portolan.app.domain.geo

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.math.cos
import kotlin.math.hypot

/** How the georeferencing was encoded in the source PDF. */
@Serializable
enum class Encoding { ISO32000, OGC_BP }

/**
 * Georeferencing of one PDF page: control points pairing page positions with WGS 84
 * positions, the neatline (map frame) in page space, and the derived page ↔ ground transforms.
 * Ground transforms go through Web Mercator metres, fitted as a homography.
 */
@Serializable
data class GeoReference(
    val controlPoints: List<Pair<PagePoint, LatLon>>,
    val neatline: List<PagePoint>,
    val crsName: String,
    val encoding: Encoding,
    val datumApproximate: Boolean,
) {
    /** Page user space → Web Mercator metres. */
    @Transient
    val pageToMeters: Homography by lazy {
        Homography.fit(
            controlPoints.map { (p, _) -> p.x to p.y },
            controlPoints.map { (_, ll) -> WebMercator.toMeters(ll) },
        )
    }

    /** Web Mercator metres → page user space. */
    @Transient
    val metersToPage: Homography by lazy { pageToMeters.inverse() }

    fun pageToLatLon(p: PagePoint): LatLon {
        val (mx, my) = pageToMeters.apply(p.x, p.y)
        return WebMercator.toLatLon(mx, my)
    }

    fun latLonToPage(ll: LatLon): PagePoint {
        val (mx, my) = WebMercator.toMeters(ll)
        val (x, y) = metersToPage.apply(mx, my)
        return PagePoint(x, y)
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
     * Mean ground metres per PDF point at the neatline centre (vertex centroid; control-point
     * centroid if there is no neatline). Web Mercator scale distortion is removed with cos(lat).
     */
    fun metersPerPagePoint(): Double {
        val pts = neatline.ifEmpty { controlPoints.map { it.first } }
        val cx = pts.sumOf { it.x } / pts.size
        val cy = pts.sumOf { it.y } / pts.size
        val (x0, y0) = pageToMeters.apply(cx, cy)
        val (x1, y1) = pageToMeters.apply(cx + 1.0, cy)
        val (x2, y2) = pageToMeters.apply(cx, cy + 1.0)
        val mercator = (hypot(x1 - x0, y1 - y0) + hypot(x2 - x0, y2 - y0)) / 2
        val lat = WebMercator.toLatLon(x0, y0).lat
        return mercator * cos(Math.toRadians(lat))
    }
}
