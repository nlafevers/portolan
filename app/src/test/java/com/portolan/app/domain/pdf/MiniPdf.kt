package com.portolan.app.domain.pdf

import java.io.ByteArrayOutputStream

/**
 * Test-only builder for small, uncompressed PDFs with exact byte offsets.
 *
 * Objects are given as PDF source text; [build] writes the header, the objects and the
 * cross-reference as a classic table, an uncompressed `/Type /XRef` stream (`/W [1 4 2]`),
 * or a hybrid file (classic table whose trailer has `/XRefStm` pointing to an xref stream
 * that holds the object-stream entries). Objects passed to [inObjectStream] are put into one
 * uncompressed `/Type /ObjStm` in the STREAM and HYBRID forms (written plainly for TABLE).
 */
class MiniPdf {

    enum class Xref { TABLE, STREAM, HYBRID }

    private sealed interface Body
    private class Plain(val text: String) : Body
    private class Stream(val dictText: String, val data: ByteArray) : Body

    private val objects = sortedMapOf<Int, Body>()
    private val trailer = LinkedHashMap<String, String>()
    private val packed = LinkedHashSet<Int>()

    /** Adds object [num] (generation 0) with PDF source [text], e.g. `<< /Type /Catalog >>`. */
    fun obj(num: Int, text: String): MiniPdf = apply { objects[num] = Plain(text) }

    /** Adds stream object [num] with dictionary [dictText] (no `/Length`; added here) and raw [data]. */
    fun stream(num: Int, dictText: String, data: ByteArray): MiniPdf = apply {
        require(dictText.trim().startsWith("<<") && dictText.trim().endsWith(">>")) { "not a dictionary: $dictText" }
        objects[num] = Stream(dictText.trim(), data)
    }

    /** Sets trailer entry [key] (without the slash) to the PDF source [value], e.g. `1 0 R`. */
    fun trailer(key: String, value: String): MiniPdf = apply { trailer[key] = value }

    /** Puts the given plain objects into an object stream (STREAM and HYBRID forms only). */
    fun inObjectStream(vararg nums: Int): MiniPdf = apply { packed += nums.toList() }

    fun build(xref: Xref = Xref.TABLE): ByteArray {
        val out = ByteArrayOutputStream()
        fun write(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))

        val packedNums = if (xref == Xref.TABLE) emptyList() else packed.toList()
        for (n in packedNums) require(objects[n] is Plain) { "object $n must be a plain object to pack" }
        var next = (objects.keys.maxOrNull() ?: 0) + 1
        val objStmNum = if (packedNums.isEmpty()) null else next++
        val xrefStmNum = if (xref == Xref.TABLE) null else next++
        val size = next

        // type 1 -> offset, type 2 -> (stream, index)
        val inFile = HashMap<Int, Long>()
        val inStm = HashMap<Int, Int>()

        write("%PDF-1.7\n%")
        out.write(byteArrayOf(0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte()))
        write("\n")

        for ((num, body) in objects) {
            if (num in packedNums) continue
            inFile[num] = out.size().toLong()
            when (body) {
                is Plain -> write("$num 0 obj\n${body.text}\nendobj\n")
                is Stream -> writeStream(out, num, body.dictText, body.data)
            }
        }

        if (objStmNum != null) {
            val header = StringBuilder()
            val content = StringBuilder()
            for ((i, num) in packedNums.withIndex()) {
                header.append("$num ${content.length} ")
                content.append((objects.getValue(num) as Plain).text).append('\n')
                inStm[num] = i
            }
            val first = header.length
            val data = (header.toString() + content).toByteArray(Charsets.ISO_8859_1)
            inFile[objStmNum] = out.size().toLong()
            writeStream(out, objStmNum, "<< /Type /ObjStm /N ${packedNums.size} /First $first >>", data)
        }

        val trailerText = trailer.entries.joinToString(" ") { (k, v) -> "/$k $v" }
        when (xref) {
            Xref.TABLE -> {
                val at = out.size()
                writeTable(out, size) { inFile[it] }
                write("trailer\n<< /Size $size $trailerText >>\nstartxref\n$at\n%%EOF\n")
            }
            Xref.STREAM -> {
                val at = out.size().toLong()
                inFile[xrefStmNum!!] = at
                val rows = xrefRows(size, inFile, inStm, objStmNum)
                writeStream(out, xrefStmNum, "<< /Type /XRef /Size $size /W [1 4 2] $trailerText >>", rows)
                write("startxref\n$at\n%%EOF\n")
            }
            Xref.HYBRID -> {
                // The xref stream holds the object stream and the objects inside it.
                val streamAt = out.size().toLong()
                val streamOnly = HashMap<Int, Long>()
                objStmNum?.let { streamOnly[it] = inFile.getValue(it) }
                streamOnly[xrefStmNum!!] = streamAt
                val rows = xrefRows(size, streamOnly, inStm, objStmNum)
                writeStream(out, xrefStmNum, "<< /Type /XRef /Size $size /W [1 4 2] >>", rows)
                // The classic table lists the rest; packed objects, the object stream and the
                // xref stream are free there.
                val tableAt = out.size()
                writeTable(out, size) { num -> if (num == objStmNum) null else inFile[num] }
                write("trailer\n<< /Size $size /XRefStm $streamAt $trailerText >>\nstartxref\n$tableAt\n%%EOF\n")
            }
        }
        return out.toByteArray()
    }

    private fun writeStream(out: ByteArrayOutputStream, num: Int, dictText: String, data: ByteArray) {
        val dict = dictText.removeSuffix(">>").trimEnd() + " /Length ${data.size} >>"
        out.write("$num 0 obj\n$dict\nstream\n".toByteArray(Charsets.ISO_8859_1))
        out.write(data)
        out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
    }

    /** Classic table for objects 0 until [size]; each entry is exactly 20 bytes. */
    private fun writeTable(out: ByteArrayOutputStream, size: Int, offsetOf: (Int) -> Long?) {
        val sb = StringBuilder("xref\n0 $size\n")
        sb.append("0000000000 65535 f\r\n")
        for (num in 1 until size) {
            val off = offsetOf(num)
            if (off == null) sb.append("0000000000 00000 f\r\n") else sb.append("%010d 00000 n\r\n".format(off))
        }
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    /** Rows of 7 bytes (`/W [1 4 2]`) for objects 0 until [size]. */
    private fun xrefRows(size: Int, inFile: Map<Int, Long>, inStm: Map<Int, Int>, objStmNum: Int?): ByteArray {
        val rows = ByteArrayOutputStream()
        fun row(type: Int, f2: Long, f3: Int) {
            rows.write(type)
            for (shift in 24 downTo 0 step 8) rows.write(((f2 shr shift) and 0xFF).toInt())
            rows.write((f3 shr 8) and 0xFF)
            rows.write(f3 and 0xFF)
        }
        for (num in 0 until size) {
            val off = inFile[num]
            val index = inStm[num]
            when {
                off != null -> row(1, off, 0)
                index != null && objStmNum != null -> row(2, objStmNum.toLong(), index)
                else -> row(0, 0, if (num == 0) 65535 else 0)
            }
        }
        return rows.toByteArray()
    }

    companion object {
        /** A catalog (1), a page tree (2) and one 300 × 400 page (3) with [pageExtra] in its dictionary. */
        fun onePage(pageExtra: String = ""): MiniPdf = MiniPdf()
            .obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
            .obj(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
            .obj(3, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 400] $pageExtra >>")
            .trailer("Root", "1 0 R")
    }
}
