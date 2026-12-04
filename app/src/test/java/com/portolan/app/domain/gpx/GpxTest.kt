package com.portolan.app.domain.gpx

import com.portolan.app.domain.geo.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpxTest {

    @Test
    fun writeThenReadRoundTripsThreePoints() {
        val points = listOf(
            GpxPoint(44.3209500, -71.2573000, 1234.5, 1_764_806_400_000L),
            GpxPoint(44.3210123, -71.2574456, null, 1_764_806_405_000L),
            GpxPoint(44.3211876, -71.2575999, 1236.0, 1_764_806_410_000L),
        )
        val xml = Gpx.write("Track 2025-12-04 08:00 & <test>", points)

        assertTrue(xml.contains("version=\"1.1\""))
        assertTrue(xml.contains("creator=\"Portolan\""))
        assertTrue(xml.contains("<time>2025-12-04T00:00:00Z</time>"))
        assertTrue(xml.contains("<ele>1234.5</ele>"))
        assertTrue(xml.contains("&amp; &lt;test&gt;"))
        assertEquals(2, Regex("<ele>").findAll(xml).count())

        val data = Gpx.read(xml)
        assertEquals(1, data.tracks.size)
        assertEquals(0, data.waypoints.size)
        val read = data.tracks[0]
        assertEquals(3, read.size)
        for ((p, ll) in points.zip(read)) {
            assertEquals(p.lat, ll.lat, 1e-7)
            assertEquals(p.lon, ll.lon, 1e-7)
        }
    }

    @Test
    fun readsWaypointAndTwoSegments() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!-- exported elsewhere -->
            <gpx version="1.1" creator="Other" xmlns="http://www.topografix.com/GPX/1/1">
              <metadata><name>Ignored</name></metadata>
              <wpt lat="44.27" lon='-71.30'><ele>1917</ele><name>Summit &amp; hut</name></wpt>
              <trk>
                <name>Loop</name>
                <trkseg>
                  <trkpt lat="44.1" lon="-71.1"/>
                  <trkpt lat="44.2" lon="-71.2"><time>2025-01-01T00:00:00Z</time></trkpt>
                </trkseg>
                <trkseg>
                  <trkpt lat="44.3" lon="-71.3"></trkpt>
                  <trkpt lat="44.4" lon="-71.4"/>
                  <trkpt lat="44.5" lon="-71.5"/>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()
        val data = Gpx.read(xml)
        assertEquals(listOf("Summit & hut" to LatLon(44.27, -71.30)), data.waypoints)
        assertEquals(2, data.tracks.size)
        assertEquals(listOf(LatLon(44.1, -71.1), LatLon(44.2, -71.2)), data.tracks[0])
        assertEquals(3, data.tracks[1].size)
        assertEquals(LatLon(44.5, -71.5), data.tracks[1][2])
    }

    @Test
    fun ignoresDoctypeAndCustomEntities() {
        val xml = """
            <?xml version="1.0"?>
            <!DOCTYPE gpx [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> <!ENTITY x "y>z"> ]>
            <gpx:gpx xmlns:gpx="http://www.topografix.com/GPX/1/1">
              <gpx:wpt lat="1" lon="2"><gpx:name>&xxe;</gpx:name></gpx:wpt>
              <gpx:rte><gpx:rtept lat="3" lon="4"/><gpx:rtept lat="bad" lon="4"/></gpx:rte>
            </gpx:gpx>
        """.trimIndent()
        val data = Gpx.read(xml)
        assertEquals(1, data.waypoints.size)
        assertEquals("&xxe;", data.waypoints[0].first)
        assertFalse(data.waypoints[0].first.contains("root"))
        assertEquals(listOf(listOf(LatLon(3.0, 4.0))), data.tracks)
    }
}
