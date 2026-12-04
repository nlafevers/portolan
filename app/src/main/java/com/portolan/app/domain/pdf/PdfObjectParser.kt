package com.portolan.app.domain.pdf

/** Parses PDF objects from a byte window (ISO 32000 section 7.3). */
object PdfObjectParser {

    /**
     * Parses one object at [offset] in [bytes] and returns it with the offset just after it.
     *
     * Recognises `n g R` as a [PdfRef] and `n g obj … endobj` as an indirect object whose
     * value is returned. When that value is a dictionary followed by `stream`, a [PdfStream]
     * is returned whose `dataOffset` is [baseOffset] plus the window offset just after the
     * EOL following `stream` (pass the window's file position as [baseOffset] to get file
     * offsets). Its `length` is the direct `/Length`, or -1 if `/Length` is a reference.
     * For a stream, the returned offset is past `endstream`/`endobj` when the length is
     * known and the data lies inside the window, else the data start.
     */
    fun parse(
        bytes: ByteArray,
        offset: Int,
        baseOffset: Long = 0L,
        end: Int = bytes.size,
    ): Pair<PdfObject, Int> {
        val lexer = PdfLexer(bytes, offset, end)
        val obj = parseValue(lexer, baseOffset, topLevel = true)
        return obj to lexer.pos
    }

    private fun parseValue(lexer: PdfLexer, baseOffset: Long, topLevel: Boolean): PdfObject =
        when (val token = lexer.next()) {
            is PdfToken.Integer -> integerOrReference(lexer, token.value, baseOffset, topLevel)
            is PdfToken.Real -> PdfReal(token.value)
            is PdfToken.StringLit -> PdfString(token.bytes)
            is PdfToken.Name -> PdfName(token.value)
            PdfToken.ArrayStart -> array(lexer, baseOffset)
            PdfToken.DictStart -> dict(lexer, baseOffset)
            is PdfToken.Keyword -> when (token.value) {
                "true" -> PdfBool(true)
                "false" -> PdfBool(false)
                "null" -> PdfNull
                else -> throw PdfSyntaxException("Unexpected keyword '${token.value}' at ${lexer.pos}")
            }
            PdfToken.ArrayEnd, PdfToken.DictEnd ->
                throw PdfSyntaxException("Unexpected $token at ${lexer.pos}")
            PdfToken.Eof -> throw PdfSyntaxException("Unexpected end of data")
        }

    private fun integerOrReference(
        lexer: PdfLexer,
        first: Long,
        baseOffset: Long,
        topLevel: Boolean,
    ): PdfObject {
        val mark = lexer.pos
        val second = lexer.next()
        if (second is PdfToken.Integer) {
            val third = lexer.next()
            if (third is PdfToken.Keyword) {
                when (third.value) {
                    "R" -> return PdfRef(first.toInt(), second.value.toInt())
                    "obj" -> if (topLevel) return indirectObject(lexer, baseOffset)
                }
            }
        }
        lexer.pos = mark
        return PdfInt(first)
    }

    private fun indirectObject(lexer: PdfLexer, baseOffset: Long): PdfObject {
        val value = parseValue(lexer, baseOffset, topLevel = false)
        val mark = lexer.pos
        val next = lexer.next()
        if (next is PdfToken.Keyword && next.value == "stream" && value is PdfDict) {
            return stream(lexer, value, baseOffset)
        }
        if (!(next is PdfToken.Keyword && next.value == "endobj")) lexer.pos = mark // tolerate missing endobj
        return value
    }

    private fun stream(lexer: PdfLexer, dict: PdfDict, baseOffset: Long): PdfStream {
        val bytes = lexer.bytes
        var p = lexer.pos
        // Tolerate stray spaces before the EOL, then consume CRLF, LF or a lone CR.
        while (p < lexer.end && (bytes[p] == SPACE || bytes[p] == TAB)) p++
        if (p < lexer.end && bytes[p] == PdfLexer.CR) p++
        if (p < lexer.end && bytes[p] == PdfLexer.LF) p++
        val dataStart = p
        val length = (dict["Length"] as? PdfInt)?.value ?: -1L
        lexer.pos = dataStart
        if (length >= 0 && dataStart + length <= lexer.end) {
            lexer.pos = (dataStart + length).toInt()
            consumeKeyword(lexer, "endstream")
            consumeKeyword(lexer, "endobj")
        }
        return PdfStream(dict, baseOffset + dataStart, length)
    }

    private fun consumeKeyword(lexer: PdfLexer, keyword: String) {
        val mark = lexer.pos
        val token = try {
            lexer.next()
        } catch (_: PdfSyntaxException) {
            null
        }
        if (!(token is PdfToken.Keyword && token.value == keyword)) lexer.pos = mark
    }

    private fun array(lexer: PdfLexer, baseOffset: Long): PdfArray {
        val items = ArrayList<PdfObject>()
        while (true) {
            val mark = lexer.pos
            if (lexer.next() == PdfToken.ArrayEnd) return PdfArray(items)
            lexer.pos = mark
            items += parseValue(lexer, baseOffset, topLevel = false)
        }
    }

    private fun dict(lexer: PdfLexer, baseOffset: Long): PdfDict {
        val map = LinkedHashMap<String, PdfObject>()
        while (true) {
            when (val key = lexer.next()) {
                PdfToken.DictEnd -> return PdfDict(map)
                is PdfToken.Name -> {
                    val value = parseValue(lexer, baseOffset, topLevel = false)
                    // A null value is equivalent to an absent entry.
                    if (value != PdfNull) map[key.value] = value
                }
                else -> throw PdfSyntaxException("Expected name key in dictionary, got $key at ${lexer.pos}")
            }
        }
    }

    private const val SPACE: Byte = 0x20
    private const val TAB: Byte = 0x09
}
