package com.portolan.app.domain.pdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.Deflater

class PdfDocumentTest {

    private fun fixture(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/fixtures/$name")) { "missing fixture $name" }
            .use { it.readBytes() }

    private fun open(name: String): PdfDocument = PdfDocument.open(ByteArraySource(fixture(name)))

    private fun assertUtm19(doc: PdfDocument) {
        assertEquals(1, doc.pageCount)
        val page = doc.page(0)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 300.0, 400.0), page.mediaBox, 1e-9)
        assertArrayEquals(page.mediaBox, page.cropBox, 1e-9)
        assertEquals(0, page.rotate)
        assertTrue(page.dict.map.containsKey("VP"))
    }

    @Test
    fun classicXrefFileOpens() {
        open("iso32000_utm19.pdf").use { assertUtm19(it) }
    }

    @Test
    fun xrefStreamAndObjectStreamFileOpens() {
        open("iso32000_utm19_objstm.pdf").use { doc ->
            assertUtm19(doc)
            // The page's /VP array resolves to a viewport dictionary.
            val vp = doc.resolve(doc.page(0).dict["VP"]) as PdfArray
            val viewport = doc.resolve(vp.items[0]) as PdfDict
            assertTrue(viewport.map.containsKey("BBox"))
        }
    }

    @Test
    fun classicAndStreamXrefGiveSamePageDictionary() {
        open("iso32000_utm19.pdf").use { classic ->
            open("iso32000_utm19_objstm.pdf").use { stream ->
                assertEquals(classic.page(0).dict.map.keys, stream.page(0).dict.map.keys)
            }
        }
    }

    @Test
    fun rotatedPage() {
        open("iso32000_utm19_rotate90.pdf").use { assertEquals(90, it.page(0).rotate) }
    }

    @Test
    fun marginPage() {
        open("iso32000_utm19_margin.pdf").use {
            assertArrayEquals(doubleArrayOf(0.0, 0.0, 372.0, 472.0), it.page(0).mediaBox, 1e-9)
        }
    }

    @Test
    fun everyFixtureOpens() {
        val names = listOf(
            "both_utm19.pdf", "iso32000_geographic.pdf", "iso32000_mercator.pdf", "iso32000_utm19.pdf",
            "iso32000_utm19_margin.pdf", "iso32000_utm19_objstm.pdf", "iso32000_utm19_rotate90.pdf",
            "not_georeferenced.pdf", "ogcbp_nad27.pdf", "ogcbp_utm19.pdf", "ogcbp_utm19_margin.pdf",
        )
        for (name in names) {
            open(name).use {
                assertEquals(name, 1, it.pageCount)
                assertFalse(name, it.rebuilt)
            }
        }
    }

    @Test
    fun truncatedFileOpensThroughRebuild() {
        for (name in listOf("iso32000_utm19.pdf", "iso32000_utm19_objstm.pdf")) {
            val bytes = fixture(name)
            PdfDocument.open(ByteArraySource(bytes.copyOf(bytes.size - 200))).use {
                assertTrue(name, it.rebuilt)
                assertUtm19(it)
            }
        }
    }

    @Test
    fun channelSourceOpens() {
        val file = File.createTempFile("portolan", ".pdf")
        try {
            file.writeBytes(fixture("iso32000_utm19_objstm.pdf"))
            RandomAccessFile(file, "r").use { raf ->
                PdfDocument.open(ChannelByteSource(raf.channel)).use { assertUtm19(it) }
            }
        } finally {
            file.delete()
        }
    }

    @Test(expected = UnsupportedPdfException::class)
    fun encryptedTrailerIsRejected() {
        PdfDocument.open(ByteArraySource(buildPdf("/Encrypt 4 0 R")))
    }

    @Test
    fun infoAndInheritance() {
        PdfDocument.open(ByteArraySource(buildPdf("/Info 4 0 R"))).use { doc ->
            assertEquals(mapOf("Title" to "Test map", "Producer" to "hand"), doc.info())
            val page = doc.page(0)
            assertArrayEquals(doubleArrayOf(0.0, 0.0, 200.0, 100.0), page.mediaBox, 1e-9)
            assertArrayEquals(doubleArrayOf(10.0, 10.0, 190.0, 90.0), page.cropBox, 1e-9)
            assertEquals(270, page.rotate)
        }
    }

    @Test
    fun flateWithPngUpPredictor() {
        // Two rows of 3 columns with filter type 2 (Up).
        val rows = byteArrayOf(2, 1, 2, 3, 2, 1, 1, 1)
        val deflater = Deflater()
        deflater.setInput(rows)
        deflater.finish()
        val buf = ByteArray(64)
        val n = deflater.deflate(buf)
        deflater.end()
        val dict = PdfDict(
            mapOf(
                "Filter" to PdfName("FlateDecode"),
                "DecodeParms" to PdfDict(mapOf("Predictor" to PdfInt(12), "Columns" to PdfInt(3))),
            ),
        )
        assertArrayEquals(byteArrayOf(1, 2, 3, 2, 3, 4), Filters.decode(dict, buf.copyOf(n)))
    }

    @Test(expected = UnsupportedPdfException::class)
    fun unsupportedFilterIsRejected() {
        Filters.decode(PdfDict(mapOf("Filter" to PdfName("DCTDecode"))), ByteArray(0))
    }

    private fun miniWithInfo(): MiniPdf = MiniPdf.onePage("/Rotate 90")
        .obj(4, "<< /Title (Mini map) /Producer (MiniPdf) >>")
        .trailer("Info", "4 0 R")

    private fun assertMiniPage(doc: PdfDocument, form: MiniPdf.Xref) {
        assertFalse("$form must not need the rebuild path", doc.rebuilt)
        assertEquals("$form", 1, doc.pageCount)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 300.0, 400.0), doc.page(0).mediaBox, 1e-9)
        assertEquals("$form", 90, doc.page(0).rotate)
        assertEquals("$form", "Mini map", doc.info()["Title"])
    }

    @Test
    fun miniPdfOpensWithEveryXrefForm() {
        for (form in MiniPdf.Xref.entries) {
            PdfDocument.open(ByteArraySource(miniWithInfo().build(form))).use { assertMiniPage(it, form) }
        }
    }

    @Test
    fun objectStreamObjectsResolveThroughXrefStream() {
        val bytes = miniWithInfo().inObjectStream(3, 4).build(MiniPdf.Xref.STREAM)
        PdfDocument.open(ByteArraySource(bytes)).use { assertMiniPage(it, MiniPdf.Xref.STREAM) }
    }

    @Test
    fun hybridObjectOnlyInXrefStmResolves() {
        val bytes = miniWithInfo().inObjectStream(4).build(MiniPdf.Xref.HYBRID)
        // Object 4 is free in the classic table, so only /XRefStm can find it.
        val text = String(bytes, Charsets.ISO_8859_1)
        assertFalse(text.contains("\n4 0 obj"))
        assertTrue(text.contains("/XRefStm"))
        PdfDocument.open(ByteArraySource(bytes)).use { doc ->
            assertMiniPage(doc, MiniPdf.Xref.HYBRID)
            val info = doc.resolve(PdfRef(4, 0)) as PdfDict
            assertEquals("MiniPdf", (doc.resolve(info["Producer"]) as PdfString).text())
        }
    }

    @Test
    fun hybridWithPagesInObjectStreamOpens() {
        val bytes = miniWithInfo().inObjectStream(2, 3, 4).build(MiniPdf.Xref.HYBRID)
        PdfDocument.open(ByteArraySource(bytes)).use { assertMiniPage(it, MiniPdf.Xref.HYBRID) }
    }

    /** A minimal classic-xref PDF whose trailer also contains [extraTrailer]. */
    private fun buildPdf(extraTrailer: String): ByteArray {
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 /MediaBox [0 0 200 100] /Rotate -90 >>",
            "<< /Type /Page /Parent 2 0 R /CropBox [10 10 190 90] >>",
            "<< /Title (Test map) /Producer (hand) /CreationDate 5 >>",
        )
        val out = ByteArrayOutputStream()
        fun write(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        write("%PDF-1.7\n")
        val offsets = ArrayList<Int>()
        for ((i, body) in objects.withIndex()) {
            offsets += out.size()
            write("${i + 1} 0 obj\n$body\nendobj\n")
        }
        val xrefAt = out.size()
        write("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        for (off in offsets) write("%010d 00000 n \n".format(off))
        write("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R $extraTrailer >>\nstartxref\n$xrefAt\n%%EOF\n")
        return out.toByteArray()
    }
}
