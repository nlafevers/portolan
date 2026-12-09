package com.portolan.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.maps.MapSort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The app's settings DataStore (`settings.preferences_pb`). */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** One DataStore key per [Settings] field. Key names are the stored format; never rename them. */
private object Keys {
    val profile = stringPreferencesKey("profile")
    val landUnits = stringPreferencesKey("landUnits")
    val landCoordinateFormat = stringPreferencesKey("landCoordinateFormat")
    val northReference = stringPreferencesKey("northReference")
    val keepScreenOn = booleanPreferencesKey("keepScreenOn")
    val quilting = booleanPreferencesKey("quilting")
    val crop = booleanPreferencesKey("crop")
    val nightMode = booleanPreferencesKey("nightMode")
    val gpsIntervalS = intPreferencesKey("gpsIntervalS")
    val safetyAccepted = booleanPreferencesKey("safetyAccepted")
    val marineBannerShown = booleanPreferencesKey("marineBannerShown")
    val folderUri = stringPreferencesKey("folderUri")
    val navTargetLat = doublePreferencesKey("navTargetLat")
    val navTargetLon = doublePreferencesKey("navTargetLon")
    /** [Settings.mapOrder], one SHA-256 per line. */
    val mapOrder = stringPreferencesKey("mapOrder")
    /** [Settings.hiddenMaps], one SHA-256 per line. */
    val hiddenMaps = stringPreferencesKey("hiddenMaps")
    val coverHintShown = booleanPreferencesKey("coverHintShown")
    val mapSort = stringPreferencesKey("mapSort")
    val landCourseLine = booleanPreferencesKey("landCourseLine")
}

/** Maps stored preferences to [Settings]; missing or unknown values fall back to the defaults. */
fun Settings.Companion.fromPreferences(prefs: Preferences): Settings {
    val d = Settings()
    val lat = prefs[Keys.navTargetLat]
    val lon = prefs[Keys.navTargetLon]
    return Settings(
        profile = enumOrDefault(prefs[Keys.profile], d.profile),
        landUnits = enumOrDefault(prefs[Keys.landUnits], d.landUnits),
        landCoordinateFormat = enumOrDefault(prefs[Keys.landCoordinateFormat], d.landCoordinateFormat),
        northReference = enumOrDefault(prefs[Keys.northReference], d.northReference),
        keepScreenOn = prefs[Keys.keepScreenOn] ?: d.keepScreenOn,
        quilting = prefs[Keys.quilting] ?: d.quilting,
        crop = prefs[Keys.crop] ?: d.crop,
        nightMode = prefs[Keys.nightMode] ?: d.nightMode,
        gpsIntervalS = prefs[Keys.gpsIntervalS] ?: d.gpsIntervalS,
        safetyAccepted = prefs[Keys.safetyAccepted] ?: d.safetyAccepted,
        marineBannerShown = prefs[Keys.marineBannerShown] ?: d.marineBannerShown,
        folderUri = prefs[Keys.folderUri],
        navTarget = if (lat != null && lon != null) LatLon(lat, lon) else null,
        mapOrder = lines(prefs[Keys.mapOrder]) ?: d.mapOrder,
        hiddenMaps = lines(prefs[Keys.hiddenMaps]) ?: d.hiddenMaps,
        coverHintShown = prefs[Keys.coverHintShown] ?: d.coverHintShown,
        mapSort = enumOrDefault(prefs[Keys.mapSort], d.mapSort),
        landCourseLine = prefs[Keys.landCourseLine] ?: d.landCourseLine,
    )
}

private fun lines(stored: String?): List<String>? = stored?.split('\n')?.filter { it.isNotBlank() }

/** Stores a list one value per line, or removes the key when it is empty. */
private fun MutablePreferences.putLines(key: Preferences.Key<String>, values: List<String>) {
    if (values.isEmpty()) remove(key) else this[key] = values.joinToString("\n")
}

private inline fun <reified E : Enum<E>> enumOrDefault(stored: String?, default: E): E =
    stored?.let { runCatching { enumValueOf<E>(it) }.getOrNull() } ?: default

/** Reads and writes [Settings] in DataStore preferences. */
class SettingsRepository(private val dataStore: DataStore<Preferences>) {
    val settings: Flow<Settings> = dataStore.data.map { Settings.fromPreferences(it) }

    /** Applies [transform] to the current settings and writes every field atomically. */
    suspend fun update(transform: (Settings) -> Settings) {
        dataStore.edit { prefs ->
            val next = transform(Settings.fromPreferences(prefs))
            write(prefs, next)
        }
    }

    private fun write(prefs: MutablePreferences, s: Settings) {
        prefs[Keys.profile] = s.profile.name
        prefs[Keys.landUnits] = s.landUnits.name
        prefs[Keys.landCoordinateFormat] = s.landCoordinateFormat.name
        prefs[Keys.northReference] = s.northReference.name
        prefs[Keys.keepScreenOn] = s.keepScreenOn
        prefs[Keys.quilting] = s.quilting
        prefs[Keys.crop] = s.crop
        prefs[Keys.nightMode] = s.nightMode
        prefs[Keys.gpsIntervalS] = s.gpsIntervalS
        prefs[Keys.safetyAccepted] = s.safetyAccepted
        prefs[Keys.marineBannerShown] = s.marineBannerShown
        val folder = s.folderUri
        if (folder != null) prefs[Keys.folderUri] = folder else prefs.remove(Keys.folderUri)
        val target = s.navTarget
        if (target != null) {
            prefs[Keys.navTargetLat] = target.lat
            prefs[Keys.navTargetLon] = target.lon
        } else {
            prefs.remove(Keys.navTargetLat)
            prefs.remove(Keys.navTargetLon)
        }
        prefs.putLines(Keys.mapOrder, s.mapOrder)
        prefs.putLines(Keys.hiddenMaps, s.hiddenMaps)
        prefs[Keys.coverHintShown] = s.coverHintShown
        prefs[Keys.mapSort] = s.mapSort.name
        prefs[Keys.landCourseLine] = s.landCourseLine
    }
}
