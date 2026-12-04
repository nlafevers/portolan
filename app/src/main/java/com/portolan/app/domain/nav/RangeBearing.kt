package com.portolan.app.domain.nav

import com.portolan.app.domain.geo.LatLon
import kotlin.math.roundToLong

/** The north a bearing is measured from. */
enum class North { TRUE, MAGNETIC }

/** Range, bearing and time en route from the position to the range/bearing target. */
object RangeBearing {
    /** Below this speed over ground (m/s) there is no time en route. */
    const val MIN_SOG_MPS = 0.5

    /**
     * [distanceM] great-circle metres; [bearingTrueDeg] the initial bearing in 0..360;
     * [bearingDisplayedDeg] the same bearing in the asked [north] ([magnetic] says which it is:
     * Magnetic without a known declination stays true); [eteSeconds] null below [MIN_SOG_MPS].
     */
    data class Result(
        val distanceM: Double,
        val bearingTrueDeg: Double,
        val bearingDisplayedDeg: Double,
        val eteSeconds: Long?,
        val magnetic: Boolean,
    )

    /**
     * Range and bearing from [from] to [to]. Magnetic = (true − [declinationDeg] + 360) mod 360,
     * used only when [north] is [North.MAGNETIC] and the declination is known.
     */
    fun compute(from: LatLon, to: LatLon, sogMps: Double?, declinationDeg: Double?, north: North): Result {
        val distance = Geodesy.distanceM(from, to)
        val bearingTrue = Geodesy.initialBearingDeg(from, to)
        val magnetic = north == North.MAGNETIC && declinationDeg != null
        val displayed = if (magnetic) Geodesy.normalizeDeg(bearingTrue - declinationDeg!!) else bearingTrue
        val ete = sogMps?.takeIf { it >= MIN_SOG_MPS }?.let { (distance / it).roundToLong() }
        return Result(distance, bearingTrue, displayed, ete, magnetic)
    }

    /** [seconds] as `h:mm`, rounded to the nearest minute (`0:08`, `12:45`). */
    fun formatEte(seconds: Long): String {
        val minutes = (seconds + 30) / 60
        return "%d:%02d".format(java.util.Locale.ROOT, minutes / 60, minutes % 60)
    }
}
