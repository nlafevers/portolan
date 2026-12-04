package com.portolan.app.domain.pdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfObjectParserTest {

    private fun parse(text: String, offset: Int = 0): Pair<PdfObject, Int> =
        PdfObjectParser.parse(text.toByteArray(Charsets.ISO_8859_1), offset)

    private fun value(text: String): PdfObject = parse(text).first

    @Test
    fun parsesPageDictionary() {
        val text = "<< /Type /Page /MediaBox [0 0 612 792] /Rotate 90 /VP [7 0 R] >>"
        val (obj, end) = parse(text)
        val dict = obj as PdfDict
        assertEquals(text.length, end)
        assertEquals("Page", dict.name("Type"))
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 612.0, 792.0), dict.numbers("MediaBox"), 0.0)
        assertEquals(PdfInt(90), dict["Rotate"])
        assertEquals(PdfArray(listOf(PdfRef(7, 0))), dict["VP"])
    }

    @Test
    fun parsesLiteralStringEscapes() {
        val s = value("(a\\(b\\)c\\101)") as PdfString
        assertArrayEquals("a(b)cA".toByteArray(), s.bytes)
    }

    @Test
    fun parsesNestedParenthesesAndLineContinuation() {
        val s = value("(x(y)z\\\nw\\n\\t)") as PdfString
        assertEquals("x(y)zw\n\t", s.text())
    }

    @Test
    fun parsesHexString() {
        val s = value("<48656C6C6F>") as PdfString
        assertEquals("Hello", s.text())
        assertEquals("Hello", (value("<48 65 6c 6c 6f>") as PdfString).text())
    }

    @Test
    fun decodesUtf16TextString() {
        val s = value("<FEFF00480069>") as PdfString
        assertEquals("Hi", s.text())
    }

    @Test
    fun decodesNameEscapes() {
        assertEquals(PdfName("A B"), value("/A#20B"))
    }

    @Test
    fun parsesNestedArraysAndDicts() {
        val obj = value("[1 [2 [3]] << /K << /L [true false null] >> >> (s)]") as PdfArray
        assertEquals(4, obj.items.size)
        assertEquals(PdfInt(1), obj.items[0])
        assertEquals(PdfArray(listOf(PdfInt(2), PdfArray(listOf(PdfInt(3))))), obj.items[1])
        val inner = (obj.items[2] as PdfDict)["K"] as PdfDict
        assertEquals(PdfArray(listOf(PdfBool(true), PdfBool(false), PdfNull)), inner["L"])
        assertEquals("s", (obj.items[3] as PdfString).text())
    }

    @Test
    fun parsesReals() {
        assertEquals(PdfReal(-0.5), value("-.5"))
        assertEquals(PdfReal(3.0), value("3."))
        assertEquals(-0.5, value("-.5").asNumber()!!, 0.0)
        assertEquals(PdfInt(-12), value("-12"))
    }

    @Test
    fun skipsComments() {
        assertEquals(PdfInt(5), value("% comment\n  5"))
    }

    @Test
    fun integerNotFollowedByReferenceStaysInteger() {
        val (obj, end) = parse("12 0 foo")
        assertEquals(PdfInt(12), obj)
        assertEquals(2, end)
    }

    @Test
    fun parsesIndirectObject() {
        val text = "3 0 obj\n<< /A 1 >>\nendobj\n"
        val (obj, end) = parse(text)
        assertEquals(PdfDict(mapOf("A" to PdfInt(1))), obj)
        assertEquals(text.indexOf("endobj") + "endobj".length, end)
    }

    @Test
    fun parsesStreamObjectHeader() {
        val header = "5 0 obj\n<< /Length 4 /Filter /FlateDecode >>\nstream\r\n"
        val text = header + "DATA\nendstream\nendobj\n"
        val (obj, end) = PdfObjectParser.parse(text.toByteArray(Charsets.ISO_8859_1), 0, baseOffset = 100)
        val stream = obj as PdfStream
        assertEquals("FlateDecode", stream.dict.name("Filter"))
        assertEquals(100L + header.length, stream.dataOffset)
        assertEquals(4L, stream.length)
        assertEquals(text.indexOf("endobj") + "endobj".length, end)
    }

    @Test
    fun streamWithIndirectLengthIsUnresolved() {
        val header = "6 0 obj << /Length 9 0 R >> stream\n"
        val (obj, end) = parse(header + "xyz")
        val stream = obj as PdfStream
        assertEquals(-1L, stream.length)
        assertEquals(PdfRef(9, 0), stream.dict["Length"])
        assertEquals(header.length.toLong(), stream.dataOffset)
        assertEquals(header.length, end)
    }

    @Test
    fun parsesAtOffset() {
        val (obj, end) = parse("junk /Name rest", 5)
        assertEquals(PdfName("Name"), obj)
        assertEquals(10, end)
    }

    @Test
    fun byteArraySourceReadsAndTruncates() {
        val src = ByteArraySource("abcdef".toByteArray())
        assertEquals(6L, src.size)
        assertArrayEquals("cd".toByteArray(), src.read(2, 2))
        assertArrayEquals("ef".toByteArray(), src.read(4, 10))
        assertTrue(src.read(6, 3).isEmpty())
    }
}
