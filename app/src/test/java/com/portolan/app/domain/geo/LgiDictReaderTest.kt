package com.portolan.app.domain.geo

import com.portolan.app.Fixtures
import com.portolan.app.domain.pdf.ByteArraySource
import com.portolan.app.domain.pdf.MiniPdf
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

    // ---- hand-built LGIDicts with the UTM fixture's transform ------------------------
    // 50 m per PDF point, X = 50·x + 320000, Y = 50·y + 4890000, EPSG 26919, page 300 × 400.

    private val projection = "<< /Type /Projection /ProjectionType (UT) /Zone 19 /Hemisphere (N) /Datum (NAR) >>"

    private fun readMini(lgiDict: String, vararg extra: Pair<Int, String>): GeoReference? {
        val pdf = MiniPdf.onePage("/LGIDict $lgiDict")
        for ((num, text) in extra) pdf.obj(num, text)
        return PdfDocument.open(ByteArraySource(pdf.build())).use { LgiDictReader.read(it, it.page(0)) }
    }

    /** Checks the six `iso32000_utm19.pdf` points (same transform) within 2 m. */
    private fun assertUtm19Points(geo: GeoReference?) {
        assertNotNull(geo)
        geo!!
        assertEquals(Encoding.OGC_BP, geo.encoding)
        val points = Fixtures.expected.getValue("iso32000_utm19.pdf").jsonObject.getValue("points").jsonArray
        assertEquals(6, points.size)
        for (p in points) {
            val o = p.jsonObject
            val page = PagePoint(o.num("pageX"), o.num("pageY"))
            val expected = LatLon(o.num("lat"), o.num("lon"))
            val actual = geo.pageToLatLon(page)
            val d = GeoReference.haversine(expected, actual)
            assertTrue("$page: $actual is $d m from $expected", d <= 2.0)
        }
    }

    @Test
    fun ctmAndNeatlineAsStrings() {
        val geo = readMini(
            "<< /Type /LGIDict /Version (2.1) /CTM [(50) (0) (0) (50) (320000) (4890000)] " +
                "/Neatline [(0) (0) (0) (400) (300) (400) (300) (0)] /Projection $projection >>",
        )
        assertUtm19Points(geo)
        assertEquals(listOf(0.0, 0.0, 300.0, 300.0), geo!!.neatline.map { it.x })
        assertEquals(listOf(0.0, 400.0, 400.0, 0.0), geo.neatline.map { it.y })
    }

    @Test
    fun lgiDictArrayPicksTheLargestNeatline() {
        val inset = "<< /Type /LGIDict /CTM [10 0 0 10 500000 4000000] " +
            "/Neatline [5 5 5 15 15 15 15 5] /Projection $projection >>"
        val full = "<< /Type /LGIDict /CTM [50 0 0 50 320000 4890000] " +
            "/Neatline [0 0 0 400 300 400 300 0] /Projection 5 0 R >>"
        val geo = readMini("[4 0 R $full]", 4 to inset, 5 to projection)
        assertUtm19Points(geo)
        assertEquals(300.0, geo!!.neatline.maxOf { it.x }, 1e-9)
    }

    private fun registration(asStrings: Boolean): String {
        val quads = listOf(
            listOf("0", "0", "320000", "4890000"),
            listOf("0", "400", "320000", "4910000"),
            listOf("300", "400", "335000", "4910000"),
            listOf("300", "0", "335000", "4890000"),
        )
        return quads.joinToString(" ", "[", "]") { q ->
            q.joinToString(" ", "[", "]") { if (asStrings) "($it)" else it }
        }
    }

    @Test
    fun registrationNumbersInsteadOfCtm() {
        assertUtm19Points(
            readMini("<< /Type /LGIDict /Registration ${registration(false)} /Projection $projection >>"),
        )
    }

    @Test
    fun registrationStringsInsteadOfCtm() {
        val geo = readMini(
            "<< /Type /LGIDict /Registration ${registration(true)} " +
                "/Neatline [0 0 0 400 300 400 300 0] /Projection $projection >>",
        )
        assertUtm19Points(geo)
    }

    private fun kotlinx.serialization.json.JsonObject.num(key: String): Double = getValue(key).jsonPrimitive.double
}
