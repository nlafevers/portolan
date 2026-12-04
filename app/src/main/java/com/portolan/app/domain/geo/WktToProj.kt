package com.portolan.app.domain.geo

/**
 * Translates an OGC WKT1 coordinate system (`PROJCS` or `GEOGCS`) into proj-string parts.
 *
 * Supported projections: Transverse Mercator, Mercator (1SP/2SP), Lambert Conformal Conic
 * (1SP/2SP), Albers Conic Equal Area and Polar Stereographic. Anything else throws
 * [UnsupportedProjectionException].
 */
object WktToProj {

    /**
     * The translated parts of a WKT coordinate system.
     *
     * @property name the CS name from the WKT.
     * @property projection projection and unit parameters, e.g. `+proj=tmerc +lat_0=0 ...`.
     * @property datum ellipsoid and datum shift parameters, e.g. `+a=6378137 +rf=298.25 +towgs84=...`.
     * @property datumName the `DATUM` name from the WKT, or "" when absent.
     */
    data class Parts(
        val name: String,
        val projection: String,
        val datum: String,
        val datumName: String,
        val isGeographic: Boolean,
    ) {
        val proj: String get() = "$projection $datum".trim()
    }

    fun translate(wkt: String): Parts {
        val root = try {
            Parser(wkt).parseRoot()
        } catch (e: IllegalArgumentException) {
            throw UnsupportedProjectionException("unparsable WKT: ${e.message}")
        }
        return when (root.keyword) {
            "PROJCS" -> projected(root)
            "GEOGCS" -> geographic(root)
            else -> throw UnsupportedProjectionException(root.keyword)
        }
    }

    private fun geographic(geogcs: Node): Parts {
        val (datum, datumName) = datumParams(geogcs)
        val pm = primeMeridian(geogcs)
        return Parts(
            name = geogcs.text(0) ?: "GEOGCS",
            projection = "+proj=longlat$pm",
            datum = datum,
            datumName = datumName,
            isGeographic = true,
        )
    }

    private fun projected(projcs: Node): Parts {
        val name = projcs.text(0) ?: "PROJCS"
        val geogcs = projcs.child("GEOGCS") ?: throw UnsupportedProjectionException("$name (no GEOGCS)")
        val (datum, datumName) = datumParams(geogcs)
        val projName = projcs.child("PROJECTION")?.text(0)
            ?: throw UnsupportedProjectionException("$name (no PROJECTION)")

        val params = HashMap<String, Double>()
        for (p in projcs.children("PARAMETER")) {
            val key = p.text(0)?.lowercase() ?: continue
            val value = p.number(1) ?: continue
            params[key] = value
        }
        fun param(vararg keys: String, default: Double = 0.0): Double {
            for (k in keys) params[k]?.let { return it }
            return default
        }

        val toMeter = projcs.child("UNIT")?.number(1) ?: 1.0
        // False easting/northing are in the CS's linear unit; proj wants metres.
        val x0 = param("false_easting") * toMeter
        val y0 = param("false_northing") * toMeter

        val sb = StringBuilder()
        when (projName.lowercase()) {
            "transverse_mercator" -> sb.append(
                "+proj=tmerc +lat_0=${param("latitude_of_origin")} +lon_0=${param("central_meridian")}" +
                    " +k=${param("scale_factor", default = 1.0)}",
            )
            "mercator_1sp" -> sb.append(
                "+proj=merc +lon_0=${param("central_meridian")} +k=${param("scale_factor", default = 1.0)}",
            )
            "mercator_2sp" -> sb.append(
                "+proj=merc +lon_0=${param("central_meridian")} +lat_ts=${param("standard_parallel_1")}",
            )
            "lambert_conformal_conic_1sp" -> {
                val lat0 = param("latitude_of_origin")
                sb.append(
                    "+proj=lcc +lat_1=$lat0 +lat_0=$lat0 +lon_0=${param("central_meridian")}" +
                        " +k_0=${param("scale_factor", default = 1.0)}",
                )
            }
            "lambert_conformal_conic_2sp" -> sb.append(
                "+proj=lcc +lat_1=${param("standard_parallel_1")} +lat_2=${param("standard_parallel_2")}" +
                    " +lat_0=${param("latitude_of_origin")} +lon_0=${param("central_meridian")}",
            )
            "albers_conic_equal_area" -> sb.append(
                "+proj=aea +lat_1=${param("standard_parallel_1")} +lat_2=${param("standard_parallel_2")}" +
                    " +lat_0=${param("latitude_of_center", "latitude_of_origin")}" +
                    " +lon_0=${param("longitude_of_center", "central_meridian")}",
            )
            "polar_stereographic" -> {
                val latOrigin = param("latitude_of_origin", default = 90.0)
                val lat0 = if (latOrigin >= 0) 90.0 else -90.0
                sb.append(
                    "+proj=stere +lat_0=$lat0 +lat_ts=$latOrigin +lon_0=${param("central_meridian")}" +
                        " +k=${param("scale_factor", default = 1.0)}",
                )
            }
            else -> throw UnsupportedProjectionException(projName)
        }
        sb.append(" +x_0=$x0 +y_0=$y0")
        sb.append(primeMeridian(geogcs))
        if (toMeter == 1.0) sb.append(" +units=m") else sb.append(" +to_meter=$toMeter")
        return Parts(name, sb.toString(), datum, datumName, isGeographic = false)
    }

    private fun datumParams(geogcs: Node): Pair<String, String> {
        val datumNode = geogcs.child("DATUM")
        val datumName = datumNode?.text(0) ?: ""
        val spheroid = datumNode?.child("SPHEROID")
        val sb = StringBuilder()
        if (spheroid != null) {
            val a = spheroid.number(1) ?: throw UnsupportedProjectionException("SPHEROID without axis")
            val rf = spheroid.number(2) ?: 0.0
            sb.append("+a=$a")
            if (rf == 0.0) sb.append(" +b=$a") else sb.append(" +rf=$rf")
        } else {
            sb.append("+ellps=WGS84")
        }
        val towgs = datumNode?.child("TOWGS84")
        if (towgs != null) {
            val values = towgs.args.mapNotNull { it as? Double }
            if (values.isNotEmpty()) sb.append(" +towgs84=").append(values.joinToString(",") { fmt(it) })
        }
        return sb.toString() to datumName
    }

    private fun primeMeridian(geogcs: Node): String {
        val pm = geogcs.child("PRIMEM")?.number(1) ?: 0.0
        return if (pm == 0.0) "" else " +pm=$pm"
    }

    private fun fmt(v: Double): String =
        if (v == Math.rint(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()

    /** A WKT node: `KEYWORD[arg, arg, ...]`. Args are [String] (quoted or bare), [Double] or [Node]. */
    private class Node(val keyword: String, val args: List<Any>) {
        fun child(keyword: String): Node? = args.firstOrNull { it is Node && it.keyword == keyword } as Node?
        fun children(keyword: String): List<Node> = args.filterIsInstance<Node>().filter { it.keyword == keyword }
        fun text(i: Int): String? = args.getOrNull(i) as? String
        fun number(i: Int): Double? = args.getOrNull(i) as? Double
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun parseRoot(): Node {
            skipWs()
            val value = parseValue()
            require(value is Node) { "expected a keyword" }
            return value
        }

        private fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun parseValue(): Any {
            skipWs()
            require(i < s.length) { "unexpected end" }
            val c = s[i]
            return when {
                c == '"' -> parseString()
                c == '-' || c == '+' || c == '.' || c.isDigit() -> parseNumber()
                c.isLetter() || c == '_' -> parseKeyword()
                else -> throw IllegalArgumentException("unexpected '$c' at $i")
            }
        }

        private fun parseString(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (true) {
                require(i < s.length) { "unterminated string" }
                val c = s[i++]
                if (c == '"') {
                    if (i < s.length && s[i] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        return sb.toString()
                    }
                } else {
                    sb.append(c)
                }
            }
        }

        private fun parseNumber(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDoubleOrNull()
                ?: throw IllegalArgumentException("bad number at $start")
        }

        private fun parseKeyword(): Any {
            val start = i
            while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
            val word = s.substring(start, i)
            skipWs()
            if (i >= s.length || (s[i] != '[' && s[i] != '(')) return word
            val close = if (s[i] == '[') ']' else ')'
            i++
            val args = ArrayList<Any>()
            skipWs()
            if (i < s.length && s[i] == close) {
                i++
                return Node(word.uppercase(), args)
            }
            while (true) {
                args.add(parseValue())
                skipWs()
                require(i < s.length) { "unterminated $word" }
                when (s[i]) {
                    ',' -> i++
                    close -> {
                        i++
                        return Node(word.uppercase(), args)
                    }
                    else -> throw IllegalArgumentException("unexpected '${s[i]}' at $i")
                }
            }
        }
    }
}
