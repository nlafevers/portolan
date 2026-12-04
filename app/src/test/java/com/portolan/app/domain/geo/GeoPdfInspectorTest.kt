package com.portolan.app.domain.geo

import com.portolan.app.Fixtures
import com.portolan.app.domain.pdf.ByteArraySource
import com.portolan.app.domain.pdf.ByteSource
import com.portolan.app.domain.pdf.MiniPdf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

class GeoPdfInspectorTest {

    private fun inspect(name: String): InspectResult = GeoPdfInspector.inspect(ByteArraySource(Fixtures.bytes(name)))

    private fun georeferenced(name: String): InspectResult.Georeferenced {
        val result = inspect(name)
        assertTrue("$name: expected Georeferenced, got $result", result is InspectResult.Georeferenced)
        return result as InspectResult.Georeferenced
    }

    private fun points(name: String): List<Pair<PagePoint, LatLon>> =
        Fixtures.expected.getValue(name).jsonObject.getValue("points").jsonArray.map {
            val o = it.jsonObject
            PagePoint(o.num("pageX"), o.num("pageY")) to LatLon(o.num("lat"), o.num("lon"))
        }

    @Test
    fun everyGeoreferencedFixtureIsLocated() {
        val names = Fixtures.expected.filter { (_, v) -> v.jsonObject.str("encoding") != "NONE" }.keys
        assertTrue(names.size >= 10)
        for (name in names) {
            val result = georeferenced(name)
            assertEquals(name, 0, result.pageIndex)
            val expectedEncoding = when (Fixtures.expected.getValue(name).jsonObject.str("encoding")) {
                "OGC_BP" -> Encoding.OGC_BP
                else -> Encoding.ISO32000 // ISO32000, and BOTH (ISO 32000 wins)
            }
            assertEquals(name, expectedEncoding, result.geo.encoding)
            val tolerance = if (name == "ogcbp_nad27.pdf") 25.0 else 2.0
            for ((page, expected) in points(name)) {
                val actual = result.geo.pageToLatLon(page)
                val d = GeoReference.haversine(expected, actual)
                assertTrue("$name $page: $actual is $d m from $expected", d <= tolerance)
            }
        }
    }

    @Test
    fun bothEncodingsPrefersIso32000AndAgreesWithLgiDict() {
        val both = georeferenced("both_utm19.pdf")
        val ogc = georeferenced("ogcbp_utm19.pdf")
        assertEquals(Encoding.ISO32000, both.geo.encoding)
        assertEquals(Encoding.OGC_BP, ogc.geo.encoding)
        for ((page, _) in points("both_utm19.pdf")) {
            val a = both.geo.pageToLatLon(page)
            val b = ogc.geo.pageToLatLon(page)
            val d = GeoReference.haversine(a, b)
            assertTrue("$page: $a is $d m from $b", d <= 1.0)
        }
    }

    @Test
    fun rotatedPageKeepsUnrotatedControlPoints() {
        val rotated = georeferenced("iso32000_utm19_rotate90.pdf")
        val plain = georeferenced("iso32000_utm19.pdf")
        assertEquals(90, rotated.rotate)
        assertEquals(0, plain.rotate)
        assertEquals(plain.geo.controlPoints.size, rotated.geo.controlPoints.size)
        for ((r, p) in rotated.geo.controlPoints.zip(plain.geo.controlPoints)) {
            assertEquals(p.first.x, r.first.x, 1e-6)
            assertEquals(p.first.y, r.first.y, 1e-6)
            assertEquals(p.second.lat, r.second.lat, 1e-9)
            assertEquals(p.second.lon, r.second.lon, 1e-9)
        }
    }

    @Test
    fun cropBoxIsThePageBox() {
        val result = georeferenced("iso32000_utm19_margin.pdf")
        assertEquals(listOf(0.0, 0.0, 372.0, 472.0), result.cropBox.toList())
    }

    @Test
    fun notGeoreferenced() {
        assertSame(InspectResult.NotGeoreferenced, inspect("not_georeferenced.pdf"))
    }

    // ---- bad and unsupported input ---------------------------------------------------

    /** A [ByteArraySource] that records whether it was closed. */
    private class TrackingSource(bytes: ByteArray) : ByteSource {
        private val inner = ByteArraySource(bytes)
        var closed = false
        override val size: Long get() = inner.size
        override fun read(offset: Long, length: Int): ByteArray = inner.read(offset, length)
        override fun close() {
            closed = true
        }
    }

    private fun inspectBytes(bytes: ByteArray): InspectResult {
        val source = TrackingSource(bytes)
        val result = GeoPdfInspector.inspect(source)
        assertTrue("source not closed for $result", source.closed)
        return result
    }

    private val unreadable = InspectResult.Unreadable("This file isn't a readable PDF.")

    @Test
    fun encryptedIsUnsupported() {
        val bytes = MiniPdf.onePage()
            .obj(4, "<< /Filter /Standard /V 1 /R 2 /O (x) /U (y) /P -4 >>")
            .trailer("Encrypt", "4 0 R")
            .build()
        assertEquals(InspectResult.Unsupported("This PDF is encrypted."), inspectBytes(bytes))
    }

    @Test
    fun randomBytesAreUnreadable() {
        val random = Random(42)
        for (size in listOf(1, 100, 5000, 300_000)) {
            assertEquals("size $size", unreadable, inspectBytes(random.nextBytes(size)))
        }
    }

    @Test
    fun emptyFileIsUnreadable() {
        assertEquals(unreadable, inspectBytes(ByteArray(0)))
    }

    @Test
    fun headerOnlyIsUnreadable() {
        assertEquals(unreadable, inspectBytes("%PDF-1.7".toByteArray(Charsets.ISO_8859_1)))
        assertEquals(unreadable, inspectBytes("%PDF-1.7\n".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test
    fun ioErrorIsUnreadable() {
        val source = object : ByteSource {
            var closed = false
            override val size: Long get() = 1000
            override fun read(offset: Long, length: Int): ByteArray = throw IOException("disk gone")
            override fun close() {
                closed = true
            }
        }
        assertEquals(unreadable, GeoPdfInspector.inspect(source))
        assertTrue(source.closed)
    }

    @Test
    fun unknownLgiProjectionIsUnsupportedAndNamed() {
        val bytes = MiniPdf.onePage("/LGIDict 4 0 R")
            .obj(
                4,
                "<< /Type /LGIDict /CTM [50 0 0 50 320000 4890000] /Neatline [0 0 0 400 300 400 300 0] " +
                    "/Projection << /Type /Projection /ProjectionType (XX) /Datum (NAR) >> >>",
            )
            .build()
        val result = inspectBytes(bytes)
        assertEquals(
            InspectResult.Unsupported("This map uses a projection Portolan can't read yet: XX."),
            result,
        )
    }

    @Test
    fun goodMiniPdfClosesSource() {
        val result = inspectBytes(MiniPdf.onePage().build())
        assertSame(InspectResult.NotGeoreferenced, result)
        assertFalse(result is InspectResult.Unreadable)
    }

    private fun JsonObject.num(key: String): Double = getValue(key).jsonPrimitive.double

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content
}
