package com.portolan.app.ui.maps

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.android.gms.location.LocationServices
import com.portolan.app.PortolanApplication
import com.portolan.app.data.MapRepository
import com.portolan.app.data.db.MapEntity
import com.portolan.app.data.importer.ImportResult
import com.portolan.app.data.importer.LinkDownloader
import com.portolan.app.data.importer.MapImporter
import com.portolan.app.data.importer.QrScanner
import com.portolan.app.data.importer.ScannerUnavailableException
import com.portolan.app.data.settings.SettingsRepository
import com.portolan.app.data.storage.FolderScanner
import com.portolan.app.domain.geo.GeoReference
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.importer.QrPayload
import com.portolan.app.domain.maps.MapOrder
import com.portolan.app.domain.maps.MapSort
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** One row of the map list; [hidden] maps are not drawn with other maps. */
data class MapListItem(val map: MapEntity, val youAreHere: Boolean, val hidden: Boolean = false)

/** A link led to a web page rather than a PDF: [message] for the snackbar, [pageUrl] to open. */
data class WebPageMessage(val message: String, val pageUrl: String)

class MapListViewModel(
    private val mapRepository: MapRepository,
    private val mapImporter: MapImporter,
    private val settingsRepository: SettingsRepository,
    private val linkDownloader: LinkDownloader,
    private val folderScanner: FolderScanner,
    /** The last known location, or null when unknown or not permitted. Called once. */
    private val lastLocation: suspend () -> LatLon?,
) : ViewModel() {

    private val location = MutableStateFlow<LatLon?>(null)
    private val georefCache = HashMap<String, Pair<String, GeoReference?>>()
    private val messageChannel = Channel<String>(Channel.BUFFERED)
    private val webPageChannel = Channel<WebPageMessage>(Channel.BUFFERED)
    private val _linkProgress = MutableStateFlow<Float?>(null)
    private var linkJob: Job? = null
    private val _refreshing = MutableStateFlow(false)

    /** True while a pull-to-refresh folder scan runs. */
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** One-off sentences for the snackbar. */
    val messages: Flow<String> = messageChannel.receiveAsFlow()

    /** One-off "this link is a web page" events, shown with an "Open in browser" action. */
    val webPages: Flow<WebPageMessage> = webPageChannel.receiveAsFlow()

    /**
     * Maps in the user's order (see [MapOrder]), which is also the stacking order on the map;
     * null until the first load.
     */
    val items: StateFlow<List<MapListItem>?> =
        combine(
            mapRepository.maps,
            settingsRepository.settings.map { it.mapOrder to it.hiddenMaps.toSet() }.distinctUntilChanged(),
            location,
        ) { maps, (order, hidden), here ->
            MapOrder.arrange(maps, order) { it.sha256 }
                .map { MapListItem(it, here != null && contains(it, here), it.sha256 in hidden) }
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val savedSort: Flow<MapSort> = settingsRepository.settings.map { it.mapSort }.distinctUntilChanged()

    /** The list's sort, saved in the settings. */
    val sort: StateFlow<MapSort> = savedSort.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MapSort.STACK)

    private val _query = MutableStateFlow("")

    /** The search text; the list shows only maps whose title contains it. Not saved. */
    val query: StateFlow<String> = _query.asStateFlow()

    /** True when [sort] is Nearest but no position is known, so the list keeps the stack order. */
    val nearestUnavailable: StateFlow<Boolean> = combine(savedSort, location) { s, here -> s == MapSort.NEAREST && here == null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** [items] as the list shows them: in [sort]'s order and filtered by [query]. */
    val shownItems: StateFlow<List<MapListItem>?> =
        combine(items, savedSort, _query, location) { list, sort, query, here ->
            list ?: return@combine null
            val q = query.trim()
            val entries = list
                .filter { q.isEmpty() || it.map.title.contains(q, ignoreCase = true) }
                .map { item ->
                    val footprint = if (sort == MapSort.NEAREST) footprintOf(item.map) else null
                    MapSort.Entry(item, item.map.title, item.map.lastOpenedMs, footprint)
                }
            MapSort.sorted(entries, sort, here)
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Progress of the running link download: null when none runs, 0..1 when the size is known,
     * or [LinkDownloader.UNKNOWN_PROGRESS] (negative) when it is not. Stays at 1 while the
     * downloaded file is imported.
     */
    val linkProgress: StateFlow<Float?> = _linkProgress.asStateFlow()

    /** The Portolan folder's tree URI, or null when none is chosen. */
    val folderUri: StateFlow<String?> =
        settingsRepository.settings.map { it.folderUri }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            location.value = try {
                lastLocation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        // Scan at start once a folder is set, and again whenever a folder is chosen (the
        // reinstall path: choosing the same folder brings every map back).
        viewModelScope.launch {
            settingsRepository.settings.map { it.folderUri }
                .distinctUntilChanged()
                .filterNotNull()
                .collect { scanFolder() }
        }
    }

    /** Pull-to-refresh: scans the Portolan folder for new or missing maps. */
    fun refresh() {
        if (_refreshing.value) return
        _refreshing.value = true
        viewModelScope.launch {
            try {
                scanFolder()
            } finally {
                _refreshing.value = false
            }
        }
    }

    private suspend fun scanFolder() {
        val summary = folderScanner.scan()
        if (summary.added > 0) {
            messageChannel.send(if (summary.added == 1) "Found 1 new map" else "Found ${summary.added} new maps")
        }
        // Reported once, when the file is first seen; it is not retried on later scans.
        when (summary.notGeoreferenced.size) {
            0 -> Unit
            1 -> messageChannel.send("${summary.notGeoreferenced[0]}: ${ImportResult.NotGeoreferenced.MESSAGE}")
            else -> messageChannel.send(
                "${summary.notGeoreferenced.size} PDFs in your Maps folder have no map coordinates. " +
                    "Export them from QGIS with 'Create Geospatial PDF' ticked.",
            )
        }
    }

    /** Imports a PDF from a share, a view intent or the file picker, and reports the result. */
    fun importUri(uri: Uri) {
        viewModelScope.launch {
            messageChannel.send(messageFor(mapImporter.importExternal(uri, null)))
        }
    }

    /**
     * Downloads the PDF at an HTTPS [url], imports it, deletes the download and reports the
     * result. Progress is in [linkProgress]; [cancelLink] stops it. One link at a time.
     */
    fun importLink(url: String) {
        if (linkJob?.isActive == true) {
            messageChannel.trySend("A link is already downloading.")
            return
        }
        _linkProgress.value = 0f
        linkJob = viewModelScope.launch {
            var file: File? = null
            try {
                val fileUri = withContext(Dispatchers.IO) {
                    linkDownloader.download(url) { _linkProgress.value = it }
                }
                file = fileUri.path?.let(::File)
                _linkProgress.value = 1f
                val name = Uri.parse(url.trim()).lastPathSegment?.takeIf { it.isNotBlank() } ?: "Map"
                messageChannel.send(messageFor(mapImporter.importExternal(fileUri, name)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkDownloader.NotAPdfException) {
                webPageChannel.send(WebPageMessage(e.message ?: "This link opens a web page.", e.pageUrl))
            } catch (e: LinkDownloader.DownloadException) {
                messageChannel.send(e.message ?: "The map could not be downloaded.")
            } catch (_: Exception) {
                messageChannel.send("The map could not be downloaded.")
            } finally {
                file?.let { f -> withContext(NonCancellable + Dispatchers.IO) { f.delete() } }
                if (linkJob === coroutineContext[Job]) _linkProgress.value = null
            }
        }
    }

    /** Cancels the running link download; the downloader deletes the partial file. */
    fun cancelLink() {
        val job = linkJob ?: return
        if (job.isActive) {
            job.cancel()
            messageChannel.trySend("Download cancelled.")
        }
        _linkProgress.value = null
    }

    private suspend fun messageFor(result: ImportResult): String = when (result) {
        is ImportResult.Imported -> "Added ${mapRepository.get(result.id)?.title ?: "the map"}"
        is ImportResult.Duplicate -> "Already in your maps"
        ImportResult.NotGeoreferenced -> ImportResult.NotGeoreferenced.MESSAGE
        is ImportResult.Unsupported -> result.reason
        is ImportResult.Failed -> result.message
    }

    fun rename(id: String, title: String) {
        viewModelScope.launch {
            if (!mapRepository.rename(id, title)) {
                messageChannel.send("The map was renamed, but its PDF could not be.")
            }
        }
    }

    fun delete(id: String, deleteFile: Boolean) {
        viewModelScope.launch {
            if (!mapRepository.delete(id, deleteFile)) {
                messageChannel.send("The map was removed, but its PDF could not be deleted.")
            }
        }
    }

    /**
     * Scans a QR code with [activity] (used only for this call) and acts on it: a map link is
     * imported like [importLink]; plain text is returned for the screen to show. Returns null
     * when the scan was cancelled, failed (reported in the snackbar) or started an import.
     */
    suspend fun scanQrCode(activity: Activity): String? {
        val raw = try {
            QrScanner.scan(activity)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ScannerUnavailableException) {
            messageChannel.send(e.message ?: "The QR scanner is not available.")
            return null
        } catch (_: Exception) {
            messageChannel.send("The QR scanner failed.")
            return null
        } ?: return null
        return when (val payload = QrPayload.parse(raw)) {
            is QrPayload.MapUrl -> {
                importLink(payload.url)
                null
            }
            is QrPayload.Text -> payload.text
        }
    }

    /** Shows [message] in the snackbar. */
    fun showMessage(message: String) {
        messageChannel.trySend(message)
    }

    /** The thumbnail file of a READY map: its last page-pyramid level, which is a single tile. */
    fun thumbnailFile(map: MapEntity): File? {
        if (map.pageLevels <= 0) return null
        return File(mapRepository.mapDir(map.id), "page/L${map.pageLevels - 1}/0_0.webp")
    }

    /** Hides map [id] from quilting, or shows it again. */
    fun setHidden(id: String, hidden: Boolean) {
        val sha = items.value?.firstOrNull { it.map.id == id }?.map?.sha256 ?: return
        viewModelScope.launch {
            settingsRepository.update { s ->
                s.copy(hiddenMaps = if (hidden) (s.hiddenMaps + sha).distinct() else s.hiddenMaps - sha)
            }
        }
    }

    /**
     * Saves the map list's new order, top first, after a drag: [ids] are map ids. Maps not in
     * [ids] keep their place after them.
     */
    fun reorder(ids: List<String>) {
        val shown = items.value ?: return
        val byId = shown.associate { it.map.id to it.map.sha256 }
        val moved = ids.mapNotNull { byId[it] }
        val rest = shown.map { it.map.sha256 }.filter { it !in moved }
        viewModelScope.launch {
            settingsRepository.update { it.copy(mapOrder = (moved + rest).distinct()) }
        }
    }

    fun setSort(sort: MapSort) {
        viewModelScope.launch { settingsRepository.update { it.copy(mapSort = sort) } }
    }

    fun setQuery(query: String) {
        _query.value = query
    }

    private fun contains(map: MapEntity, here: LatLon): Boolean {
        val geo = geoOf(map) ?: return false
        return runCatching { geo.contains(here) }.getOrDefault(false)
    }

    private fun footprintOf(map: MapEntity): List<LatLon>? =
        geoOf(map)?.let { geo -> runCatching { geo.footprint() }.getOrNull() }

    private fun geoOf(map: MapEntity): GeoReference? =
        synchronized(georefCache) {
            val cached = georefCache[map.id]
            if (cached != null && cached.first == map.georefJson) {
                cached.second
            } else {
                val parsed = runCatching { json.decodeFromString(GeoReference.serializer(), map.georefJson) }.getOrNull()
                georefCache[map.id] = map.georefJson to parsed
                parsed
            }
        }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as PortolanApplication
                val container = app.container
                MapListViewModel(
                    mapRepository = container.mapRepository,
                    mapImporter = container.mapImporter,
                    settingsRepository = container.settingsRepository,
                    linkDownloader = LinkDownloader(app.cacheDir),
                    folderScanner = container.folderScanner,
                    lastLocation = { lastKnownLocation(app) },
                )
            }
        }

        /** Reads the fused last location once, only if location permission is already granted. */
        private suspend fun lastKnownLocation(app: Application): LatLon? {
            val granted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                .any { ContextCompat.checkSelfPermission(app, it) == PackageManager.PERMISSION_GRANTED }
            if (!granted) return null
            @Suppress("MissingPermission")
            val loc = LocationServices.getFusedLocationProviderClient(app).lastLocation.await() ?: return null
            return LatLon(loc.latitude, loc.longitude)
        }
    }
}
