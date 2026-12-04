package com.portolan.app

import android.content.Context
import androidx.room.Room
import com.portolan.app.data.MapRepository
import com.portolan.app.data.db.PortolanDatabase
import com.portolan.app.data.settings.SettingsRepository
import com.portolan.app.data.settings.settingsDataStore

/** Holds the app's long-lived dependencies. */
class AppContainer(private val context: Context) {
    val database: PortolanDatabase by lazy {
        Room.databaseBuilder(context, PortolanDatabase::class.java, "portolan.db").build()
    }

    val mapRepository: MapRepository by lazy { MapRepository(database.mapDao()) }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(context.settingsDataStore) }
}
