package com.portolan.app.domain.pdf

/** PDF object model (ISO 32000 section 7.3). */
sealed interface PdfObject

data object PdfNull : PdfObject

data class PdfBool(val value: Boolean) : PdfObject

data class PdfInt(val value: Long) : PdfObject

data class PdfReal(val value: Double) : PdfObject

/** A string object holding raw bytes; use [text] for a decoded text string. */
class PdfString(val bytes: ByteArray) : PdfObject {
    /** Decodes as a PDF text string: UTF-16BE or UTF-8 with BOM, else PDFDocEncoding. */
    fun text(): String {
        val b = bytes
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) {
            return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        }
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) {
            return String(b, 3, b.size - 3, Charsets.UTF_8)
        }
        val sb = StringBuilder(b.size)
        for (byte in b) sb.append(pdfDocChar(byte.toInt() and 0xFF))
        return sb.toString()
    }

    override fun equals(other: Any?): Boolean = other is PdfString && other.bytes.contentEquals(bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    override fun toString(): String = "PdfString(${text()})"

    private companion object {
        // PDFDocEncoding differs from Latin-1 only at 0x18..0x1F and 0x80..0xA0, 0xAD.
        val LOW = charArrayOf(
            '˘', 'ˇ', 'ˆ', '˙', '˝', '˛', '˚', '˜',
        )
        val HIGH = charArrayOf(
            '•', '†', '‡', '…', '—', '–', 'ƒ', '⁄',
            '‹', '›', '−', '‰', '„', '“', '”', '‘',
            '’', '‚', '™', 'ﬁ', 'ﬂ', 'Ł', 'Œ', 'Š',
            'Ÿ', 'Ž', 'ı', 'ł', 'œ', 'š', 'ž', '�',
            '€',
        )

        fun pdfDocChar(c: Int): Char = when (c) {
            in 0x18..0x1F -> LOW[c - 0x18]
            in 0x80..0xA0 -> HIGH[c - 0x80]
            0xAD -> '�'
            else -> c.toChar()
        }
    }
}

/** A name object; [value] has `#xx` escapes already decoded and excludes the leading `/`. */
data class PdfName(val value: String) : PdfObject

data class PdfArray(val items: List<PdfObject>) : PdfObject

data class PdfDict(val map: Map<String, PdfObject>) : PdfObject {
    operator fun get(name: String): PdfObject? = map[name]

    /** The value of [key] when it is a name, else null. */
    fun name(key: String): String? = (map[key] as? PdfName)?.value

    /** The value of [key] when it is an array of numbers, else null. */
    fun numbers(key: String): DoubleArray? {
        val array = map[key] as? PdfArray ?: return null
        val out = DoubleArray(array.items.size)
        for ((i, item) in array.items.withIndex()) out[i] = item.asNumber() ?: return null
        return out
    }
}

data class PdfRef(val num: Int, val gen: Int) : PdfObject

/**
 * A stream object. [dataOffset] is where the data starts (just after the EOL following
 * `stream`). [length] is the direct `/Length` value, or -1 when `/Length` is an indirect
 * reference still to be resolved (see `dict["Length"]`).
 */
data class PdfStream(val dict: PdfDict, val dataOffset: Long, val length: Long) : PdfObject

fun PdfObject.asNumber(): Double? = when (this) {
    is PdfInt -> value.toDouble()
    is PdfReal -> value
    else -> null
}
