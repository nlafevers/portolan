package com.portolan.app.domain.geo

import kotlinx.serialization.Serializable

/** A WGS 84 geographic position in decimal degrees. */
@Serializable
data class LatLon(val lat: Double, val lon: Double)

/** A point in PDF user space (points, y up), before any page rotation is applied. */
@Serializable
data class PagePoint(val x: Double, val y: Double)
