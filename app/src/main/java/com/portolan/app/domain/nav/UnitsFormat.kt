package com.portolan.app.domain.nav

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The units a value is shown in. [IMPERIAL] and [METRIC] are the Land profile's two choices;
 * [NAUTICAL] is the Marine profile.
 */
enum class UnitSystem { IMPERIAL, METRIC, NAUTICAL }

/** Formats distances (metres), speeds (metres per second) and bearings (degrees) for display. */
object UnitsFormat {
    const val METERS_PER_MILE = 1609.344
    const val METERS_PER_FOOT = 0.3048
    const val METERS_PER_NM = 1852.0
    const val METERS_PER_KM = 1000.0

    /**
     * Imperial: feet below 0.1 mi, else miles with two decimals. Metric: metres below 1 km, else
     * kilometres with two decimals. Nautical: metres below 0.1 NM, else NM with two decimals.
     */
    fun distance(meters: Double, units: UnitSystem): String = when (units) {
        UnitSystem.IMPERIAL -> {
            val miles = meters / METERS_PER_MILE
            if (miles < 0.1) "${(meters / METERS_PER_FOOT).roundToInt()} ft" else "${two(miles)} mi"
        }
        UnitSystem.METRIC ->
            if (meters < METERS_PER_KM) "${meters.roundToInt()} m" else "${two(meters / METERS_PER_KM)} km"
        UnitSystem.NAUTICAL -> {
            val nm = meters / METERS_PER_NM
            if (nm < 0.1) "${meters.roundToInt()} m" else "${two(nm)} NM"
        }
    }

    /** Speed in mph, km/h or knots, with one decimal. */
    fun speed(metersPerSecond: Double, units: UnitSystem): String = when (units) {
        UnitSystem.IMPERIAL -> "${one(metersPerSecond * 3600 / METERS_PER_MILE)} mph"
        UnitSystem.METRIC -> "${one(metersPerSecond * 3.6)} km/h"
        UnitSystem.NAUTICAL -> "${one(metersPerSecond * 3600 / METERS_PER_NM)} kn"
    }

    /** A whole-degree bearing, three digits, with its north reference: `"123°T"` or `"045°M"`. */
    fun bearing(degrees: Double, magnetic: Boolean): String {
        val whole = Math.floorMod(degrees.roundToInt(), 360)
        return "%03d°%c".format(Locale.ROOT, whole, if (magnetic) 'M' else 'T')
    }

    /**
     * Magnetic declination (east positive) as `Decl 14.3° W`, to a tenth of a degree. Values
     * that round to 0.0 show no direction.
     */
    fun declination(degrees: Double): String {
        val tenths = (degrees * 10).roundToInt()
        if (tenths == 0) return "Decl 0.0°"
        return "Decl ${one(abs(tenths) / 10.0)}° ${if (tenths > 0) 'E' else 'W'}"
    }

    private fun two(v: Double) = String.format(Locale.ROOT, "%.2f", v)
    private fun one(v: Double) = String.format(Locale.ROOT, "%.1f", v)
}
