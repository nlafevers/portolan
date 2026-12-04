package com.portolan.app.ui.maps

import android.Manifest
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
import com.portolan.app.data.importer.MapImporter
import com.portolan.app.data.settings.SettingsRepository
import com.portolan.app.domain.geo.GeoReference
import com.portolan.app.domain.geo.LatLon
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.Json

/** One row of the map list. */
data class MapListItem(val map: MapEntity, val youAreHere: Boolean)

class MapListViewModel(
    private val mapRepository: MapRepository,
    private val mapImporter: MapImporter,
    private val settingsRepository: SettingsRepository,
    /** The last known location, or null when unknown or not permitted. Called once. */
    private val lastLocation: suspend () -> LatLon?,
) : ViewModel() {

    private val location = MutableStateFlow<LatLon?>(null)
    private val georefCache = HashMap<String, Pair<String, GeoReference?>>()
    private val messageChannel = Channel<String>(Channel.BUFFERED)

    /** One-off sentences for the snackbar. */
    val messages: Flow<String> = messageChannel.receiveAsFlow()

    /** Maps in display order; null until the first load. */
    val items: StateFlow<List<MapListItem>?> =
        combine(mapRepository.maps, location) { maps, here -> sort(maps, here) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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
    }

    /** Imports a PDF from a share, a view intent or the file picker, and reports the result. */
    fun importUri(uri: Uri) {
        viewModelScope.launch {
            val message = when (val result = mapImporter.importExternal(uri, null)) {
                is ImportResult.Imported -> "Added ${mapRepository.get(result.id)?.title ?: "the map"}"
                is ImportResult.Duplicate -> "Already in your maps"
                ImportResult.NotGeoreferenced -> ImportResult.NotGeoreferenced.MESSAGE
                is ImportResult.Unsupported -> result.reason
                is ImportResult.Failed -> result.message
            }
            messageChannel.send(message)
        }
    }

    /** Imports a PDF from a web link. A stub until link downloads are added. */
    @Suppress("UNUSED_PARAMETER")
    fun importLink(url: String) {
        messageChannel.trySend("Links are not set up yet")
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

    /** Shows [message] in the snackbar. */
    fun showMessage(message: String) {
        messageChannel.trySend(message)
    }

    /** The thumbnail file of a READY map: its last page-pyramid level, which is a single tile. */
    fun thumbnailFile(map: MapEntity): File? {
        if (map.pageLevels <= 0) return null
        return File(mapRepository.mapDir(map.id), "page/L${map.pageLevels - 1}/0_0.webp")
    }

    private fun sort(maps: List<MapEntity>, here: LatLon?): List<MapListItem> {
        val items = maps.map { MapListItem(it, here != null && contains(it, here)) }
        return items.sortedWith(
            compareByDescending<MapListItem> { it.youAreHere }
                .thenByDescending { it.map.lastOpenedMs ?: Long.MIN_VALUE }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.map.title },
        )
    }

    private fun contains(map: MapEntity, here: LatLon): Boolean {
        val geo = synchronized(georefCache) {
            val cached = georefCache[map.id]
            if (cached != null && cached.first == map.georefJson) {
                cached.second
            } else {
                val parsed = runCatching { json.decodeFromString(GeoReference.serializer(), map.georefJson) }.getOrNull()
                georefCache[map.id] = map.georefJson to parsed
                parsed
            }
        } ?: return false
        return runCatching { geo.contains(here) }.getOrDefault(false)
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
