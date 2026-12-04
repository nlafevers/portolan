package com.portolan.app.domain.geo

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tan

/** Spherical Web Mercator (EPSG:3857) projection. */
object WebMercator {
    const val R = 6378137.0

    /** Largest latitude representable in a square Web Mercator world. */
    const val MAX_LAT = 85.05112877980659

    /** Projects [ll] to Web Mercator metres; returns (x, y). */
    fun toMeters(ll: LatLon): Pair<Double, Double> {
        val lat = ll.lat.coerceIn(-MAX_LAT, MAX_LAT)
        val x = R * Math.toRadians(ll.lon)
        val y = R * ln(tan(PI / 4 + Math.toRadians(lat) / 2))
        return x to y
    }

    /** Inverse-projects Web Mercator metres to a geographic position. */
    fun toLatLon(x: Double, y: Double): LatLon {
        val lon = Math.toDegrees(x / R)
        val lat = Math.toDegrees(2 * atan(exp(y / R)) - PI / 2)
        return LatLon(lat, lon)
    }
}
