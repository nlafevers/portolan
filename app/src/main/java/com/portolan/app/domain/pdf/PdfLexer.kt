package com.portolan.app.domain.pdf

import java.io.ByteArrayOutputStream

/** Lexical tokens of PDF syntax (ISO 32000 section 7.2). */
sealed interface PdfToken {
    data class Integer(val value: Long) : PdfToken
    data class Real(val value: Double) : PdfToken
    class StringLit(val bytes: ByteArray) : PdfToken
    data class Name(val value: String) : PdfToken
    /** Any bare word, e.g. `true`, `obj`, `stream`, `R`, `xref`, `trailer`, `startxref`. */
    data class Keyword(val value: String) : PdfToken
    data object ArrayStart : PdfToken
    data object ArrayEnd : PdfToken
    data object DictStart : PdfToken
    data object DictEnd : PdfToken
    data object Eof : PdfToken
}

class PdfSyntaxException(message: String) : RuntimeException(message)

/**
 * Tokenizer over the window `bytes[start, end)`. [pos] is the current offset in [bytes]
 * and may be saved and restored for look-ahead.
 */
class PdfLexer(
    val bytes: ByteArray,
    start: Int = 0,
    val end: Int = bytes.size,
) {
    var pos: Int = start

    /** Skips whitespace and `%` comments. */
    fun skipWhitespace() {
        while (pos < end) {
            val c = bytes[pos].toInt() and 0xFF
            if (isWhitespace(c)) {
                pos++
            } else if (c == '%'.code) {
                while (pos < end && bytes[pos] != CR && bytes[pos] != LF) pos++
            } else {
                return
            }
        }
    }

    fun next(): PdfToken {
        skipWhitespace()
        if (pos >= end) return PdfToken.Eof
        val c = bytes[pos].toInt() and 0xFF
        return when {
            c == '['.code -> { pos++; PdfToken.ArrayStart }
            c == ']'.code -> { pos++; PdfToken.ArrayEnd }
            c == '<'.code && peek(1) == '<'.code -> { pos += 2; PdfToken.DictStart }
            c == '>'.code && peek(1) == '>'.code -> { pos += 2; PdfToken.DictEnd }
            c == '<'.code -> hexString()
            c == '('.code -> literalString()
            c == '/'.code -> name()
            c == '+'.code || c == '-'.code || c == '.'.code || c in DIGITS -> number()
            isDelimiter(c) -> throw PdfSyntaxException("Unexpected '${c.toChar()}' at $pos")
            else -> keyword()
        }
    }

    private fun peek(ahead: Int): Int =
        if (pos + ahead < end) bytes[pos + ahead].toInt() and 0xFF else -1

    private fun number(): PdfToken {
        val startPos = pos
        var negative = false
        if (bytes[pos] == '+'.code.toByte() || bytes[pos] == '-'.code.toByte()) {
            negative = bytes[pos] == '-'.code.toByte()
            pos++
            // Tolerate doubled signs such as "--5" seen in some producers.
            while (pos < end && (bytes[pos] == '-'.code.toByte() || bytes[pos] == '+'.code.toByte())) pos++
        }
        val digitsStart = pos
        var sawDot = false
        var sawDigit = false
        while (pos < end) {
            val c = bytes[pos].toInt() and 0xFF
            if (c in DIGITS) {
                sawDigit = true
            } else if (c == '.'.code && !sawDot) {
                sawDot = true
            } else {
                break
            }
            pos++
        }
        if (!sawDigit) {
            // A lone sign or dot: treat as zero, as most readers do.
            return if (sawDot) PdfToken.Real(0.0) else PdfToken.Integer(0)
        }
        val text = String(bytes, digitsStart, pos - digitsStart, Charsets.ISO_8859_1)
        if (!sawDot) {
            val v = text.toLongOrNull()
            if (v != null) return PdfToken.Integer(if (negative) -v else v)
        }
        val d = text.toDoubleOrNull()
            ?: throw PdfSyntaxException("Bad number at $startPos")
        return PdfToken.Real(if (negative) -d else d)
    }

    private fun literalString(): PdfToken {
        pos++ // (
        val out = ByteArrayOutputStream()
        var depth = 1
        while (pos < end) {
            val c = bytes[pos].toInt() and 0xFF
            pos++
            when (c) {
                '('.code -> { depth++; out.write(c) }
                ')'.code -> {
                    depth--
                    if (depth == 0) return PdfToken.StringLit(out.toByteArray())
                    out.write(c)
                }
                '\\'.code -> escape(out)
                CR.toInt() -> {
                    // An unescaped EOL (CR, LF or CRLF) is read as a single LF.
                    if (pos < end && bytes[pos] == LF) pos++
                    out.write(LF.toInt())
                }
                else -> out.write(c)
            }
        }
        throw PdfSyntaxException("Unterminated literal string")
    }

    private fun escape(out: ByteArrayOutputStream) {
        if (pos >= end) return
        val c = bytes[pos].toInt() and 0xFF
        pos++
        when (c) {
            'n'.code -> out.write('\n'.code)
            'r'.code -> out.write('\r'.code)
            't'.code -> out.write('\t'.code)
            'b'.code -> out.write('\b'.code)
            'f'.code -> out.write(0x0C)
            '('.code, ')'.code, '\\'.code -> out.write(c)
            CR.toInt() -> if (pos < end && bytes[pos] == LF) pos++ // line continuation
            LF.toInt() -> Unit // line continuation
            in OCTAL -> {
                var v = c - '0'.code
                var count = 1
                while (count < 3 && pos < end && (bytes[pos].toInt() and 0xFF) in OCTAL) {
                    v = v * 8 + (bytes[pos] - '0'.code.toByte())
                    pos++
                    count++
                }
                out.write(v and 0xFF)
            }
            else -> out.write(c) // unknown escape: the backslash is ignored
        }
    }

    private fun hexString(): PdfToken {
        pos++ // <
        val out = ByteArrayOutputStream()
        var high = -1
        while (pos < end) {
            val c = bytes[pos].toInt() and 0xFF
            pos++
            if (c == '>'.code) {
                if (high >= 0) out.write(high shl 4) // odd count: final digit padded with 0
                return PdfToken.StringLit(out.toByteArray())
            }
            if (isWhitespace(c)) continue
            val d = hexValue(c)
            if (d < 0) throw PdfSyntaxException("Bad hex digit '${c.toChar()}' at ${pos - 1}")
            if (high < 0) {
                high = d
            } else {
                out.write((high shl 4) or d)
                high = -1
            }
        }
        throw PdfSyntaxException("Unterminated hex string")
    }

    private fun name(): PdfToken {
        pos++ // /
        val out = ByteArrayOutputStream()
        while (pos < end) {
            val c = bytes[pos].toInt() and 0xFF
            if (isWhitespace(c) || isDelimiter(c)) break
            if (c == '#'.code && hexValue(peek(1)) >= 0 && hexValue(peek(2)) >= 0) {
                out.write((hexValue(peek(1)) shl 4) or hexValue(peek(2)))
                pos += 3
            } else {
                out.write(c)
                pos++
            }
        }
        // Names are byte sequences; Latin-1 keeps them lossless and ASCII names unchanged.
        return PdfToken.Name(String(out.toByteArray(), Charsets.ISO_8859_1))
    }

    private fun keyword(): PdfToken {
        val startPos = pos
        while (pos < end) {
            val c = bytes[pos].toInt() and 0xFF
            if (isWhitespace(c) || isDelimiter(c)) break
            pos++
        }
        return PdfToken.Keyword(String(bytes, startPos, pos - startPos, Charsets.ISO_8859_1))
    }

    companion object {
        const val CR: Byte = 0x0D
        const val LF: Byte = 0x0A
        private val DIGITS = '0'.code..'9'.code
        private val OCTAL = '0'.code..'7'.code

        fun isWhitespace(c: Int): Boolean =
            c == 0x00 || c == 0x09 || c == 0x0A || c == 0x0C || c == 0x0D || c == 0x20

        fun isDelimiter(c: Int): Boolean = when (c.toChar()) {
            '(', ')', '<', '>', '[', ']', '{', '}', '/', '%' -> true
            else -> false
        }

        fun hexValue(c: Int): Int = when (c) {
            in '0'.code..'9'.code -> c - '0'.code
            in 'a'.code..'f'.code -> c - 'a'.code + 10
            in 'A'.code..'F'.code -> c - 'A'.code + 10
            else -> -1
        }
    }
}
