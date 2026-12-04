package com.portolan.app.domain.geo

import com.portolan.app.Fixtures
import com.portolan.app.domain.pdf.ByteArraySource
import com.portolan.app.domain.pdf.PdfDocument
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Iso32000ReaderTest {

    private fun read(name: String): GeoReference? =
        PdfDocument.open(ByteArraySource(Fixtures.bytes(name))).use { Iso32000Reader.read(it, it.page(0)) }

    private fun assertFixtureWithin2m(name: String) {
        val geo = read(name)
        assertNotNull("$name has no GEO measure", geo)
        geo!!
        assertEquals(Encoding.ISO32000, geo.encoding)
        val points = Fixtures.expected.getValue(name).jsonObject.getValue("points").jsonArray
        for (p in points) {
            val o = p.jsonObject
            val page = PagePoint(o.num("pageX"), o.num("pageY"))
            val expected = LatLon(o.num("lat"), o.num("lon"))
            val actual = geo.pageToLatLon(page)
            val d = GeoReference.haversine(expected, actual)
            assertTrue("$name $page: $actual is $d m from $expected", d <= 2.0)
        }
    }

    @Test fun utm19() = assertFixtureWithin2m("iso32000_utm19.pdf")

    @Test fun utm19Margin() = assertFixtureWithin2m("iso32000_utm19_margin.pdf")

    @Test fun utm19ObjStm() = assertFixtureWithin2m("iso32000_utm19_objstm.pdf")

    @Test fun geographic() = assertFixtureWithin2m("iso32000_geographic.pdf")

    @Test fun mercator() = assertFixtureWithin2m("iso32000_mercator.pdf")

    @Test
    fun marginNeatlineIsTheViewportSquare() {
        val geo = read("iso32000_utm19_margin.pdf")!!
        val xs = geo.neatline.map { it.x }
        val ys = geo.neatline.map { it.y }
        assertEquals(4, geo.neatline.size)
        assertEquals(36.0, xs.min(), 1e-6)
        assertEquals(336.0, xs.max(), 1e-6)
        assertEquals(36.0, ys.min(), 1e-6)
        assertEquals(436.0, ys.max(), 1e-6)
        for (pt in geo.neatline) {
            assertTrue("$pt is not a corner", (pt.x == 36.0 || pt.x == 336.0) && (pt.y == 36.0 || pt.y == 436.0))
        }
        assertEquals(4, geo.neatline.toSet().size)
    }

    @Test
    fun notGeoreferencedReturnsNull() {
        assertNull(read("not_georeferenced.pdf"))
    }

    private fun kotlinx.serialization.json.JsonObject.num(key: String): Double = getValue(key).jsonPrimitive.double
}
