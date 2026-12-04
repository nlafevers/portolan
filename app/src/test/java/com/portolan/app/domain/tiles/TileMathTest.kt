package com.portolan.app.domain.tiles

import com.portolan.app.Fixtures
import com.portolan.app.domain.geo.GeoReference
import com.portolan.app.domain.geo.Iso32000Reader
import com.portolan.app.domain.geo.PagePoint
import com.portolan.app.domain.geo.WebMercator
import com.portolan.app.domain.pdf.ByteArraySource
import com.portolan.app.domain.pdf.PdfDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class TileMathTest {

    private val scale = 200.0 / 72.0

    private val fixture: Pair<GeoReference, DoubleArray> by lazy {
        PdfDocument.open(ByteArraySource(Fixtures.bytes("iso32000_utm19.pdf"))).use {
            val page = it.page(0)
            Iso32000Reader.read(it, page)!! to page.cropBox.copyOf()
        }
    }

    @Test
    fun zoomZeroCoversTheWorld() {
        val b = TileMath.tileBoundsMeters(0, 0, 0)
        assertEquals(-20037508.34, b.minX, 0.01)
        assertEquals(-20037508.34, b.minY, 0.01)
        assertEquals(20037508.34, b.maxX, 0.01)
        assertEquals(20037508.34, b.maxY, 0.01)
        assertEquals(156543.034, TileMath.metersPerPixel(0), 0.001)
    }

    @Test
    fun tileForAndBoundsAgree() {
        val b = TileMath.tileBoundsMeters(5, 9, 11)
        assertEquals(TileId(5, 9, 11), TileMath.tileFor((b.minX + b.maxX) / 2, (b.minY + b.maxY) / 2, 5))
    }

    @Test
    fun tilesCoveringContainsTheCentreTile() {
        val (geo, _) = fixture
        val tiles = TileMath.tilesCovering(geo.footprint(), 12)
        assertTrue(tiles.isNotEmpty())
        val (mx, my) = WebMercator.toMeters(geo.pageToLatLon(PagePoint(150.0, 200.0)))
        assertTrue(TileMath.tileFor(mx, my, 12) in tiles)
        assertTrue(tiles.all { it.z == 12 })
    }

    @Test
    fun gridNodeAtCentreMapsToPageCentre() {
        val (geo, crop) = fixture
        val z = 20
        val (mx, my) = WebMercator.toMeters(geo.pageToLatLon(PagePoint(150.0, 200.0)))
        val t = TileMath.tileFor(mx, my, z)
        val step = 16
        val g = TileWarp.grid(geo, crop, 0, scale, z, t.x, t.y, step)
        val n = TileWarp.nodesPerSide(step)
        assertEquals(n * n * 2, g.size)
        val b = TileMath.tileBoundsMeters(z, t.x, t.y)
        val res = TileMath.metersPerPixel(z)
        val i = Math.round((mx - b.minX) / (step * res)).toInt()
        val j = Math.round((b.maxY - my) / (step * res)).toInt()
        val k = (j * n + i) * 2
        val expectedX = 150.0 * scale
        val expectedY = (400.0 - 200.0) * scale
        val d = hypot(g[k] - expectedX, g[k + 1] - expectedY)
        assertTrue("node ($i, $j) at (${g[k]}, ${g[k + 1]}) is $d px from page centre", d <= 1.0)
    }

    @Test
    fun maxZoomForFixture() {
        val (geo, _) = fixture
        val z = TileMath.maxZoomFor(geo, scale)
        assertTrue("maxZoom $z", z in 13..15)
        val min = TileMath.minZoomFor(geo)
        assertTrue("minZoom $min", min in 0 until z)
    }

    @Test
    fun insideNeatline() {
        val (geo, _) = fixture
        assertTrue(TileWarp.insideNeatline(geo, 150.0, 200.0))
        assertFalse(TileWarp.insideNeatline(geo, -10.0, 200.0))
    }

    @Test
    fun pyramidLevels() {
        val p = PagePyramid(834, 1112, PagePyramid.levelCount(834, 1112))
        assertEquals(3, p.levels)
        assertEquals(834 to 1112, p.levelSize(0))
        assertEquals(417 to 556, p.levelSize(1))
        assertEquals(209 to 278, p.levelSize(2))
        assertEquals(0, p.levelFor(1.0))
        assertEquals(0, p.levelFor(2.0))
        assertEquals(1, p.levelFor(4.0))
        assertEquals(2, p.levelFor(100.0))
        assertEquals(1 to 2, p.tileIndex(0, 600, 1100))
        assertEquals(2 to 3, p.tileGrid(0))
    }
}
