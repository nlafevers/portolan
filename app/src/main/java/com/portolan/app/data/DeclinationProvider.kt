package com.portolan.app.data

import android.hardware.GeomagneticField
import com.portolan.app.domain.geo.LatLon

/**
 * Magnetic declination (degrees, east positive) at a position and time. A seam so bearings can be
 * tested without Android's [GeomagneticField].
 */
interface DeclinationProvider {
    fun declinationDeg(position: LatLon, timeMs: Long): Double
}

/** The World Magnetic Model built into Android, offline. Altitude is taken as sea level. */
object AndroidDeclination : DeclinationProvider {
    override fun declinationDeg(position: LatLon, timeMs: Long): Double =
        GeomagneticField(position.lat.toFloat(), position.lon.toFloat(), 0f, timeMs).declination.toDouble()
}
