package com.portolan.app.domain.nav

import com.portolan.app.domain.geo.LatLon
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Smoothed speed and course over ground; either may be null when the fixes do not give it. */
data class CourseOverGround(val sogMps: Double?, val cogDeg: Double?)

/**
 * Smooths speed and course over ground over the last [size] fixes. SOG is the mean of the
 * fixes' speeds; COG is the circular (vector) mean of the bearings of the fixes that have one and
 * move at [MIN_SOG_MPS] or more, since a bearing below that speed is noise.
 */
class CogSmoother(private val size: Int = 5) {

    private data class Sample(val speedMps: Double?, val bearingDeg: Double?)

    private val samples = ArrayDeque<Sample>()

    /** Adds one fix ([speedMps] and [bearingDeg] null when the fix lacks them) and returns the new smoothed values. */
    fun add(speedMps: Double?, bearingDeg: Double?): CourseOverGround {
        samples.addLast(Sample(speedMps, bearingDeg))
        while (samples.size > size) samples.removeFirst()
        return current()
    }

    /** Forgets every fix. */
    fun reset() = samples.clear()

    /** The smoothed values over the fixes kept now. */
    fun current(): CourseOverGround {
        val speeds = samples.mapNotNull { it.speedMps }
        val sog = if (speeds.isEmpty()) null else speeds.average()
        val bearings = samples.filter { it.bearingDeg != null && (it.speedMps ?: 0.0) >= MIN_SOG_MPS }
            .map { it.bearingDeg!! }
        return CourseOverGround(sog, circularMeanDeg(bearings))
    }

    companion object {
        /** Below this speed (m/s) a fix's bearing is ignored and the COG vector is hidden. */
        const val MIN_SOG_MPS = 0.5

        /**
         * The circular mean of [bearingsDeg] (mean of unit vectors) in 0..360, or null when the list
         * is empty or the bearings cancel out.
         */
        fun circularMeanDeg(bearingsDeg: List<Double>): Double? {
            if (bearingsDeg.isEmpty()) return null
            var x = 0.0
            var y = 0.0
            for (b in bearingsDeg) {
                val r = Math.toRadians(b)
                x += cos(r)
                y += sin(r)
            }
            if (hypot(x, y) < 1e-9 * bearingsDeg.size) return null
            val mean = Geodesy.normalizeDeg(Math.toDegrees(atan2(y, x)))
            // Snap values within rounding of 360 to 0.
            return if (mean > 360.0 - 1e-9) 0.0 else mean
        }
    }
}

/** A time tick on the COG vector: [minutes] ahead, [distanceM] from the start, at [point]. */
data class CogTick(val minutes: Int, val distanceM: Double, val point: LatLon)

/**
 * The course-over-ground vector: a great-circle line from the position along COG to where the
 * vessel or vehicle will be in [VECTOR_MINUTES] minutes at SOG, with ticks at [TICK_MINUTES].
 */
data class CogVector(val line: List<LatLon>, val ticks: List<CogTick>) {
    companion object {
        const val VECTOR_MINUTES = 30
        val TICK_MINUTES = listOf(5, 15, 30)

        /** The vector from [position], or null when [sogMps] is below [CogSmoother.MIN_SOG_MPS]. */
        fun build(position: LatLon, cogDeg: Double, sogMps: Double): CogVector? {
            if (sogMps < CogSmoother.MIN_SOG_MPS) return null
            val end = Geodesy.destination(position, cogDeg, sogMps * VECTOR_MINUTES * 60.0)
            val ticks = TICK_MINUTES.map { min ->
                val d = sogMps * min * 60.0
                CogTick(min, d, Geodesy.destination(position, cogDeg, d))
            }
            return CogVector(listOf(position, end), ticks)
        }
    }
}
