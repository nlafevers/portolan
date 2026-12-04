package com.portolan.app.domain.gpx

import com.portolan.app.domain.geo.LatLon
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One recorded fix to write as a GPX `trkpt`. */
data class GpxPoint(val lat: Double, val lon: Double, val ele: Double?, val timeMs: Long)

/**
 * What [Gpx.read] found: one line per `trkseg` (and per `rte`), in file order, and the
 * waypoints with their names (empty when a `wpt` has no `name`).
 */
data class GpxData(
    val tracks: List<List<LatLon>>,
    val waypoints: List<Pair<String, LatLon>>,
)

/**
 * GPX 1.1 writer and a small reader.
 *
 * The reader is a hand-written tag scanner rather than an XML library, so it runs the same on
 * Android and in JVM unit tests. It never resolves DTDs or external entities: a `<!DOCTYPE>`
 * (with any internal subset) is skipped, and only the five predefined entities and numeric
 * character references are decoded. GPX files come from outside the app, so this is on purpose.
 */
object Gpx {

    private const val NS = "http://www.topografix.com/GPX/1/1"

    /** Writes [points] as one `trk` with one `trkseg`, named [name]. */
    fun write(name: String, points: List<GpxPoint>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"Portolan\" xmlns=\"").append(NS).append("\"")
        sb.append(" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"")
        sb.append(" xsi:schemaLocation=\"").append(NS).append(" ").append(NS).append("/gpx.xsd\">\n")
        points.firstOrNull()?.let {
            sb.append("  <metadata>\n")
            sb.append("    <name>").append(escape(name)).append("</name>\n")
            sb.append("    <time>").append(isoTime(it.timeMs)).append("</time>\n")
            sb.append("  </metadata>\n")
        }
        sb.append("  <trk>\n")
        sb.append("    <name>").append(escape(name)).append("</name>\n")
        sb.append("    <trkseg>\n")
        for (p in points) {
            sb.append("      <trkpt lat=\"").append(coord(p.lat))
                .append("\" lon=\"").append(coord(p.lon)).append("\">")
            p.ele?.let { sb.append("<ele>").append(String.format(Locale.ROOT, "%.1f", it)).append("</ele>") }
            sb.append("<time>").append(isoTime(p.timeMs)).append("</time>")
            sb.append("</trkpt>\n")
        }
        sb.append("    </trkseg>\n")
        sb.append("  </trk>\n")
        sb.append("</gpx>\n")
        return sb.toString()
    }

    /** Reads the track segments, routes and waypoints of a GPX 1.0 or 1.1 document. */
    fun read(text: String): GpxData {
        val tracks = ArrayList<List<LatLon>>()
        val waypoints = ArrayList<Pair<String, LatLon>>()
        val stack = ArrayList<String>()
        var line: ArrayList<LatLon>? = null
        var wpt: LatLon? = null
        var wptName: String? = null
        var nameText: StringBuilder? = null

        fun closeLine() {
            line?.let { if (it.isNotEmpty()) tracks.add(it) }
            line = null
        }

        scan(text, object : Handler {
            override fun start(name: String, attrs: Map<String, String>) {
                when (name) {
                    "trkseg", "rte" -> { closeLine(); line = ArrayList() }
                    "trkpt", "rtept" -> {
                        val ll = latLon(attrs)
                        // Tolerate points outside a trkseg by starting a line for them.
                        if (ll != null) (line ?: ArrayList<LatLon>().also { line = it }).add(ll)
                    }
                    "wpt" -> { wpt = latLon(attrs); wptName = null }
                    "name" -> if (stack.lastOrNull() == "wpt") nameText = StringBuilder()
                }
                push(name)
            }

            private fun push(name: String) { stack.add(name) }

            override fun end(name: String) {
                // Pop back to the matching open element; ignore stray end tags.
                val i = stack.lastIndexOf(name)
                if (i < 0) return
                while (stack.size > i) stack.removeAt(stack.size - 1)
                when (name) {
                    "trkseg", "rte", "trk" -> closeLine()
                    "wpt" -> {
                        wpt?.let { waypoints.add((wptName ?: "") to it) }
                        wpt = null
                        wptName = null
                    }
                    "name" -> nameText?.let { wptName = it.toString().trim(); nameText = null }
                }
            }

            override fun text(value: String) {
                nameText?.append(value)
            }
        })
        closeLine()
        return GpxData(tracks, waypoints)
    }

    // ---- writing helpers ----

    private fun coord(v: Double) = String.format(Locale.ROOT, "%.7f", v)

    private fun isoTime(ms: Long): String = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(ms))

    private fun escape(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> if (c >= ' ' || c == '\t' || c == '\n' || c == '\r') sb.append(c)
            }
        }
        return sb.toString()
    }

    // ---- reading helpers ----

    private fun latLon(attrs: Map<String, String>): LatLon? {
        val lat = attrs["lat"]?.trim()?.toDoubleOrNull() ?: return null
        val lon = attrs["lon"]?.trim()?.toDoubleOrNull() ?: return null
        if (lat.isNaN() || lon.isNaN() || lat < -90 || lat > 90 || lon < -180 || lon > 180) return null
        return LatLon(lat, lon)
    }

    private interface Handler {
        fun start(name: String, attrs: Map<String, String>)
        fun end(name: String)
        fun text(value: String)
    }

    /** Strips a namespace prefix: `gpx:trkpt` → `trkpt`. */
    private fun local(qName: String) = qName.substringAfter(':')

    private fun scan(s: String, h: Handler) {
        var i = 0
        val n = s.length
        while (i < n) {
            val lt = s.indexOf('<', i)
            if (lt < 0) {
                h.text(decode(s.substring(i)))
                return
            }
            if (lt > i) h.text(decode(s.substring(i, lt)))
            i = when {
                s.startsWith("<!--", lt) -> skipPast(s, "-->", lt + 4)
                s.startsWith("<![CDATA[", lt) -> {
                    val e = s.indexOf("]]>", lt + 9)
                    val end = if (e < 0) n else e
                    h.text(s.substring(lt + 9, end))
                    if (e < 0) n else e + 3
                }
                s.startsWith("<!", lt) -> skipDeclaration(s, lt + 2)
                s.startsWith("<?", lt) -> skipPast(s, "?>", lt + 2)
                s.startsWith("</", lt) -> {
                    val gt = s.indexOf('>', lt + 2)
                    val end = if (gt < 0) n else gt
                    h.end(local(s.substring(lt + 2, end).trim()))
                    if (gt < 0) n else gt + 1
                }
                else -> startTag(s, lt + 1, h)
            }
        }
    }

    private fun skipPast(s: String, marker: String, from: Int): Int {
        val e = s.indexOf(marker, from)
        return if (e < 0) s.length else e + marker.length
    }

    /** Skips `<!DOCTYPE ...>` including an internal subset in brackets; nothing in it is used. */
    private fun skipDeclaration(s: String, from: Int): Int {
        var i = from
        var depth = 0
        var quote = 0.toChar()
        while (i < s.length) {
            val c = s[i]
            if (quote != 0.toChar()) {
                if (c == quote) quote = 0.toChar()
            } else when (c) {
                '"', '\'' -> quote = c
                '[' -> depth++
                ']' -> depth--
                '>' -> if (depth <= 0) return i + 1
            }
            i++
        }
        return s.length
    }

    /** Parses a start tag beginning at [from] (just after `<`); returns the index after `>`. */
    private fun startTag(s: String, from: Int, h: Handler): Int {
        val n = s.length
        var i = from
        while (i < n && !s[i].isWhitespace() && s[i] != '>' && s[i] != '/') i++
        val name = local(s.substring(from, i))
        val attrs = HashMap<String, String>()
        var selfClosing = false
        while (i < n) {
            val c = s[i]
            when {
                c.isWhitespace() -> i++
                c == '>' -> { i++; break }
                c == '/' -> { selfClosing = true; i++ }
                else -> {
                    selfClosing = false
                    val ns = i
                    while (i < n && s[i] != '=' && s[i] != '>' && !s[i].isWhitespace() && s[i] != '/') i++
                    val key = local(s.substring(ns, i))
                    while (i < n && s[i].isWhitespace()) i++
                    if (i < n && s[i] == '=') {
                        i++
                        while (i < n && s[i].isWhitespace()) i++
                        if (i < n && (s[i] == '"' || s[i] == '\'')) {
                            val q = s[i]
                            val e = s.indexOf(q, i + 1).let { if (it < 0) n else it }
                            attrs[key] = decode(s.substring(i + 1, e))
                            i = minOf(n, e + 1)
                        } else {
                            val vs = i
                            while (i < n && !s[i].isWhitespace() && s[i] != '>') i++
                            attrs[key] = decode(s.substring(vs, i))
                        }
                    }
                }
            }
        }
        if (name.isNotEmpty()) {
            h.start(name, attrs)
            if (selfClosing) h.end(name)
        }
        return i
    }

    /** Decodes the predefined entities and numeric references; anything else is left as written. */
    private fun decode(s: String): String {
        if (s.indexOf('&') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val semi = if (c == '&') s.indexOf(';', i + 1) else -1
            if (semi < 0 || semi - i > 12) {
                sb.append(c); i++; continue
            }
            val ent = s.substring(i + 1, semi)
            val rep: String? = when {
                ent == "lt" -> "<"
                ent == "gt" -> ">"
                ent == "amp" -> "&"
                ent == "quot" -> "\""
                ent == "apos" -> "'"
                ent.startsWith("#x") || ent.startsWith("#X") ->
                    ent.substring(2).toIntOrNull(16)?.let(::codePoint)
                ent.startsWith("#") -> ent.substring(1).toIntOrNull()?.let(::codePoint)
                else -> null
            }
            if (rep == null) {
                sb.append(c); i++
            } else {
                sb.append(rep); i = semi + 1
            }
        }
        return sb.toString()
    }

    private fun codePoint(cp: Int): String? =
        if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else null
}
