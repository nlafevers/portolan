package com.portolan.app.domain.maps

import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.nav.Geodesy
import kotlinx.serialization.Serializable

/**
 * How the map list is sorted. Only [STACK] can be reordered by hand, and the stacking on the map
 * always follows it, whichever sort the list shows. Names are the stored format; never rename them.
 */
@Serializable
enum class MapSort {
    /** The user's own order (see [MapOrder]), which is also the stacking order. */
    STACK,

    /** Nearest to the last known position first; maps under it first of all. */
    NEAREST,

    /** By title, A to Z. */
    NAME,

    /** Most recently opened first; never opened last. */
    RECENT,
    ;

    /** A map list entry as the sorts see it. */
    data class Entry<T>(val item: T, val title: String, val lastOpenedMs: Long?, val footprint: List<LatLon>?)

    companion object {
        /**
         * [entries] (already in stack order) in [sort]'s order. Ties keep the stack order. For
         * [NEAREST] with no [here], or entries with no footprint, the stack order is kept (entries
         * without a footprint go last).
         */
        fun <T> sorted(entries: List<Entry<T>>, sort: MapSort, here: LatLon?): List<T> {
            val ordered = when (sort) {
                STACK -> entries
                NAME -> entries.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
                RECENT -> entries.sortedByDescending { it.lastOpenedMs ?: Long.MIN_VALUE }
                NEAREST -> if (here == null) {
                    entries
                } else {
                    entries.sortedBy { e -> e.footprint?.let { distanceM(it, here) } ?: Double.POSITIVE_INFINITY }
                }
            }
            return ordered.map { it.item }
        }

        /**
         * Metres from [here] to the map with [footprint]: 0 when [here] is on the map, otherwise
         * the distance to the nearest point of its border. Infinity for a footprint with fewer
         * than three points.
         */
        fun distanceM(footprint: List<LatLon>, here: LatLon): Double {
            if (footprint.size < 3) return Double.POSITIVE_INFINITY
            if (Geodesy.polygonContains(footprint, here)) return 0.0
            return Geodesy.distanceM(here, Geodesy.nearestPointOnPolygon(here, footprint))
        }
    }
}
