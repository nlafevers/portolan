package com.portolan.app.ui.tracks

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.portolan.app.PortolanApplication
import com.portolan.app.data.MapRepository
import com.portolan.app.data.db.OverlayEntity
import com.portolan.app.data.db.RenderState
import com.portolan.app.data.db.TrackDao
import com.portolan.app.data.db.TrackEntity
import com.portolan.app.data.settings.Settings
import com.portolan.app.data.settings.SettingsRepository
import com.portolan.app.data.settings.settingsDataStore
import com.portolan.app.data.storage.FolderScanner
import com.portolan.app.data.storage.PortolanFolder
import com.portolan.app.domain.geo.GeoReference
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.gpx.Gpx
import com.portolan.app.domain.gpx.GpxPoint
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** A saved track to draw on the map, chosen in the track list. */
data class ShownTrack(val id: Long, val name: String, val points: List<LatLon>)

/**
 * The saved track shown on the map, shared by the track list (which sets it) and the map screen
 * (which draws it). Lives as long as the process.
 */
object TrackSelection {
    private val _shown = MutableStateFlow<ShownTrack?>(null)
    val shown: StateFlow<ShownTrack?> = _shown.asStateFlow()

    @Volatile
    private var fitPending = false

    /** Shows [track]; the next map screen fits its camera to it once. */
    fun show(track: ShownTrack) {
        fitPending = true
        _shown.value = track
    }

    /** Keeps the shown track's name in step with a rename, without a new camera fit. */
    fun renamed(id: Long, name: String) {
        _shown.value?.takeIf { it.id == id }?.let { _shown.value = it.copy(name = name) }
    }

    fun hide() {
        fitPending = false
        _shown.value = null
    }

    /** True once after each [show]: the map should fit the camera to the track. */
    fun consumeFit(): Boolean {
        val pending = fitPending
        fitPending = false
        return pending
    }
}

/** Which GPX overlays are hidden, by overlay id, kept in the settings DataStore. */
object OverlayVisibility {
    private val HIDDEN_KEY = stringSetPreferencesKey("hiddenOverlayIds")

    fun hidden(dataStore: DataStore<Preferences>): Flow<Set<Long>> =
        dataStore.data.map { prefs -> prefs[HIDDEN_KEY].orEmpty().mapNotNull { it.toLongOrNull() }.toSet() }

    suspend fun setVisible(dataStore: DataStore<Preferences>, id: Long, visible: Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[HIDDEN_KEY].orEmpty()
            prefs[HIDDEN_KEY] = if (visible) current - id.toString() else current + id.toString()
        }
    }
}

/** One overlay row of the list. */
data class OverlayItem(val overlay: OverlayEntity, val visible: Boolean)

/** One-off things the screen does for the view model. */
sealed interface TracksEvent {
    data class Message(val text: String) : TracksEvent

    /** Open the share sheet for the GPX at [uri] (a `FileProvider` URI). */
    data class Share(val uri: Uri, val name: String) : TracksEvent

    /** Go to a map to show the selected track: [mapId] covers it, or null when none does. */
    data class ShowOnMap(val mapId: String?) : TracksEvent
}

/**
 * The `tracks` screen: recorded tracks (rename, share, delete, show on map) and imported GPX
 * overlays (import, show/hide, delete). The GPX files in the Portolan folder are the source of
 * truth; renaming or deleting here renames or deletes the file.
 */
class TracksViewModel(
    private val app: Application,
    private val dao: TrackDao,
    private val portolanFolder: suspend () -> PortolanFolder?,
    private val mapRepository: MapRepository,
    private val folderScanner: FolderScanner,
    private val dataStore: DataStore<Preferences>,
    settingsRepository: SettingsRepository,
) : ViewModel() {

    private val events = Channel<TracksEvent>(Channel.BUFFERED)

    /** Messages, share requests and navigation for the screen. */
    val eventFlow: Flow<TracksEvent> = events.receiveAsFlow()

    /** Tracks, newest first; null until loaded. */
    val tracks: StateFlow<List<TrackEntity>?> =
        dao.observeTracks().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val overlays: StateFlow<List<OverlayItem>> =
        combine(dao.observeOverlays(), OverlayVisibility.hidden(dataStore)) { list, hidden ->
            list.map { OverlayItem(it, it.id !in hidden) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<Settings> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings())

    private val _busy = MutableStateFlow(false)

    /** True while a GPX import runs. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    init {
        // Pick up GPX files added to the folder outside the app.
        viewModelScope.launch { folderScanner.scanGpx() }
    }

    /** Draws [track] on the map and asks the screen to go to a map that covers it. */
    fun showOnMap(track: TrackEntity) {
        viewModelScope.launch {
            val points = dao.getPoints(track.id).map { LatLon(it.lat, it.lon) }
            if (points.isEmpty()) {
                events.send(TracksEvent.Message("This track has no points yet."))
                return@launch
            }
            TrackSelection.show(ShownTrack(track.id, track.name, points))
            events.send(TracksEvent.ShowOnMap(mapFor(points)))
        }
    }

    fun rename(track: TrackEntity, newName: String) {
        val name = newName.trim()
        if (name.isEmpty() || name == track.name) return
        viewModelScope.launch {
            if (track.endedMs == null) {
                events.send(TracksEvent.Message("Stop recording before renaming this track."))
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    var uri = track.documentUri
                    val folder = portolanFolder()
                    if (uri != null && folder != null && folder.exists(Uri.parse(uri))) {
                        val taken = folder.list(PortolanFolder.TRACKS).map { it.name }.toSet()
                        val fileName = PortolanFolder.freeName(PortolanFolder.safeFileName(name) + GPX, taken)
                        uri = folder.rename(Uri.parse(uri), fileName)?.toString()
                            ?: throw IOException("rename refused")
                    }
                    val fresh = dao.getTrack(track.id) ?: track
                    dao.updateTrack(fresh.copy(name = name, documentUri = uri))
                    TrackSelection.renamed(track.id, name)
                }
            }
            if (result.isFailure) events.send(TracksEvent.Message("The track's file could not be renamed."))
        }
    }

    /** Deletes [track] and its GPX file (the screen has already asked). */
    fun delete(track: TrackEntity) {
        viewModelScope.launch {
            if (track.endedMs == null) {
                events.send(TracksEvent.Message("Stop recording before deleting this track."))
                return@launch
            }
            val deleted = withContext(Dispatchers.IO) {
                val folder = portolanFolder()
                val uri = track.documentUri?.let(Uri::parse)
                val fileGone = uri == null || folder == null || !folder.exists(uri) ||
                    runCatching { folder.delete(uri) }.getOrDefault(false)
                if (fileGone) {
                    dao.deleteTrack(track)
                    if (TrackSelection.shown.value?.id == track.id) TrackSelection.hide()
                }
                fileGone
            }
            if (!deleted) events.send(TracksEvent.Message("The track's file could not be deleted."))
        }
    }

    /**
     * Copies the track's GPX file (or, when it has none yet, a GPX written from its points) to
     * `cacheDir/exports/` and asks the screen to share it.
     */
    fun share(track: TrackEntity) {
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(app.cacheDir, EXPORTS).apply { mkdirs() }
                    val out = File(dir, PortolanFolder.safeFileName(track.name) + GPX)
                    val source = track.documentUri?.let(Uri::parse)
                    val copied = source != null && runCatching {
                        app.contentResolver.openInputStream(source)?.use { input ->
                            out.outputStream().use { input.copyTo(it) }
                        } != null
                    }.getOrDefault(false)
                    if (!copied) {
                        val points = dao.getPoints(track.id).map { GpxPoint(it.lat, it.lon, it.ele, it.timeMs) }
                        out.writeText(Gpx.write(track.name, points), Charsets.UTF_8)
                    }
                    FileProvider.getUriForFile(app, app.packageName + ".fileprovider", out)
                }.getOrNull()
            }
            events.send(
                if (uri != null) TracksEvent.Share(uri, track.name) else TracksEvent.Message("The track could not be shared."),
            )
        }
    }

    /** Copies the GPX at [uri] into `Overlays/` and indexes it as an overlay. */
    fun importGpx(uri: Uri) {
        viewModelScope.launch {
            _busy.value = true
            val message = try {
                withContext(Dispatchers.IO) { importLocked(uri) }
            } finally {
                _busy.value = false
            }
            events.send(TracksEvent.Message(message))
        }
    }

    private suspend fun importLocked(uri: Uri): String {
        val folder = portolanFolder() ?: return "Choose the Portolan folder in Settings first."
        val bytes = runCatching { readBytes(app, uri) }.getOrElse {
            return if (it is TooLarge) "This GPX file is too large." else "The file could not be read."
        }
        val data = runCatching { Gpx.read(String(bytes, Charsets.UTF_8)) }.getOrNull()
        if (data == null || (data.tracks.isEmpty() && data.waypoints.isEmpty())) {
            return "No tracks or waypoints in this file."
        }
        val display = displayName(app, uri)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Overlay"
        return runCatching {
            val target = folder.createFile(
                PortolanFolder.OVERLAYS,
                PortolanFolder.safeFileName(display) + GPX,
                "application/octet-stream",
            )
            app.contentResolver.openOutputStream(target, "wt")?.use { it.write(bytes) }
                ?: throw IOException("Could not write $target")
            val name = folder.nameOf(target)?.removeSuffix(GPX) ?: display
            dao.insertOverlay(
                OverlayEntity(
                    name = name,
                    geojson = FolderScanner.overlayGeoJson(data),
                    importedMs = System.currentTimeMillis(),
                    documentUri = target.toString(),
                ),
            )
            "Imported $name."
        }.getOrElse { "The overlay could not be saved in the Portolan folder." }
    }

    fun setOverlayVisible(overlay: OverlayEntity, visible: Boolean) {
        viewModelScope.launch { OverlayVisibility.setVisible(dataStore, overlay.id, visible) }
    }

    /** Deletes [overlay] and its GPX file (the screen has already asked). */
    fun deleteOverlay(overlay: OverlayEntity) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                val folder = portolanFolder()
                val uri = Uri.parse(overlay.documentUri)
                val fileGone = folder == null || !folder.exists(uri) ||
                    runCatching { folder.delete(uri) }.getOrDefault(false)
                if (fileGone) {
                    dao.deleteOverlay(overlay)
                    OverlayVisibility.setVisible(dataStore, overlay.id, true)
                }
                fileGone
            }
            if (!deleted) events.send(TracksEvent.Message("The overlay's file could not be deleted."))
        }
    }

    fun showMessage(text: String) {
        viewModelScope.launch { events.send(TracksEvent.Message(text)) }
    }

    /**
     * A READY map whose footprint contains the track's first point, the most recently opened
     * first; null when no map covers it.
     */
    private suspend fun mapFor(points: List<LatLon>): String? = withContext(Dispatchers.Default) {
        val first = points.first()
        mapRepository.maps.first()
            .filter { it.renderState == RenderState.READY }
            .sortedByDescending { it.lastOpenedMs ?: it.importedAtMs }
            .firstOrNull { map ->
                runCatching { json.decodeFromString(GeoReference.serializer(), map.georefJson).contains(first) }
                    .getOrDefault(false)
            }?.id
    }

    private class TooLarge : IOException()

    companion object {
        private const val GPX = ".gpx"
        private const val EXPORTS = "exports"
        private val json = Json { ignoreUnknownKeys = true }

        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as PortolanApplication
                val container = app.container
                TracksViewModel(
                    app = app,
                    dao = container.database.trackDao(),
                    portolanFolder = container::portolanFolder,
                    mapRepository = container.mapRepository,
                    folderScanner = container.folderScanner,
                    dataStore = app.settingsDataStore,
                    settingsRepository = container.settingsRepository,
                )
            }
        }

        private fun readBytes(context: Context, uri: Uri): ByteArray =
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > FolderScanner.MAX_GPX_BYTES) throw TooLarge()
                }
                out.toByteArray()
            } ?: throw IOException("Could not open $uri")

        private fun displayName(context: Context, uri: Uri): String? = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }
}
