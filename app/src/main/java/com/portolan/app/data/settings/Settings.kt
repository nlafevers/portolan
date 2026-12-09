package com.portolan.app.data.settings

import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.maps.MapSort
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

// Enum `name` values are the stored format (DataStore and portolan-settings.json); never rename them.

/** Which set of units and tools the map shows. */
@Serializable
enum class Profile { LAND, MARINE }

/** Distance and speed units for the Land profile. */
@Serializable
enum class LandUnits { IMPERIAL, METRIC }

/** How coordinates are shown in the Land profile (Marine always uses DDM). */
@Serializable
enum class CoordinateFormat { UTM, MGRS, LATLON_DECIMAL, LATLON_DMS }

/** Whether bearings are shown relative to true or magnetic north. */
@Serializable
enum class NorthReference { TRUE, MAGNETIC }

/** The user's settings. Defaults follow the design table's *Defaults* row. */
@Serializable
data class Settings(
    val profile: Profile = Profile.LAND,
    val landUnits: LandUnits = LandUnits.IMPERIAL,
    val landCoordinateFormat: CoordinateFormat = CoordinateFormat.UTM,
    val northReference: NorthReference = NorthReference.TRUE,
    val keepScreenOn: Boolean = true,
    val quilting: Boolean = true,
    val crop: Boolean = true,
    val nightMode: Boolean = false,
    val gpsIntervalS: Int = 1,
    val safetyAccepted: Boolean = false,
    val marineBannerShown: Boolean = false,
    /** The Portolan folder's tree URI; device-specific, so never written to the JSON mirror. */
    @Transient val folderUri: String? = null,
    /** The current range/bearing target, if any. */
    val navTarget: LatLon? = null,
    /**
     * The maps' stacking order, top first, as each PDF's SHA-256 (stable across renames and
     * reinstalls). Set by dragging in the map list; maps not listed go on top. See `MapOrder`.
     */
    val mapOrder: List<String> = emptyList(),
    /**
     * Maps hidden from quilting, as each PDF's SHA-256: they are never drawn with another map or
     * offered by "Switch to", but still open normally. Set with the eye on each map card.
     */
    val hiddenMaps: List<String> = emptyList(),
    /** Whether the one-time "another map is drawn over this one" hint has been shown. */
    val coverHintShown: Boolean = false,
    /** Whether the Land profile draws the course-over-ground line (Marine always does). */
    val landCourseLine: Boolean = true,
    /** The map list's sort, remembered across restarts. */
    val mapSort: MapSort = MapSort.STACK,
) {
    /** Holds [fromPreferences], defined next to the DataStore keys in SettingsRepository.kt. */
    companion object
}
