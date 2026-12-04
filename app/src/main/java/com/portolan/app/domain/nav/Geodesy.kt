package com.portolan.app.domain.nav

import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.geo.WebMercator
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Great-circle geodesy on a sphere of radius [EARTH_RADIUS_M] (the mean Earth radius), plus a
 * nearest-point search on a footprint polygon done in Web Mercator metres.
 */
object Geodesy {
    /** Mean Earth radius (IUGG), metres. */
    const val EARTH_RADIUS_M = 6_371_008.8

    /** Haversine great-circle distance from [a] to [b], metres. */
    fun distanceM(a: LatLon, b: LatLon): Double {
        val phi1 = Math.toRadians(a.lat)
        val phi2 = Math.toRadians(b.lat)
        val dPhi = phi2 - phi1
        val dLambda = Math.toRadians(b.lon - a.lon)
        val h = sin(dPhi / 2).let { it * it } +
            cos(phi1) * cos(phi2) * sin(dLambda / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(sqrt(min(1.0, h)))
    }

    /** Initial great-circle bearing from [a] to [b], degrees clockwise from true north in 0..360. */
    fun initialBearingDeg(a: LatLon, b: LatLon): Double {
        val phi1 = Math.toRadians(a.lat)
        val phi2 = Math.toRadians(b.lat)
        val dLambda = Math.toRadians(b.lon - a.lon)
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        return normalizeDeg(Math.toDegrees(atan2(y, x)))
    }

    /** The point [distanceM] metres from [a] along the great circle leaving it at [bearingDeg]. */
    fun destination(a: LatLon, bearingDeg: Double, distanceM: Double): LatLon {
        val delta = distanceM / EARTH_RADIUS_M
        val theta = Math.toRadians(bearingDeg)
        val phi1 = Math.toRadians(a.lat)
        val lambda1 = Math.toRadians(a.lon)
        val sinPhi2 = sin(phi1) * cos(delta) + cos(phi1) * sin(delta) * cos(theta)
        val phi2 = asin(sinPhi2.coerceIn(-1.0, 1.0))
        val lambda2 = lambda1 + atan2(
            sin(theta) * sin(delta) * cos(phi1),
            cos(delta) - sin(phi1) * sinPhi2,
        )
        val lon = (Math.toDegrees(lambda2) + 540.0) % 360.0 - 180.0
        return LatLon(Math.toDegrees(phi2), lon)
    }

    /**
     * The point on the boundary of [polygon] (vertices in order, closed implicitly) nearest to
     * [p], measured in Web Mercator metres. Returns [p] itself for an empty polygon.
     */
    fun nearestPointOnPolygon(p: LatLon, polygon: List<LatLon>): LatLon {
        if (polygon.isEmpty()) return p
        if (polygon.size == 1) return polygon[0]
        val (px, py) = WebMercator.toMeters(p)
        val pts = polygon.map { WebMercator.toMeters(it) }
        var bestX = pts[0].first
        var bestY = pts[0].second
        var bestD2 = Double.POSITIVE_INFINITY
        for (i in pts.indices) {
            val (ax, ay) = pts[i]
            val (bx, by) = pts[(i + 1) % pts.size]
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 > 0) (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0) else 0.0
            val cx = ax + t * dx
            val cy = ay + t * dy
            val d2 = (px - cx) * (px - cx) + (py - cy) * (py - cy)
            if (d2 < bestD2) {
                bestD2 = d2
                bestX = cx
                bestY = cy
            }
        }
        return WebMercator.toLatLon(bestX, bestY)
    }

    /** True if [p] lies inside [polygon] (even-odd rule, tested in Web Mercator metres). */
    fun polygonContains(polygon: List<LatLon>, p: LatLon): Boolean {
        if (polygon.size < 3) return false
        val (px, py) = WebMercator.toMeters(p)
        val pts = polygon.map { WebMercator.toMeters(it) }
        var inside = false
        var j = pts.size - 1
        for (i in pts.indices) {
            val (ax, ay) = pts[i]
            val (bx, by) = pts[j]
            if ((ay > py) != (by > py) && px < (bx - ax) * (py - ay) / (by - ay) + ax) inside = !inside
            j = i
        }
        return inside
    }

    /** [deg] wrapped into 0..360. */
    fun normalizeDeg(deg: Double): Double {
        val d = deg % 360.0
        return if (d < 0) d + 360.0 else d
    }
}
