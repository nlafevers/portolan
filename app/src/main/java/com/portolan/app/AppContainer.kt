package com.portolan.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.room.Room
import com.portolan.app.data.AndroidDeclination
import com.portolan.app.data.DeclinationProvider
import com.portolan.app.data.MapRepository
import com.portolan.app.data.db.PortolanDatabase
import com.portolan.app.data.importer.MapImporter
import com.portolan.app.data.render.TileMaker
import com.portolan.app.data.render.TileServer
import com.portolan.app.data.settings.SettingsRepository
import com.portolan.app.data.settings.settingsDataStore
import com.portolan.app.data.storage.FolderScanner
import com.portolan.app.data.storage.PortolanFolder
import com.portolan.app.data.storage.SettingsMirror
import com.portolan.app.data.track.TrackRecorder
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Holds the app's long-lived dependencies. */
class AppContainer(private val context: Context) {
    /** Lives as long as the process; for work that must outlast any screen. */
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: PortolanDatabase by lazy {
        Room.databaseBuilder(context, PortolanDatabase::class.java, "portolan.db")
            .addMigrations(PortolanDatabase.MIGRATION_1_2)
            .build()
    }

    val mapRepository: MapRepository by lazy {
        MapRepository(database.mapDao(), context.filesDir, ::portolanFolder)
    }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(context.settingsDataStore) }

    val mapImporter: MapImporter by lazy { MapImporter(context, mapRepository, ::portolanFolder) }

    val settingsMirror: SettingsMirror by lazy {
        SettingsMirror(context, settingsRepository, ::portolanFolder)
    }

    /** Magnetic declination for `°M` bearings. */
    val declinationProvider: DeclinationProvider = AndroidDeclination

    /** Scans the Portolan folder's `Maps/`, `Tracks/` and `Overlays/`. */
    val folderScanner: FolderScanner by lazy {
        FolderScanner(
            ::portolanFolder, mapImporter, mapRepository, context.settingsDataStore,
            database.trackDao(), context.contentResolver,
        )
    }

    /** Records tracks; driven by `TrackingService`, observed by the map. */
    val trackRecorder: TrackRecorder by lazy {
        TrackRecorder(context, database.trackDao(), ::portolanFolder)
    }

    /** Makes and caches the map's Web Mercator tiles. */
    val tileMaker: TileMaker by lazy { TileMaker(mapRepository::mapDir) }

    /**
     * The loopback tile server, started (daemon threads) on first use; read
     * [TileServer.baseUrl] for the tile URL prefix.
     */
    val tileServer: TileServer by lazy {
        TileServer(tileMaker, mapRepository::get).apply {
            start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
        }
    }

    init {
        // Start the settings mirror at launch when a usable folder is already set.
        applicationScope.launch {
            if (portolanFolder() != null) settingsMirror.start(applicationScope)
        }
    }

    /**
     * Makes the tree at [uri] (from `OpenDocumentTree`) the Portolan folder: persists read/write
     * permission, stores it in the settings, creates the subfolders, loads `portolan-settings.json`
     * when the folder has one (keeping the local `folderUri` and `safetyAccepted`), and starts the
     * settings mirror. Returns false when the folder cannot be used.
     */
    suspend fun chooseFolder(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val taken = runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        if (taken.isFailure) return@withContext false
        settingsRepository.update { it.copy(folderUri = uri.toString()) }
        val folder = portolanFolder() ?: return@withContext false
        val laidOut = runCatching { folder.ensureLayout() }
        if (laidOut.isFailure) return@withContext false
        settingsMirror.read(folder)?.let { loaded ->
            settingsRepository.update { local ->
                loaded.copy(folderUri = local.folderUri, safetyAccepted = local.safetyAccepted)
            }
        }
        settingsMirror.start(applicationScope)
        true
    }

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
