package com.portolan.app

import android.content.Context
import android.net.Uri
import androidx.room.Room
import com.portolan.app.data.MapRepository
import com.portolan.app.data.db.PortolanDatabase
import com.portolan.app.data.importer.MapImporter
import com.portolan.app.data.settings.SettingsRepository
import com.portolan.app.data.settings.settingsDataStore
import com.portolan.app.data.storage.PortolanFolder
import kotlinx.coroutines.flow.first

/** Holds the app's long-lived dependencies. */
class AppContainer(private val context: Context) {
    val database: PortolanDatabase by lazy {
        Room.databaseBuilder(context, PortolanDatabase::class.java, "portolan.db").build()
    }

    val mapRepository: MapRepository by lazy {
        MapRepository(database.mapDao(), context.filesDir, ::portolanFolder)
    }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(context.settingsDataStore) }

    val mapImporter: MapImporter by lazy { MapImporter(context, mapRepository, ::portolanFolder) }

    /**
     * The Portolan folder from `Settings.folderUri`, or null when it is unset or the persisted
     * read/write permission on it is gone.
     */
    suspend fun portolanFolder(): PortolanFolder? {
        val uriString = settingsRepository.settings.first().folderUri ?: return null
        val uri = Uri.parse(uriString)
        val granted = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!granted) return null
        return runCatching { PortolanFolder(context, uri) }.getOrNull()
    }
}
