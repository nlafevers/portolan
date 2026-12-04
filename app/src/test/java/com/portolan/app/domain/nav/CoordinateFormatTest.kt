package com.portolan.app.domain.nav

import com.portolan.app.domain.geo.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoordinateFormatTest {
    private val conway = LatLon(44.32095854, -71.25730332)

    /** Checks an MGRS string's zone, band and square exactly and its digits within [tol] metres. */
    private fun assertMgrs(expected: String, actual: String, tol: Int = 1) {
        val e = expected.split(" ")
        val a = actual.split(" ")
        assertEquals(actual, 4, a.size)
        assertEquals(actual, e[0], a[0])
        assertEquals(actual, e[1], a[1])
        assertTrue(actual, kotlin.math.abs(e[2].toInt() - a[2].toInt()) <= tol)
        assertTrue(actual, kotlin.math.abs(e[3].toInt() - a[3].toInt()) <= tol)
    }

    @Test
    fun utmZoneBandAndMetres() {
        val utm = CoordinateFormat.utm(conway)!!
        assertEquals(19, utm.zone)
        assertEquals('T', utm.band)
        assertEquals(320000.0, utm.easting, 1.0)
        assertEquals(4910000.0, utm.northing, 1.0)
        val text = CoordinateFormat.format(conway, CoordinateStyle.UTM)
        val parts = text.split(" ")
        assertEquals("19T", parts[0])
        assertEquals(7, parts[1].length)
        assertEquals(7, parts[2].length)
        assertEquals(320000.0, parts[1].toDouble(), 1.0)
        assertEquals(4910000.0, parts[2].toDouble(), 1.0)
    }

    @Test
    fun mgrsReferences() {
        assertMgrs("19T CK 20000 10000", CoordinateFormat.format(conway, CoordinateStyle.MGRS))
        assertMgrs("19T CJ 39650 73817", CoordinateFormat.format(LatLon(44.0, -71.0), CoordinateStyle.MGRS))
        assertMgrs("56H LH 37440 91910", CoordinateFormat.format(LatLon(-33.5, 151.25), CoordinateStyle.MGRS))
    }

    @Test
    fun southernUtmUsesFalseNorthing() {
        val utm = CoordinateFormat.utm(LatLon(-33.5, 151.25))!!
        assertEquals(56, utm.zone)
        assertEquals('H', utm.band)
        assertEquals(6291910.0, utm.northing, 2.0)
    }

    @Test
    fun ddm() {
        assertEquals("33° 30.000′ S 151° 15.000′ E", CoordinateFormat.format(LatLon(-33.5, 151.25), CoordinateStyle.DDM))
        assertEquals("44° 19.258′ N 071° 15.438′ W", CoordinateFormat.format(conway, CoordinateStyle.DDM))
    }

    @Test
    fun decimalAndDms() {
        assertEquals("44.32096° N 71.25730° W", CoordinateFormat.format(conway, CoordinateStyle.LATLON_DECIMAL))
        assertEquals("44° 19′ 15.5″ N 071° 15′ 26.3″ W", CoordinateFormat.format(conway, CoordinateStyle.LATLON_DMS))
        assertEquals("33° 30′ 00.0″ S 151° 15′ 00.0″ E", CoordinateFormat.format(LatLon(-33.5, 151.25), CoordinateStyle.LATLON_DMS))
    }

    @Test
    fun roundingCarriesIntoTheNextUnit() {
        assertEquals("45° 00.000′ N 010° 00.000′ E", CoordinateFormat.format(LatLon(44.9999999, 9.9999999), CoordinateStyle.DDM))
        assertEquals("45° 00′ 00.0″ N 010° 00′ 00.0″ E", CoordinateFormat.format(LatLon(44.9999999, 9.9999999), CoordinateStyle.LATLON_DMS))
    }

    @Test
    fun polarFallsBackToDecimal() {
        assertEquals("85.00000° N 10.00000° E", CoordinateFormat.format(LatLon(85.0, 10.0), CoordinateStyle.UTM))
    }

    @Test
    fun settingNamesMapToStyles() {
        for (f in com.portolan.app.data.settings.CoordinateFormat.entries) CoordinateStyle.valueOf(f.name)
    }
}
