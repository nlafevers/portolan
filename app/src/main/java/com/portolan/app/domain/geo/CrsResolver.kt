package com.portolan.app.domain.geo

import com.portolan.app.domain.pdf.PdfDict
import com.portolan.app.domain.pdf.PdfInt
import com.portolan.app.domain.pdf.PdfName
import com.portolan.app.domain.pdf.PdfObject
import com.portolan.app.domain.pdf.PdfReal
import com.portolan.app.domain.pdf.PdfString
import org.locationtech.proj4j.BasicCoordinateTransform
import org.locationtech.proj4j.CRSFactory
import org.locationtech.proj4j.CoordinateReferenceSystem
import org.locationtech.proj4j.ProjCoordinate

/** Thrown when a coordinate system cannot be resolved; the message is "unsupported projection: <name>". */
class UnsupportedProjectionException(val projectionName: String) :
    Exception("unsupported projection: $projectionName")

/**
 * A resolved coordinate system.
 *
 * @property isGeographic true when coordinates are lon/lat in degrees.
 * @property datumApproximate true when the datum shift is an approximation (NAD27 mean shift).
 */
class ResolvedCrs(
    val name: String,
    val crs: CoordinateReferenceSystem,
    val isGeographic: Boolean,
    val datumApproximate: Boolean,
) {
    private val transform by lazy { BasicCoordinateTransform(crs, CrsResolver.wgs84) }
    private val src = ProjCoordinate()
    private val dst = ProjCoordinate()

    /** Converts ([x], [y]) in this CRS to WGS 84. For geographic CRSs, x = lon and y = lat in degrees. */
    @Synchronized
    fun toWgs84(x: Double, y: Double): LatLon {
        src.x = x
        src.y = y
        transform.transform(src, dst)
        return LatLon(dst.y, dst.x)
    }

    override fun toString(): String = "ResolvedCrs($name, ${crs.parameterString}, approx=$datumApproximate)"
}

/** Resolves EPSG codes, WKT1 strings and LGIDict `/Projection` dictionaries to [ResolvedCrs]. */
object CrsResolver {
    /** NAD27 replaced by Clarke 1866 with the CONUS mean shift (Proj4J lacks NAD27 grids). */
    const val NAD27_PARAMS = "+ellps=clrk66 +towgs84=-8,160,176,0,0,0,0"
    private const val NAD83_PARAMS = "+ellps=GRS80 +towgs84=0,0,0,0,0,0,0"
    private const val WGS84_PARAMS = "+ellps=WGS84 +towgs84=0,0,0,0,0,0,0"

    private val factory = CRSFactory()
    internal val wgs84: CoordinateReferenceSystem by lazy { factory.createFromName("EPSG:4326") }

    private val AUTHORITY_EPSG = Regex(
        """AUTHORITY\s*\[\s*"EPSG"\s*,\s*"?(\d+)"?\s*]""",
        RegexOption.IGNORE_CASE,
    )

    /** Datum-related proj keys dropped when a NAD27 CRS is rebuilt. */
    private val DATUM_KEYS = setOf("datum", "ellps", "towgs84", "nadgrids", "a", "b", "rf", "f", "es", "e", "R")

    fun fromEpsg(code: Int): ResolvedCrs {
        val name = "EPSG:$code"
        val crs = try {
            factory.createFromName(name)
        } catch (e: Exception) {
            null
        } ?: throw UnsupportedProjectionException(name)
        val params = crs.parameters.map { it.removePrefix("+") }.filter { it.isNotBlank() && it != "<>" }
        val isNad27 = isNad27Code(code) || params.any { it.equals("datum=NAD27", ignoreCase = true) }
        val isGeographic = crs.isGeographic == true
        if (!isNad27) return ResolvedCrs(name, crs, isGeographic, datumApproximate = false)
        val kept = params.filter { it.substringBefore('=') !in DATUM_KEYS }
        val rebuilt = kept.joinToString(" ") { "+$it" } + " " + NAD27_PARAMS
        return ResolvedCrs(name, create(name, rebuilt), isGeographic, datumApproximate = true)
    }

    fun fromWkt(wkt: String): ResolvedCrs {
        val code = AUTHORITY_EPSG.findAll(wkt).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
        if (code != null) {
            try {
                return fromEpsg(code)
            } catch (_: UnsupportedProjectionException) {
                // Fall through to translating the WKT itself.
            }
        }
        val parts = WktToProj.translate(wkt)
        val isNad27 = parts.datumName.contains("1927")
        val proj = if (isNad27) "${parts.projection} $NAD27_PARAMS" else parts.proj
        return ResolvedCrs(parts.name, create(parts.name, proj), parts.isGeographic, datumApproximate = isNad27)
    }

    /** Resolves an LGIDict `/Projection` dictionary: its `/WKT` when present, else its codes. */
    fun fromLgiProjection(dict: PdfDict): ResolvedCrs {
        val wkt = text(dict["WKT"])
        if (!wkt.isNullOrBlank()) {
            try {
                return fromWkt(wkt)
            } catch (e: UnsupportedProjectionException) {
                return try {
                    fromLgiCodes(dict)
                } catch (_: UnsupportedProjectionException) {
                    throw e
                }
            }
        }
        return fromLgiCodes(dict)
    }

    private fun fromLgiCodes(dict: PdfDict): ResolvedCrs {
        val type = text(dict["ProjectionType"])?.trim()?.uppercase()
            ?: throw UnsupportedProjectionException("(no ProjectionType)")
        val datumCode = datumCode(dict["Datum"])
        val (datumParams, approximate, datumLabel) = when (datumCode) {
            null, "WGE" -> Triple(WGS84_PARAMS, false, "WGS 84")
            "NAR", "NAR-C" -> Triple(NAD83_PARAMS, false, "NAD83")
            "NAS", "NAS-C" -> Triple(NAD27_PARAMS, true, "NAD27")
            else -> throw UnsupportedProjectionException("datum $datumCode")
        }
        return when (type) {
            "UT" -> {
                val zone = number(dict["Zone"])?.toInt()?.takeIf { it in 1..60 }
                    ?: throw UnsupportedProjectionException("UT (no Zone)")
                val south = text(dict["Hemisphere"])?.trim()?.uppercase()?.startsWith("S") == true
                val name = "UTM zone $zone${if (south) "S" else "N"} ($datumLabel)"
                val proj = "+proj=utm +zone=$zone${if (south) " +south" else ""} +units=m $datumParams"
                ResolvedCrs(name, create(name, proj), isGeographic = false, datumApproximate = approximate)
            }
            "GEODETIC", "GEOGRAPHIC" -> {
                val name = "Geographic ($datumLabel)"
                ResolvedCrs(name, create(name, "+proj=longlat $datumParams"), isGeographic = true, datumApproximate = approximate)
            }
            else -> throw UnsupportedProjectionException(type)
        }
    }

    private fun create(name: String, proj: String): CoordinateReferenceSystem = try {
        factory.createFromParameters(name, proj)
    } catch (e: Exception) {
        throw UnsupportedProjectionException(name)
    }

    private fun isNad27Code(code: Int): Boolean =
        code == 4267 || code in 26701..26799 || code in 32001..32099

    private fun datumCode(obj: PdfObject?): String? {
        val direct = text(obj)
        if (direct != null) return direct.trim().uppercase().ifEmpty { null }
        val dict = obj as? PdfDict ?: return null
        for (key in listOf("Key", "Code", "Datum", "Name")) {
            text(dict[key])?.let { return it.trim().uppercase() }
        }
        return dict.map.values.firstNotNullOfOrNull { text(it) }?.trim()?.uppercase()
    }

    private fun text(obj: PdfObject?): String? = when (obj) {
        is PdfString -> obj.text()
        is PdfName -> obj.value
        else -> null
    }

    private fun number(obj: PdfObject?): Double? = when (obj) {
        is PdfInt -> obj.value.toDouble()
        is PdfReal -> obj.value
        is PdfString -> obj.text().trim().toDoubleOrNull()
        is PdfName -> obj.value.trim().toDoubleOrNull()
        else -> null
    }
}
