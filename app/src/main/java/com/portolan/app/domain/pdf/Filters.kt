package com.portolan.app.domain.pdf

import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** Stream filters (ISO 32000 section 7.4). Only `FlateDecode` is supported. */
object Filters {

    /**
     * Decodes [raw] stream data according to the `/Filter` and `/DecodeParms` of [dict].
     * Those entries must already be resolved (no references). With no filter the raw
     * bytes are returned; an unsupported filter throws [UnsupportedPdfException].
     */
    fun decode(dict: PdfDict, raw: ByteArray): ByteArray {
        val filters: List<PdfObject> = when (val f = dict["Filter"]) {
            null -> return raw
            is PdfName -> listOf(f)
            is PdfArray -> f.items
            else -> throw PdfException("Bad /Filter $f")
        }
        val params: List<PdfObject?> = when (val p = dict["DecodeParms"] ?: dict["DP"]) {
            is PdfDict -> listOf(p)
            is PdfArray -> p.items
            else -> emptyList()
        }
        var data = raw
        for ((i, filter) in filters.withIndex()) {
            val name = (filter as? PdfName)?.value ?: throw PdfException("Bad filter $filter")
            val parms = params.getOrNull(i) as? PdfDict
            data = when (name) {
                "FlateDecode", "Fl" -> predict(inflate(data), parms)
                else -> throw UnsupportedPdfException("unsupported filter $name")
            }
        }
        return data
    }

    private fun inflate(data: ByteArray): ByteArray {
        val zlib = runInflater(data, nowrap = false)
        if (zlib != null) return zlib
        // Some producers write raw deflate data without the zlib header.
        return runInflater(data, nowrap = true) ?: throw PdfException("corrupt FlateDecode data")
    }

    /** Inflates as much as possible; null if nothing could be decoded at all. */
    private fun runInflater(data: ByteArray, nowrap: Boolean): ByteArray? {
        val inflater = Inflater(nowrap)
        try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream(maxOf(64, data.size * 3))
            val buffer = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val n = try {
                    inflater.inflate(buffer)
                } catch (_: DataFormatException) {
                    // Keep what decoded cleanly, as other readers do with damaged streams.
                    return if (out.size() > 0) out.toByteArray() else null
                }
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buffer, 0, n)
            }
            return if (out.size() > 0 || inflater.finished()) out.toByteArray() else null
        } finally {
            inflater.end()
        }
    }

    private fun predict(data: ByteArray, parms: PdfDict?): ByteArray {
        if (parms == null) return data
        val predictor = parms["Predictor"]?.asNumber()?.toInt() ?: 1
        if (predictor <= 1) return data
        if (predictor == 2) throw UnsupportedPdfException("TIFF predictor 2")
        if (predictor !in 10..15) throw UnsupportedPdfException("predictor $predictor")
        val colors = parms["Colors"]?.asNumber()?.toInt() ?: 1
        val bits = parms["BitsPerComponent"]?.asNumber()?.toInt() ?: 8
        val columns = parms["Columns"]?.asNumber()?.toInt() ?: 1
        if (colors < 1 || bits < 1 || columns < 1) throw PdfException("bad predictor parameters")
        val bpp = maxOf(1, (colors * bits + 7) / 8)
        val rowLength = (colors * bits * columns + 7) / 8
        val out = ByteArrayOutputStream(data.size)
        var prev = ByteArray(rowLength)
        var pos = 0
        while (pos < data.size) {
            val type = data[pos].toInt() and 0xFF
            pos++
            val row = ByteArray(rowLength)
            val n = minOf(rowLength, data.size - pos)
            System.arraycopy(data, pos, row, 0, n)
            pos += n
            for (i in 0 until rowLength) {
                val raw = row[i].toInt() and 0xFF
                val left = if (i >= bpp) row[i - bpp].toInt() and 0xFF else 0
                val up = prev[i].toInt() and 0xFF
                val upLeft = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
                val value = when (type) {
                    0 -> raw
                    1 -> raw + left
                    2 -> raw + up
                    3 -> raw + ((left + up) ushr 1)
                    4 -> raw + paeth(left, up, upLeft)
                    else -> throw PdfException("bad PNG filter type $type")
                }
                row[i] = value.toByte()
            }
            out.write(row, 0, n)
            prev = row
        }
        return out.toByteArray()
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a)
        val pb = kotlin.math.abs(p - b)
        val pc = kotlin.math.abs(p - c)
        return when {
            pa <= pb && pa <= pc -> a
            pb <= pc -> b
            else -> c
        }
    }
}
