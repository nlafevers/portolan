package com.portolan.app.domain.nav

import com.portolan.app.domain.geo.LatLon
import org.locationtech.proj4j.BasicCoordinateTransform
import org.locationtech.proj4j.CRSFactory
import org.locationtech.proj4j.CoordinateReferenceSystem
import org.locationtech.proj4j.ProjCoordinate
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * Coordinate readout styles. The first four share their names with the Land setting
 * (`data.settings.CoordinateFormat`), so `CoordinateStyle.valueOf(setting.name)` converts; [DDM] is the Marine readout.
 */
enum class CoordinateStyle { UTM, MGRS, LATLON_DECIMAL, LATLON_DMS, DDM }

/** A WGS 84 UTM position. [northing] includes the 10 000 km false northing in the southern hemisphere. */
data class UtmPosition(val zone: Int, val band: Char, val easting: Double, val northing: Double)

/** Formats WGS 84 positions for display. Thread-safe. */
object CoordinateFormat {
    private val factory = CRSFactory()
    private val wgs84: CoordinateReferenceSystem by lazy {
        factory.createFromParameters("WGS84", "+proj=longlat +datum=WGS84 +no_defs")
    }
    private val utmCrs = ConcurrentHashMap<Int, CoordinateReferenceSystem>()

    fun format(ll: LatLon, style: CoordinateStyle): String = when (style) {
        CoordinateStyle.UTM -> utm(ll)?.let {
            "%d%c %07d %07d".format(Locale.ROOT, it.zone, it.band, it.easting.roundToLong(), it.northing.roundToLong())
        } ?: decimal(ll)
        CoordinateStyle.MGRS -> utm(ll)?.let { Mgrs.format(it.zone, it.band, it.easting, it.northing) } ?: decimal(ll)
        CoordinateStyle.LATLON_DECIMAL -> decimal(ll)
        CoordinateStyle.LATLON_DMS -> dms(ll)
        CoordinateStyle.DDM -> ddm(ll)
    }

    /** The UTM position of [ll], or `null` outside 80° S – 84° N (polar areas use UPS, not handled). */
    fun utm(ll: LatLon): UtmPosition? {
        val band = Mgrs.band(ll.lat) ?: return null
        val zone = (floor((normalizeLon(ll.lon) + 180.0) / 6.0).toInt() + 1).coerceIn(1, 60)
        val south = ll.lat < 0
        val key = if (south) -zone else zone
        val crs = utmCrs.getOrPut(key) {
            factory.createFromParameters(
                "UTM$zone${if (south) "S" else "N"}",
                "+proj=utm +zone=$zone${if (south) " +south" else ""} +datum=WGS84 +units=m +no_defs",
            )
        }
        val out = ProjCoordinate()
        BasicCoordinateTransform(wgs84, crs).transform(ProjCoordinate(ll.lon, ll.lat), out)
        return UtmPosition(zone, band, out.x, out.y)
    }

    private fun normalizeLon(lon: Double): Double {
        val l = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        return if (l == -180.0 && lon > 0) 180.0 else l
    }

    private fun hemis(ll: LatLon) = Pair(if (ll.lat < 0) 'S' else 'N', if (ll.lon < 0) 'W' else 'E')

    private fun decimal(ll: LatLon): String {
        val (ns, ew) = hemis(ll)
        return "%.5f° %c %.5f° %c".format(Locale.ROOT, abs(ll.lat), ns, abs(ll.lon), ew)
    }

    private fun dms(ll: LatLon): String {
        val (ns, ew) = hemis(ll)
        return "${dmsPart(ll.lat, 2)} $ns ${dmsPart(ll.lon, 3)} $ew"
    }

    private fun dmsPart(value: Double, degDigits: Int): String {
        val tenths = (abs(value) * 36_000.0).roundToLong() // tenths of a second; carries handled by integer division
        val deg = tenths / 36_000
        val min = (tenths % 36_000) / 600
        val sec = tenths % 600
        return "%0${degDigits}d° %02d′ %02d.%d″".format(Locale.ROOT, deg, min, sec / 10, sec % 10)
    }

    private fun ddm(ll: LatLon): String {
        val (ns, ew) = hemis(ll)
        return "${ddmPart(ll.lat, 2)} $ns ${ddmPart(ll.lon, 3)} $ew"
    }

    private fun ddmPart(value: Double, degDigits: Int): String {
        val thousandths = (abs(value) * 60_000.0).roundToLong() // thousandths of a minute
        val deg = thousandths / 60_000
        val min = thousandths % 60_000
        return "%0${degDigits}d° %02d.%03d′".format(Locale.ROOT, deg, min / 1000, min % 1000)
    }
}
