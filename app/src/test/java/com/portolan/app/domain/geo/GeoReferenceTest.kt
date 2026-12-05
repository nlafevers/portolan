package com.portolan.app.domain.geo

import com.portolan.app.Fixtures
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoReferenceTest {

    private val neatline = listOf(PagePoint(0.0, 0.0), PagePoint(300.0, 0.0), PagePoint(300.0, 400.0), PagePoint(0.0, 400.0))

    /** The UTM fixture sheet: 50 m per point, top-left (page (0, 400)) at (320000, 4910000). */
    private fun utmSheet(): GeoReference = GeoReference.fromTransform(
        Homography.affine(50.0, 0.0, 0.0, 50.0, 320000.0, 4890000.0),
        CrsResolver.fromEpsg(26919),
        neatline,
        Encoding.ISO32000,
    )

    private fun fixturePoints(name: String): List<Pair<PagePoint, LatLon>> =
        Fixtures.expected[name]!!.jsonObject["points"]!!.jsonArray.map {
            val o = it.jsonObject
            PagePoint(o["pageX"]!!.jsonPrimitive.double, o["pageY"]!!.jsonPrimitive.double) to
                LatLon(o["lat"]!!.jsonPrimitive.double, o["lon"]!!.jsonPrimitive.double)
        }

    @Test
    fun utmSheetMatchesFixtureWithinFiveCentimetres() {
        val geo = utmSheet()
        val points = fixturePoints("iso32000_utm19.pdf")
        assertTrue(points.any { it.first == PagePoint(150.0, 200.0) })
        for ((page, expected) in points) {
            val d = GeoReference.haversine(geo.pageToLatLon(page), expected)
            assertTrue("$page is $d m off", d < 0.05)
        }
    }

    @Test
    fun latLonToPageRoundTrips() {
        val geo = utmSheet()
        for (p in listOf(PagePoint(0.0, 0.0), PagePoint(150.0, 200.0), PagePoint(75.0, 100.0), PagePoint(300.0, 400.0))) {
            val back = geo.latLonToPage(geo.pageToLatLon(p))
            assertEquals(p.x, back.x, 1e-6)
            assertEquals(p.y, back.y, 1e-6)
        }
        val (mx, my) = WebMercator.toMeters(geo.pageToLatLon(PagePoint(150.0, 200.0)))
        val viaMeters = geo.metersToPage(mx, my)
        assertEquals(150.0, viaMeters.x, 1e-6)
        assertEquals(200.0, viaMeters.y, 1e-6)
    }

    @Test
    fun jsonRoundTripKeepsTransform() {
        val geo = utmSheet()
        val decoded = Json.decodeFromString<GeoReference>(Json.encodeToString(geo))
        assertEquals(geo, decoded)
        val p = PagePoint(123.0, 321.0)
        assertEquals(geo.pageToLatLon(p), decoded.pageToLatLon(p))
    }

    @Test
    fun containsCentreButNotOutside() {
        val geo = utmSheet()
        val centre = LatLon(44.23281153, -71.1600171)
        assertTrue(geo.contains(centre))
        // 1 km north of the top edge (44.3245 at most): about 0.009° of latitude.
        assertFalse(geo.contains(LatLon(44.3245 + 0.009, -71.1600171)))
        assertFalse(geo.contains(LatLon(44.23281153, -71.0630 + 0.0126)))
        assertEquals(4, geo.footprint().size)
        assertEquals(5, geo.controlPoints.size)
    }

    @Test
    fun metersPerPagePointIsFifty() {
        assertEquals(50.0, utmSheet().metersPerPagePoint(), 0.5)
    }

    @Test
    fun fromCrsPointsGeographicFixture() {
        val crs = CrsResolver.fromEpsg(4326)
        val points = fixturePoints("iso32000_geographic.pdf")
        val corners = points.take(4)
        val geo = GeoReference.fromCrsPoints(
            corners.map { it.first },
            corners.map { it.second.lon to it.second.lat },
            crs,
            neatline,
            Encoding.ISO32000,
        )
        assertEquals("EPSG:4326", geo.crsName)
        for ((page, expected) in points) {
            assertTrue(GeoReference.haversine(geo.pageToLatLon(page), expected) < 0.05)
        }
        // Exactly 3 points use an affine fit.
        val three = GeoReference.fromCrsPoints(
            corners.take(3).map { it.first },
            corners.take(3).map { it.second.lon to it.second.lat },
            crs,
            neatline,
            Encoding.ISO32000,
        )
        assertTrue(GeoReference.haversine(three.pageToLatLon(PagePoint(150.0, 200.0)), points[4].second) < 0.05)
        assertThrows(IllegalArgumentException::class.java) {
            GeoReference.fromCrsPoints(corners.take(2).map { it.first }, corners.take(2).map { it.second.lon to it.second.lat }, crs, neatline, Encoding.ISO32000)
        }
    }

    @Test
    fun northUpTurnIsZeroForANorthUpSheet() {
        assertEquals(0, utmSheet().northUpTurnDegrees())
    }

    @Test
    fun northUpTurnCancelsSidewaysContent() {
        // Ground north along page +x (drawn sideways, north to the right): turn 270 clockwise.
        val northRight = GeoReference.fromTransform(
            Homography.affine(0.0, 50.0, -50.0, 0.0, 340000.0, 4890000.0),
            CrsResolver.fromEpsg(26919), neatline, Encoding.ISO32000,
        )
        assertEquals(270, northRight.northUpTurnDegrees())
        // Ground north along page -x (north to the left): turn 90 clockwise.
        val northLeft = GeoReference.fromTransform(
            Homography.affine(0.0, -50.0, 50.0, 0.0, 320000.0, 4910000.0),
            CrsResolver.fromEpsg(26919), neatline, Encoding.ISO32000,
        )
        assertEquals(90, northLeft.northUpTurnDegrees())
    }
}
