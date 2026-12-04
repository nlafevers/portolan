package com.portolan.app.domain.pdf

import java.io.Closeable

/**
 * A PDF document read lazily from a [ByteSource] (ISO 32000 section 7.5). Opening reads
 * the cross-reference sections and trailer only; objects are read on demand through
 * [resolve] in windows of the source, never the whole file at once (except when a broken
 * file has to be rebuilt by scanning it in chunks).
 */
class PdfDocument private constructor(private val source: ByteSource) : Closeable {

    private sealed interface XrefEntry
    private data class InFile(val offset: Long) : XrefEntry
    private data class InObjStm(val streamNum: Int, val index: Int) : XrefEntry

    private class ObjStm(val data: ByteArray, val first: Int, val offsets: Map<Int, Int>, val order: List<Int>)

    private val xref = HashMap<Int, XrefEntry>()
    private val objectCache = HashMap<Int, PdfObject>()
    private val objStmCache = HashMap<Int, ObjStm>()

    /** The (merged) trailer dictionary; newer sections take precedence. */
    var trailer: PdfDict = PdfDict(emptyMap())
        private set

    /** True when the cross-reference was reconstructed by scanning a damaged file. */
    var rebuilt: Boolean = false
        private set

    private val pages: List<PdfPage> by lazy { collectPages() }

    val pageCount: Int get() = pages.size

    fun page(index: Int): PdfPage {
        if (index !in pages.indices) throw IndexOutOfBoundsException("page $index of ${pages.size}")
        return pages[index]
    }

    /** Text entries of the `/Info` dictionary, such as `Title`, `Creator` and `Producer`. */
    fun info(): Map<String, String> {
        val dict = resolve(trailer["Info"]) as? PdfDict ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((key, value) in dict.map) {
            val s = resolve(value) as? PdfString ?: continue
            out[key] = s.text()
        }
        return out
    }

    /** Follows references (chains included); unknown objects resolve to [PdfNull]. */
    fun resolve(obj: PdfObject?): PdfObject {
        var current: PdfObject = obj ?: return PdfNull
        var depth = 0
        while (current is PdfRef) {
            if (++depth > 32) throw PdfException("reference chain too long at $current")
            current = getObject(current.num)
        }
        return current
    }

    /** The decoded data of [stream]. */
    fun streamData(stream: PdfStream): ByteArray = Filters.decode(filterDict(stream.dict), rawStreamData(stream))

    override fun close() = source.close()

    // ---- objects -------------------------------------------------------------------

    private fun getObject(num: Int): PdfObject {
        objectCache[num]?.let { return it }
        val obj = when (val entry = xref[num]) {
            null -> PdfNull
            is InFile -> readObjectAt(entry.offset)
            is InObjStm -> readFromObjStm(entry.streamNum, num, entry.index)
        }
        objectCache[num] = obj
        return obj
    }

    private fun readFromObjStm(streamNum: Int, num: Int, index: Int): PdfObject {
        val stm = objStm(streamNum) ?: return PdfNull
        val rel = stm.offsets[num]
            ?: stm.order.getOrNull(index)?.let { stm.offsets[it] }
            ?: return PdfNull
        val start = stm.first + rel
        if (start !in 0 until stm.data.size) return PdfNull
        return PdfObjectParser.parse(stm.data, start).first
    }

    private fun objStm(streamNum: Int): ObjStm? {
        objStmCache[streamNum]?.let { return it }
        val entry = xref[streamNum] as? InFile ?: return null
        val stream = readObjectAt(entry.offset) as? PdfStream ?: return null
        val stm = decodeObjStm(stream)
        objStmCache[streamNum] = stm
        return stm
    }

    private fun decodeObjStm(stream: PdfStream): ObjStm {
        val n = resolve(stream.dict["N"]).asNumber()?.toInt() ?: throw PdfException("object stream without /N")
        val first = resolve(stream.dict["First"]).asNumber()?.toInt()
            ?: throw PdfException("object stream without /First")
        val data = streamData(stream)
        val lexer = PdfLexer(data, 0, minOf(first, data.size))
        val offsets = LinkedHashMap<Int, Int>()
        val order = ArrayList<Int>(n)
        repeat(n) {
            val num = lexer.next() as? PdfToken.Integer ?: return@repeat
            val off = lexer.next() as? PdfToken.Integer ?: return@repeat
            offsets.putIfAbsent(num.value.toInt(), off.value.toInt())
            order += num.value.toInt()
        }
        return ObjStm(data, first, offsets, order)
    }

    /** Parses the indirect object starting at file [offset], growing the read window as needed. */
    private fun readObjectAt(offset: Long): PdfObject = withWindow(offset, 4096) { bytes, complete ->
        val (obj, end) = PdfObjectParser.parse(bytes, 0, baseOffset = offset)
        // An object ending exactly at the window edge may have been cut short.
        if (end >= bytes.size && !complete && obj !is PdfStream) throw NeedMore()
        obj
    }

    private class NeedMore : RuntimeException()

    /**
     * Runs [block] on a window read at [offset], doubling the window while [block] fails
     * with a syntax error (or [NeedMore]) and the window has not yet reached the end of file.
     */
    private fun <T> withWindow(offset: Long, initial: Int, block: (ByteArray, Boolean) -> T): T {
        if (offset < 0 || offset >= source.size) throw PdfException("offset $offset outside file")
        var size = initial
        while (true) {
            val bytes = source.read(offset, size)
            val complete = offset + bytes.size >= source.size
            try {
                return block(bytes, complete)
            } catch (e: PdfSyntaxException) {
                if (complete) throw PdfException("syntax error at $offset: ${e.message}")
            } catch (_: NeedMore) {
                if (complete) throw PdfException("truncated data at $offset")
            }
            if (size >= MAX_WINDOW) throw PdfException("object at $offset too large")
            size *= 2
        }
    }

    private fun filterDict(dict: PdfDict): PdfDict {
        val filter = dict["Filter"]
        val parms = dict["DecodeParms"] ?: dict["DP"]
        val map = LinkedHashMap<String, PdfObject>()
        resolveShallow(filter)?.let { map["Filter"] = it }
        resolveShallow(parms)?.let { map["DecodeParms"] = it }
        return PdfDict(map)
    }

    /** Resolves [obj] and, for an array, its items. */
    private fun resolveShallow(obj: PdfObject?): PdfObject? {
        if (obj == null) return null
        return when (val r = resolve(obj)) {
            PdfNull -> null
            is PdfArray -> PdfArray(r.items.map { resolve(it) })
            else -> r
        }
    }

    private fun rawStreamData(stream: PdfStream): ByteArray {
        var length = stream.length
        if (length < 0) length = resolve(stream.dict["Length"]).asNumber()?.toLong() ?: -1L
        val available = source.size - stream.dataOffset
        if (length < 0 || length > available) length = findEndstream(stream.dataOffset) - stream.dataOffset
        if (length > Int.MAX_VALUE) throw PdfException("stream too large")
        return source.read(stream.dataOffset, length.toInt())
    }

    /** Offset of the next `endstream` after [from] (trailing EOL excluded), or end of file. */
    private fun findEndstream(from: Long): Long {
        val needle = "endstream".toByteArray(Charsets.ISO_8859_1)
        var pos = from
        val chunk = 64 * 1024
        while (pos < source.size) {
            val bytes = source.read(pos, chunk + needle.size)
            val i = indexOf(bytes, needle, 0)
            if (i >= 0) {
                var end = i
                if (end > 0 && bytes[end - 1] == PdfLexer.LF) end--
                if (end > 0 && bytes[end - 1] == PdfLexer.CR) end--
                return pos + end
            }
            if (bytes.size < chunk + needle.size) break
            pos += chunk
        }
        return source.size
    }

    // ---- cross-reference -------------------------------------------------------------

    private fun load() {
        val loaded = try {
            val start = findStartxref()
            if (start != null) {
                readXrefChain(start)
                validate()
            } else {
                false
            }
        } catch (e: UnsupportedPdfException) {
            throw e
        } catch (_: RuntimeException) {
            false
        }
        if (!loaded) {
            xref.clear()
            objectCache.clear()
            objStmCache.clear()
            trailer = PdfDict(emptyMap())
            rebuilt = true
            rebuild()
            if (!validate()) throw PdfException("no document catalog found")
        }
    }

    /** Checks the encryption flag and that the catalog and page tree root resolve. */
    private fun validate(): Boolean {
        if (trailer["Encrypt"] != null) throw UnsupportedPdfException("encrypted PDF")
        val root = resolve(trailer["Root"]) as? PdfDict ?: return false
        return resolve(root["Pages"]) is PdfDict
    }

    private fun findStartxref(): Long? {
        val tailStart = maxOf(0L, source.size - 1024)
        val tail = source.read(tailStart, 1024)
        val i = lastIndexOf(tail, "startxref".toByteArray(Charsets.ISO_8859_1))
        if (i < 0) return null
        val token = PdfLexer(tail, i + "startxref".length).next() as? PdfToken.Integer ?: return null
        return token.value
    }

    private fun readXrefChain(start: Long) {
        val visited = HashSet<Long>()
        val pending = ArrayDeque<Long>()
        pending.add(start)
        val merged = LinkedHashMap<String, PdfObject>()
        while (pending.isNotEmpty()) {
            val offset = pending.removeFirst()
            if (!visited.add(offset)) continue
            val dict = readXrefSection(offset)
            // Newer trailers come first; older ones only fill gaps.
            for ((k, v) in dict.map) if (k !in STREAM_KEYS) merged.putIfAbsent(k, v)
            // In hybrid files the /XRefStm entries come before those of /Prev.
            val next = ArrayList<Long>()
            dict["XRefStm"]?.asNumber()?.toLong()?.let { next += it }
            dict["Prev"]?.asNumber()?.toLong()?.let { next += it }
            for (n in next.asReversed()) pending.addFirst(n)
        }
        merged.remove("Prev")
        merged.remove("XRefStm")
        trailer = PdfDict(merged)
    }

    /** Reads one classic table or xref stream at [offset] and returns its trailer dictionary. */
    private fun readXrefSection(offset: Long): PdfDict = withWindow(offset, 16 * 1024) { bytes, complete ->
        val lexer = PdfLexer(bytes)
        val mark = lexer.pos
        val first = lexer.next()
        if (first is PdfToken.Keyword && first.value == "xref") {
            readClassicXref(lexer, bytes, offset, complete)
        } else {
            lexer.pos = mark
            val obj = readObjectAt(offset)
            val stream = obj as? PdfStream ?: throw PdfException("no xref section at $offset")
            if (stream.dict.name("Type") != "XRef") throw PdfException("not an xref stream at $offset")
            readXrefStream(stream)
            stream.dict
        }
    }

    private fun readClassicXref(lexer: PdfLexer, bytes: ByteArray, base: Long, complete: Boolean): PdfDict {
        val entries = ArrayList<Pair<Int, Long>>()
        while (true) {
            when (val t = lexer.next()) {
                is PdfToken.Keyword -> {
                    if (t.value != "trailer") throw PdfSyntaxException("unexpected '${t.value}' in xref")
                    val (dict, end) = PdfObjectParser.parse(bytes, lexer.pos, base)
                    if (dict !is PdfDict) throw PdfSyntaxException("bad trailer")
                    if (end >= bytes.size && !complete) throw NeedMore()
                    for ((num, off) in entries) xref.putIfAbsent(num, InFile(off))
                    return dict
                }
                is PdfToken.Integer -> {
                    val startNum = t.value.toInt()
                    val count = (lexer.next() as? PdfToken.Integer)?.value?.toInt()
                        ?: throw PdfSyntaxException("bad xref subsection")
                    for (i in 0 until count) {
                        val off = lexer.next() as? PdfToken.Integer ?: throw PdfSyntaxException("bad xref entry")
                        lexer.next() as? PdfToken.Integer ?: throw PdfSyntaxException("bad xref entry")
                        val kind = lexer.next() as? PdfToken.Keyword ?: throw PdfSyntaxException("bad xref entry")
                        when (kind.value) {
                            "n" -> if (off.value > 0) entries += (startNum + i) to off.value
                            "f" -> Unit
                            else -> throw PdfSyntaxException("bad xref entry type ${kind.value}")
                        }
                    }
                }
                PdfToken.Eof -> throw NeedMore()
                else -> throw PdfSyntaxException("unexpected $t in xref")
            }
        }
    }

    private fun readXrefStream(stream: PdfStream) {
        val dict = stream.dict
        val w = dict.numbers("W")?.map { it.toInt() } ?: throw PdfException("xref stream without /W")
        if (w.size < 3 || w.any { it < 0 || it > 8 }) throw PdfException("bad /W ${w}")
        val size = resolve(dict["Size"]).asNumber()?.toInt() ?: throw PdfException("xref stream without /Size")
        val index = dict.numbers("Index")?.map { it.toInt() } ?: listOf(0, size)
        val data = streamData(stream)
        val rowSize = w[0] + w[1] + w[2]
        var pos = 0
        for (s in 0 until index.size / 2) {
            val startNum = index[2 * s]
            val count = index[2 * s + 1]
            for (i in 0 until count) {
                if (pos + rowSize > data.size) return
                val type = if (w[0] == 0) 1L else field(data, pos, w[0])
                val f2 = field(data, pos + w[0], w[1])
                val f3 = field(data, pos + w[0] + w[1], w[2])
                pos += rowSize
                val num = startNum + i
                when (type) {
                    1L -> if (f2 > 0) xref.putIfAbsent(num, InFile(f2))
                    2L -> xref.putIfAbsent(num, InObjStm(f2.toInt(), f3.toInt()))
                    else -> Unit // free or unknown
                }
            }
        }
    }

    private fun field(data: ByteArray, pos: Int, width: Int): Long {
        var v = 0L
        for (i in 0 until width) v = (v shl 8) or (data[pos + i].toLong() and 0xFF)
        return v
    }

    // ---- rebuild ---------------------------------------------------------------------

    /** Reconstructs the cross-reference by scanning the whole file for `n g obj` and `trailer`. */
    private fun rebuild() {
        val objects = LinkedHashMap<Int, Long>()
        val trailers = ArrayList<Long>()
        val chunk = 256 * 1024
        val overlap = 64
        var pos = 0L
        while (pos < source.size) {
            val bytes = source.read(pos, chunk + overlap)
            val limit = if (pos + bytes.size >= source.size) bytes.size else minOf(chunk, bytes.size)
            scanChunk(bytes, limit, pos, objects, trailers)
            if (bytes.size <= chunk) break
            pos += chunk
        }
        for ((num, off) in objects) xref[num] = InFile(off) // later definitions already won

        val merged = LinkedHashMap<String, PdfObject>()
        // Newest trailers first.
        for (off in trailers.asReversed()) {
            val dict = try {
                withWindow(off, 4096) { bytes, _ ->
                    PdfObjectParser.parse(bytes, "trailer".length, off).first
                }
            } catch (_: PdfException) {
                null
            }
            if (dict is PdfDict) for ((k, v) in dict.map) merged.putIfAbsent(k, v)
        }

        // Index object streams and pick up xref-stream trailers and the catalog.
        var catalog: PdfRef? = null
        for ((num, off) in objects) {
            val obj = try {
                readObjectAt(off)
            } catch (_: PdfException) {
                continue
            }
            val dict = when (obj) {
                is PdfStream -> obj.dict
                is PdfDict -> obj
                else -> continue
            }
            when (dict.name("Type")) {
                "ObjStm" -> if (obj is PdfStream) {
                    try {
                        val stm = decodeObjStm(obj)
                        objStmCache[num] = stm
                        for ((i, inner) in stm.order.withIndex()) xref.putIfAbsent(inner, InObjStm(num, i))
                    } catch (_: RuntimeException) {
                        // A damaged object stream is skipped.
                    }
                }
                "XRef" -> for (key in TRAILER_KEYS) dict[key]?.let { merged.putIfAbsent(key, it) }
                "Catalog" -> catalog = PdfRef(num, 0)
            }
        }
        if (merged["Root"] == null) {
            catalog = catalog ?: findCatalogInObjStms()
            catalog?.let { merged["Root"] = it }
        }
        trailer = PdfDict(merged)
    }

    private fun findCatalogInObjStms(): PdfRef? {
        for ((num, entry) in xref) {
            if (entry !is InObjStm) continue
            val dict = getObject(num) as? PdfDict ?: continue
            if (dict.name("Type") == "Catalog") return PdfRef(num, 0)
        }
        return null
    }

    private fun scanChunk(
        bytes: ByteArray,
        limit: Int,
        base: Long,
        objects: MutableMap<Int, Long>,
        trailers: MutableList<Long>,
    ) {
        var i = 0
        while (i < limit) {
            val b = bytes[i]
            if (b == 'o'.code.toByte() && matches(bytes, i, OBJ) && !isRegular(bytes, i + 3)) {
                parseObjHeader(bytes, i)?.let { (num, start) -> objects[num] = base + start }
            } else if (b == 't'.code.toByte() && matches(bytes, i, TRAILER) && !isRegular(bytes, i + TRAILER.size) &&
                (i == 0 || !isRegular(bytes, i - 1))
            ) {
                trailers += base + i
            }
            i++
        }
    }

    /** Given `obj` at [objPos], walks back over `num gen` and returns (num, start offset). */
    private fun parseObjHeader(bytes: ByteArray, objPos: Int): Pair<Int, Int>? {
        var p = objPos - 1
        if (p < 0 || !isWs(bytes[p])) return null
        while (p >= 0 && isWs(bytes[p])) p--
        val genEnd = p
        while (p >= 0 && isDigit(bytes[p])) p--
        if (p == genEnd) return null
        if (p < 0 || !isWs(bytes[p])) return null
        while (p >= 0 && isWs(bytes[p])) p--
        val numEnd = p
        while (p >= 0 && isDigit(bytes[p])) p--
        if (p == numEnd || numEnd - p > 10) return null
        if (p >= 0 && isRegular(bytes, p)) return null
        val num = String(bytes, p + 1, numEnd - p, Charsets.ISO_8859_1).toLongOrNull() ?: return null
        if (num > Int.MAX_VALUE) return null
        return num.toInt() to (p + 1)
    }

    // ---- page tree -------------------------------------------------------------------

    private fun collectPages(): List<PdfPage> {
        val root = resolve(trailer["Root"]) as? PdfDict ?: throw PdfException("no document catalog")
        val out = ArrayList<PdfPage>()
        val visited = HashSet<PdfRef>()
        walk(root["Pages"], Inherited(null, null, null), visited, out, 0)
        return out
    }

    private class Inherited(val mediaBox: DoubleArray?, val cropBox: DoubleArray?, val rotate: Int?)

    private fun walk(node: PdfObject?, inherited: Inherited, visited: MutableSet<PdfRef>, out: MutableList<PdfPage>, depth: Int) {
        if (depth > 64) throw PdfException("page tree too deep")
        if (node is PdfRef && !visited.add(node)) return
        val dict = resolve(node) as? PdfDict ?: return
        val here = Inherited(
            box(dict["MediaBox"]) ?: inherited.mediaBox,
            box(dict["CropBox"]) ?: inherited.cropBox,
            resolve(dict["Rotate"]).asNumber()?.toInt() ?: inherited.rotate,
        )
        val kids = resolve(dict["Kids"]) as? PdfArray
        val type = dict.name("Type")
        if (type == "Pages" || (type != "Page" && kids != null)) {
            for (kid in kids?.items.orEmpty()) walk(kid, here, visited, out, depth + 1)
        } else {
            val media = here.mediaBox ?: doubleArrayOf(0.0, 0.0, 612.0, 792.0)
            out += PdfPage(dict, media, here.cropBox ?: media.copyOf(), normaliseRotate(here.rotate ?: 0))
        }
    }

    private fun box(obj: PdfObject?): DoubleArray? {
        val array = resolve(obj) as? PdfArray ?: return null
        if (array.items.size < 4) return null
        val v = DoubleArray(4) { resolve(array.items[it]).asNumber() ?: return null }
        return doubleArrayOf(minOf(v[0], v[2]), minOf(v[1], v[3]), maxOf(v[0], v[2]), maxOf(v[1], v[3]))
    }

    companion object {
        private const val MAX_WINDOW = 64 * 1024 * 1024
        private val OBJ = "obj".toByteArray(Charsets.ISO_8859_1)
        private val TRAILER = "trailer".toByteArray(Charsets.ISO_8859_1)
        private val STREAM_KEYS = setOf("Type", "W", "Index", "Length", "Filter", "DecodeParms")
        private val TRAILER_KEYS = listOf("Root", "Info", "Encrypt", "ID")

        /** Opens [source]; throws [PdfException] if unreadable, [UnsupportedPdfException] if encrypted. */
        fun open(source: ByteSource): PdfDocument {
            val doc = PdfDocument(source)
            doc.load()
            return doc
        }

        internal fun normaliseRotate(r: Int): Int {
            val m = ((r % 360) + 360) % 360
            return ((m + 45) / 90 % 4) * 90
        }

        private fun isWs(b: Byte) = PdfLexer.isWhitespace(b.toInt() and 0xFF)
        private fun isDigit(b: Byte) = b in '0'.code.toByte()..'9'.code.toByte()

        /** True if [i] is inside [bytes] and holds a regular (non-whitespace, non-delimiter) character. */
        private fun isRegular(bytes: ByteArray, i: Int): Boolean {
            if (i < 0 || i >= bytes.size) return false
            val c = bytes[i].toInt() and 0xFF
            return !PdfLexer.isWhitespace(c) && !PdfLexer.isDelimiter(c)
        }

        private fun matches(bytes: ByteArray, at: Int, needle: ByteArray): Boolean {
            if (at + needle.size > bytes.size) return false
            for (k in needle.indices) if (bytes[at + k] != needle[k]) return false
            return true
        }

        private fun indexOf(bytes: ByteArray, needle: ByteArray, from: Int): Int {
            for (i in from..bytes.size - needle.size) if (matches(bytes, i, needle)) return i
            return -1
        }

        private fun lastIndexOf(bytes: ByteArray, needle: ByteArray): Int {
            for (i in bytes.size - needle.size downTo 0) if (matches(bytes, i, needle)) return i
            return -1
        }
    }
}
