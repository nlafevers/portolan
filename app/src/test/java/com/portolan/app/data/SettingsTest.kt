package com.portolan.app.data

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.portolan.app.data.settings.CoordinateFormat
import com.portolan.app.data.settings.LandUnits
import com.portolan.app.data.settings.NorthReference
import com.portolan.app.data.settings.Profile
import com.portolan.app.data.settings.Settings
import com.portolan.app.data.settings.fromPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsTest {
    @Test
    fun emptyPreferencesGiveTheDesignDefaults() {
        val expected = Settings(
            profile = Profile.LAND,
            landUnits = LandUnits.IMPERIAL,
            landCoordinateFormat = CoordinateFormat.UTM,
            northReference = NorthReference.TRUE,
            keepScreenOn = true,
            quilting = true,
            crop = true,
            nightMode = false,
            gpsIntervalS = 1,
            safetyAccepted = false,
            marineBannerShown = false,
            folderUri = null,
            navTarget = null,
        )
        assertEquals(expected, Settings.fromPreferences(emptyPreferences()))
        assertEquals(Settings(), Settings.fromPreferences(emptyPreferences()))
    }

    @Test
    fun unknownEnumValueFallsBackToDefault() {
        val prefs = mutablePreferencesOf(
            stringPreferencesKey("profile") to "SPACE",
            stringPreferencesKey("landCoordinateFormat") to "LATLON_DMS",
            stringPreferencesKey("northReference") to "",
        )
        val s = Settings.fromPreferences(prefs)
        assertEquals(Profile.LAND, s.profile)
        assertEquals(CoordinateFormat.LATLON_DMS, s.landCoordinateFormat)
        assertEquals(NorthReference.TRUE, s.northReference)
    }

    @Test
    fun mapOrderIsReadOnePerLine() {
        val prefs = mutablePreferencesOf(stringPreferencesKey("mapOrder") to "aaa\nbbb\n\nccc")
        assertEquals(listOf("aaa", "bbb", "ccc"), Settings.fromPreferences(prefs).mapOrder)
    }

    @Test
    fun hiddenMapsAreReadOnePerLine() {
        val prefs = mutablePreferencesOf(stringPreferencesKey("hiddenMaps") to "aaa\nbbb")
        assertEquals(listOf("aaa", "bbb"), Settings.fromPreferences(prefs).hiddenMaps)
    }

    @Test
    fun mapSortIsReadAndUnknownFallsBackToStackOrder() {
        val nearest = mutablePreferencesOf(stringPreferencesKey("mapSort") to "NEAREST")
        assertEquals(com.portolan.app.domain.maps.MapSort.NEAREST, Settings.fromPreferences(nearest).mapSort)
        val unknown = mutablePreferencesOf(stringPreferencesKey("mapSort") to "SIZE")
        assertEquals(com.portolan.app.domain.maps.MapSort.STACK, Settings.fromPreferences(unknown).mapSort)
    }

    @Test
    fun landCourseLineDefaultsToOnAndCanBeTurnedOff() {
        assertEquals(true, Settings.fromPreferences(emptyPreferences()).landCourseLine)
        val off = mutablePreferencesOf(androidx.datastore.preferences.core.booleanPreferencesKey("landCourseLine") to false)
        assertEquals(false, Settings.fromPreferences(off).landCourseLine)
    }
}
