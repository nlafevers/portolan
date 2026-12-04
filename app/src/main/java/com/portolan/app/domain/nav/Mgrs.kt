package com.portolan.app.domain.nav

import kotlin.math.floor

/**
 * Military Grid Reference System letters on top of a UTM position (WGS 84, "AA" lettering scheme).
 *
 * Zone numbers follow the plain 6° rule; the Norway (32V) and Svalbard (31X–37X) exceptions are not applied.
 */
object Mgrs {
    /** The 24 letters MGRS uses: A–Z without I and O. */
    private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ"

    /** The 20 row letters (A–V without I and O). */
    private const val ROW_LETTERS = "ABCDEFGHJKLMNPQRSTUV"

    /** Latitude band letters for 8° bands from 80° S; X covers 72°–84° N. */
    private const val BANDS = "CDEFGHJKLMNPQRSTUVWX"

    /** The latitude band letter for [lat] (−80..84), or `null` outside the UTM area. */
    fun band(lat: Double): Char? {
        if (lat < -80.0 || lat > 84.0) return null
        val index = floor((lat + 80.0) / 8.0).toInt().coerceIn(0, BANDS.length - 1)
        return BANDS[index]
    }

    /** The two-letter 100 km square identifier for a UTM [easting]/[northing] (metres) in [zone]. */
    fun squareId(zone: Int, easting: Double, northing: Double): String {
        val set = (zone - 1) % 3 // column sets 1–3 repeat every three zones: A–H, J–R, S–Z
        val column = floor(easting / 100_000.0).toInt().coerceIn(1, 8)
        val columnLetter = LETTERS[set * 8 + column - 1]
        val rowOffset = if (zone % 2 == 0) 5 else 0 // even zones start at F
        val row = Math.floorMod(floor(northing / 100_000.0).toInt() + rowOffset, ROW_LETTERS.length)
        return "$columnLetter${ROW_LETTERS[row]}"
    }

    /** Formats a full 1 m MGRS reference such as `19T CK 20000 10000`; digits are truncated, as MGRS requires. */
    fun format(zone: Int, band: Char, easting: Double, northing: Double): String {
        val e = Math.floorMod(floor(easting).toLong(), 100_000L)
        val n = Math.floorMod(floor(northing).toLong(), 100_000L)
        return "%d%c %s %05d %05d".format(java.util.Locale.ROOT, zone, band, squareId(zone, easting, northing), e, n)
    }
}
