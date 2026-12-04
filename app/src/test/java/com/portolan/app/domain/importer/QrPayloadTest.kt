package com.portolan.app.domain.importer

import org.junit.Assert.assertEquals
import org.junit.Test

class QrPayloadTest {
    @Test
    fun httpsUrlIsKept() {
        assertEquals(
            QrPayload.MapUrl("https://caltopo.com/p/ABC12"),
            QrPayload.parse("https://caltopo.com/p/ABC12"),
        )
    }

    @Test
    fun httpUrlIsUpgraded() {
        assertEquals(
            QrPayload.MapUrl("https://example.com/a.pdf"),
            QrPayload.parse("http://example.com/a.pdf"),
        )
    }

    @Test
    fun qfieldImportIsUnwrappedAndDecoded() {
        assertEquals(
            QrPayload.MapUrl("https://example.com/map.pdf"),
            QrPayload.parse("qfield://local?import=https%3A%2F%2Fexample.com%2Fmap.pdf"),
        )
    }

    @Test
    fun portolanImportIsUnwrapped() {
        assertEquals(
            QrPayload.MapUrl("https://example.com/m.pdf"),
            QrPayload.parse("portolan://import?url=https://example.com/m.pdf"),
        )
    }

    @Test
    fun plainTextIsText() {
        assertEquals(
            QrPayload.Text("Meet at the trailhead 7am"),
            QrPayload.parse("Meet at the trailhead 7am"),
        )
    }

    @Test
    fun whitespaceAndSchemeCaseAreHandled() {
        assertEquals(
            QrPayload.MapUrl("https://example.com/x.pdf"),
            QrPayload.parse("  HTTPS://example.com/x.pdf\n"),
        )
    }

    @Test
    fun unwrappedHttpIsUpgradedAndNonWebIsText() {
        assertEquals(
            QrPayload.MapUrl("https://example.com/m.pdf"),
            QrPayload.parse("portolan://import?url=http%3A%2F%2Fexample.com%2Fm.pdf"),
        )
        assertEquals(
            QrPayload.Text("qfield://local?import=file%3A%2F%2F%2Fsdcard%2Fm.pdf"),
            QrPayload.parse("qfield://local?import=file%3A%2F%2F%2Fsdcard%2Fm.pdf"),
        )
    }

    @Test
    fun htmlPdfLinksPutsSameHostFirst() {
        val html = """
            <a href="https://other.org/x.pdf">Other</a>
            <a href="/files/map.pdf?dl=1">Map</a>
            <a href="/about">About</a>
        """.trimIndent()
        assertEquals(
            listOf("https://caltopo.com/files/map.pdf?dl=1", "https://other.org/x.pdf"),
            HtmlPdfLinks.find(html, "https://caltopo.com/p/ABC"),
        )
    }

    @Test
    fun htmlPdfLinksHandlesQuotesEntitiesDuplicatesAndLimit() {
        val html = buildString {
            append("<a href='/a.PDF?x=1&amp;y=2'>a</a>")
            append("<a href=\"/a.PDF?x=1&y=2\">dup</a>")
            for (i in 1..6) append("<a href=\"/m$i.pdf\">m</a>")
        }
        val links = HtmlPdfLinks.find(html, "https://caltopo.com/p/ABC")
        assertEquals(5, links.size)
        assertEquals("https://caltopo.com/a.PDF?x=1&y=2", links[0])
        assertEquals("https://caltopo.com/m1.pdf", links[1])
    }
}
