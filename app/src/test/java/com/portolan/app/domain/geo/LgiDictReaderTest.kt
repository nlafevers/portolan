package com.portolan.app.domain.geo

import com.portolan.app.Fixtures
import com.portolan.app.domain.pdf.ByteArraySource
import com.portolan.app.domain.pdf.PdfDocument
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LgiDictReaderTest {

    private fun read(name: String): GeoReference? =
        PdfDocument.open(ByteArraySource(Fixtures.bytes(name))).use { LgiDictReader.read(it, it.page(0)) }

    private fun assertFixtureWithin(name: String, toleranceM: Double): GeoReference {
        val geo = read(name)
        assertNotNull("$name has no LGIDict", geo)
        geo!!
        assertEquals(Encoding.OGC_BP, geo.encoding)
        val points = Fixtures.expected.getValue(name).jsonObject.getValue("points").jsonArray
        var worst = 0.0
        for (p in points) {
            val o = p.jsonObject
            val page = PagePoint(o.num("pageX"), o.num("pageY"))
            val expected = LatLon(o.num("lat"), o.num("lon"))
            val actual = geo.pageToLatLon(page)
            val d = GeoReference.haversine(expected, actual)
            worst = maxOf(worst, d)
            assertTrue("$name $page: $actual is $d m from $expected", d <= toleranceM)
        }
        println("LgiDictReaderTest $name worst error: %.3f m".format(worst))
        return geo
    }

    @Test
    fun utm19() {
        val geo = assertFixtureWithin("ogcbp_utm19.pdf", 2.0)
        assertFalse(geo.datumApproximate)
    }

    @Test fun utm19Margin() {
        val geo = assertFixtureWithin("ogcbp_utm19_margin.pdf", 2.0)
        val xs = geo.neatline.map { it.x }
        val ys = geo.neatline.map { it.y }
        assertEquals(36.0, xs.min(), 1e-6)
        assertEquals(336.0, xs.max(), 1e-6)
        assertEquals(36.0, ys.min(), 1e-6)
        assertEquals(436.0, ys.max(), 1e-6)
    }

    @Test
    fun nad27() {
        val geo = assertFixtureWithin("ogcbp_nad27.pdf", 25.0)
        assertTrue("NAD27 must be flagged datumApproximate", geo.datumApproximate)
    }

    @Test
    fun controlPointsAreNeatlineVerticesPlusCentroid() {
        val geo = read("ogcbp_utm19.pdf")!!
        assertEquals(geo.neatline.size + 1, geo.controlPoints.size)
    }

    @Test
    fun notGeoreferencedReturnsNull() {
        assertNull(read("not_georeferenced.pdf"))
    }

    @Test
    fun isoOnlyFixtureReturnsNull() {
        assertNull(read("iso32000_utm19.pdf"))
    }

    private fun kotlinx.serialization.json.JsonObject.num(key: String): Double = getValue(key).jsonPrimitive.double
}
