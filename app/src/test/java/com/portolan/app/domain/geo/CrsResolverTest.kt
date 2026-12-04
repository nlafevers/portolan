package com.portolan.app.domain.geo

import com.portolan.app.domain.pdf.PdfDict
import com.portolan.app.domain.pdf.PdfInt
import com.portolan.app.domain.pdf.PdfName
import com.portolan.app.domain.pdf.PdfObject
import com.portolan.app.domain.pdf.PdfString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot

class CrsResolverTest {

    private companion object {
        /** The `/WKT` of the `/Projection` dict in `fixtures/ogcbp_utm19.pdf` (GDAL 3.8). */
        const val GDAL_UTM19_WKT =
            """PROJCS["NAD83 / UTM zone 19N",GEOGCS["NAD83",DATUM["North_American_Datum_1983",""" +
                """SPHEROID["GRS 1980",6378137,298.257222101,AUTHORITY["EPSG","7019"]],AUTHORITY["EPSG","6269"]],""" +
                """PRIMEM["Greenwich",0,AUTHORITY["EPSG","8901"]],UNIT["degree",0.0174532925199433,""" +
                """AUTHORITY["EPSG","9122"]],AUTHORITY["EPSG","4269"]],PROJECTION["Transverse_Mercator"],""" +
                """PARAMETER["latitude_of_origin",0],PARAMETER["central_meridian",-69],""" +
                """PARAMETER["scale_factor",0.9996],PARAMETER["false_easting",500000],""" +
                """PARAMETER["false_northing",0],UNIT["metre",1,AUTHORITY["EPSG","9001"]],""" +
                """AXIS["Easting",EAST],AXIS["Northing",NORTH],AUTHORITY["EPSG","26919"]]"""

        val NO_AUTHORITY_UTM19_WKT = GDAL_UTM19_WKT.replace(Regex(""",AUTHORITY\["EPSG","\d+"]"""), "")
    }

    private fun str(s: String) = PdfString(s.toByteArray(Charsets.ISO_8859_1))

    private fun dict(vararg entries: Pair<String, PdfObject>) = PdfDict(mapOf(*entries))

    /** Approximate ground distance in metres between two nearby points. */
    private fun metres(a: LatLon, b: LatLon): Double {
        val dLat = (a.lat - b.lat) * 111_320.0
        val dLon = (a.lon - b.lon) * 111_320.0 * cos(Math.toRadians(a.lat))
        return hypot(dLat, dLon)
    }

    @Test
    fun epsg26919UtmNad83() {
        val crs = CrsResolver.fromEpsg(26919)
        val p = crs.toWgs84(320000.0, 4910000.0)
        assertEquals(44.32095854, p.lat, 1e-6)
        assertEquals(-71.25730332, p.lon, 1e-6)
        assertFalse(crs.isGeographic)
        assertFalse(crs.datumApproximate)
    }

    @Test
    fun epsg3395WorldMercator() {
        val p = CrsResolver.fromEpsg(3395).toWgs84(-7930000.0, 5490000.0)
        assertEquals(44.35073326, p.lat, 1e-6)
        assertEquals(-71.23640203, p.lon, 1e-6)
    }

    @Test
    fun epsg26719Nad27IsApproximate() {
        val crs = CrsResolver.fromEpsg(26719)
        assertTrue(crs.datumApproximate)
        val p = crs.toWgs84(320000.0, 4910000.0)
        assertTrue(metres(p, LatLon(44.3229873, -71.25692911)) < 25.0)
    }

    @Test
    fun epsg4326IsGeographic() {
        val crs = CrsResolver.fromEpsg(4326)
        assertTrue(crs.isGeographic)
        val p = crs.toWgs84(-71.0, 44.0)
        assertEquals(44.0, p.lat, 1e-9)
        assertEquals(-71.0, p.lon, 1e-9)
    }

    @Test
    fun gdalWktResolvesToEpsgAuthority() {
        val crs = CrsResolver.fromWkt(GDAL_UTM19_WKT)
        assertEquals("EPSG:26919", crs.name)
    }

    @Test
    fun wktWithoutAuthorityIsTranslated() {
        val expected = CrsResolver.fromEpsg(26919).toWgs84(320000.0, 4910000.0)
        val crs = CrsResolver.fromWkt(NO_AUTHORITY_UTM19_WKT)
        assertEquals("NAD83 / UTM zone 19N", crs.name)
        assertFalse(crs.datumApproximate)
        val p = crs.toWgs84(320000.0, 4910000.0)
        assertTrue(metres(p, expected) < 0.01)
    }

    @Test
    fun nad27WktWithoutAuthorityIsApproximate() {
        val wkt = NO_AUTHORITY_UTM19_WKT
            .replace("North_American_Datum_1983", "North_American_Datum_1927")
            .replace("""SPHEROID["GRS 1980",6378137,298.257222101]""", """SPHEROID["Clarke 1866",6378206.4,294.978698213898]""")
        val crs = CrsResolver.fromWkt(wkt)
        assertTrue(crs.datumApproximate)
        val p = crs.toWgs84(320000.0, 4910000.0)
        assertTrue(metres(p, LatLon(44.3229873, -71.25692911)) < 25.0)
    }

    @Test
    fun lgiDictWithWkt() {
        val crs = CrsResolver.fromLgiProjection(
            dict("ProjectionType" to str("UT"), "Zone" to PdfInt(19), "WKT" to str(GDAL_UTM19_WKT)),
        )
        assertEquals("EPSG:26919", crs.name)
    }

    @Test
    fun lgiDictUtmNad83Codes() {
        val crs = CrsResolver.fromLgiProjection(
            dict(
                "ProjectionType" to str("UT"),
                "Zone" to PdfInt(19),
                "Hemisphere" to str("N"),
                "Datum" to str("NAR"),
            ),
        )
        assertFalse(crs.datumApproximate)
        val p = crs.toWgs84(320000.0, 4910000.0)
        assertEquals(44.32095854, p.lat, 1e-6)
        assertEquals(-71.25730332, p.lon, 1e-6)
    }

    @Test
    fun lgiDictUtmNad27CodesAsNames() {
        val crs = CrsResolver.fromLgiProjection(
            dict(
                "ProjectionType" to PdfName("UT"),
                "Zone" to PdfInt(19),
                "Hemisphere" to PdfName("N"),
                "Datum" to dict("Key" to str("NAS")),
            ),
        )
        assertTrue(crs.datumApproximate)
        val p = crs.toWgs84(320000.0, 4910000.0)
        assertTrue(metres(p, LatLon(44.3229873, -71.25692911)) < 25.0)
    }

    @Test
    fun lgiDictGeographic() {
        val crs = CrsResolver.fromLgiProjection(
            dict("ProjectionType" to str("GEODETIC"), "Datum" to str("WGE")),
        )
        assertTrue(crs.isGeographic)
        val p = crs.toWgs84(-71.0, 44.0)
        assertEquals(44.0, p.lat, 1e-9)
        assertEquals(-71.0, p.lon, 1e-9)
    }

    @Test
    fun unknownProjectionTypeThrows() {
        val e = assertThrows(UnsupportedProjectionException::class.java) {
            CrsResolver.fromLgiProjection(dict("ProjectionType" to str("XX"), "Datum" to str("WGE")))
        }
        assertEquals("unsupported projection: XX", e.message)
    }

    @Test
    fun unknownWktProjectionThrows() {
        val wkt = NO_AUTHORITY_UTM19_WKT.replace("Transverse_Mercator", "Hotine_Oblique_Mercator")
        assertThrows(UnsupportedProjectionException::class.java) { CrsResolver.fromWkt(wkt) }
    }

    @Test
    fun fromWgs84RoundTripsEpsg26919() {
        val crs = CrsResolver.fromEpsg(26919)
        val (x, y) = crs.fromWgs84(crs.toWgs84(320000.0, 4910000.0))
        assertEquals(320000.0, x, 1e-3)
        assertEquals(4910000.0, y, 1e-3)
    }

    @Test
    fun projectOnEpsg26919() {
        val (x, y) = CrsResolver.fromEpsg(26919).project(-71.25730332, 44.32095854)
        assertEquals(320000.0, x, 0.01)
        assertEquals(4910000.0, y, 0.01)
    }

    @Test
    fun projectIsIdentityForGeographic() {
        assertEquals(-71.0 to 44.0, CrsResolver.fromEpsg(4326).project(-71.0, 44.0))
    }

    @Test
    fun fromProjRecreatesEpsg26919AndNad27() {
        for (code in listOf(26919, 26719)) {
            val crs = CrsResolver.fromEpsg(code)
            val copy = CrsResolver.fromProj(crs.name, crs.projString, crs.datumApproximate)
            assertEquals(crs.datumApproximate, copy.datumApproximate)
            assertEquals(crs.isGeographic, copy.isGeographic)
            val a = crs.toWgs84(320000.0, 4910000.0)
            val b = copy.toWgs84(320000.0, 4910000.0)
            assertEquals(a.lat, b.lat, 1e-9)
            assertEquals(a.lon, b.lon, 1e-9)
        }
        assertTrue(CrsResolver.fromEpsg(26719).projString.contains(CrsResolver.NAD27_PARAMS))
    }
}
