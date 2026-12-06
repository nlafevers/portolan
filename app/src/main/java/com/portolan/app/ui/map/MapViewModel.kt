package com.portolan.app.ui.map

import android.location.Location
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.portolan.app.PortolanApplication
import com.portolan.app.data.AndroidDeclination
import com.portolan.app.data.DeclinationProvider
import com.portolan.app.data.MapRepository
import com.portolan.app.data.db.MapEntity
import com.portolan.app.data.db.RenderState
import com.portolan.app.data.render.PageRenderer
import com.portolan.app.data.location.LocationRepository
import com.portolan.app.data.settings.CoordinateFormat
import com.portolan.app.data.settings.Settings
import com.portolan.app.data.settings.SettingsRepository
import com.portolan.app.domain.geo.GeoReference
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.geo.PagePoint
import com.portolan.app.domain.maps.MapOrder
import com.portolan.app.domain.nav.CogSmoother
import com.portolan.app.domain.nav.CourseOverGround
import com.portolan.app.domain.tiles.Quilt
import com.portolan.app.domain.tiles.TileMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** What the map screen shows. */
sealed interface MapUiState {
    data object Loading : MapUiState

    /** The map is gone, or cannot be shown; [message] says why. */
    data class Unavailable(val title: String, val message: String) : MapUiState

    /** The map is still being rendered; [progress] is 0..1. */
    data class Rendering(val title: String, val progress: Float) : MapUiState

    data class Ready(
        val title: String,
        val layer: MapLayerSpec,
        /** The map footprint's bounding box, for the first camera fit. */
        val extent: GeoBounds,
        /** The neatline corners in WGS 84, for the off-map arrow. */
        val footprint: List<LatLon>,
        val minZoom: Int,
        val maxZoom: Int,
    ) : MapUiState
}

/**
 * A READY map that can be quilted with the opened one: its title, raster, footprint, and place in
 * the user's map order (0 = top of the map list).
 */
data class QuiltLayer(
    val title: String,
    val layer: MapLayerSpec,
    val footprint: List<LatLon>,
    val rank: Int = 0,
)

class MapViewModel(
    /** The map this screen was opened on (the route's id); see [openedId] for the one shown on top. */
    val mapId: String,
    private val mapRepository: MapRepository,
    private val settingsRepository: SettingsRepository,
    private val locationRepository: LocationRepository,
    /** The tile server's base URL (`http://127.0.0.1:<port>`); starts the server. Called off the main thread. */
    private val tileBaseUrl: () -> String,
    private val declinationProvider: DeclinationProvider = AndroidDeclination,
) : ViewModel() {

    @Volatile
    private var baseUrl: String? = null
    private var lastOpenedId: String? = null

    private val _openedId = MutableStateFlow(mapId)

    /** The opened map: the one on top, in the title bar and in [state]. Starts as [mapId]. */
    val openedId: StateFlow<String> = _openedId.asStateFlow()

    /** Makes map [id] the opened one, for "Switch to <title>"; the camera stays where it is. */
    fun openMap(id: String) {
        _openedId.value = id
    }

    /** The camera when the map view was last taken down, or null before the first fit. */
    var camera: CameraState? = null

    /** True once this visit has asked for the location permission, so it asks only once. */
    var permissionAsked = false

    private val _fix = MutableStateFlow<Location?>(null)

    /** The latest position fix, or null before the first. */
    val fix: StateFlow<Location?> = _fix.asStateFlow()

    private val cogSmoother = CogSmoother()
    private val _course = MutableStateFlow<CourseOverGround?>(null)

    /**
     * Speed and course over ground smoothed over the last 5 fixes (see [CogSmoother]); null before
     * the first fix of the current tracking run.
     */
    val course: StateFlow<CourseOverGround?> = _course.asStateFlow()

    private val _follow = MutableStateFlow(false)

    /** True while the camera follows the position; any user pan turns it off. */
    val follow: StateFlow<Boolean> = _follow.asStateFlow()

    fun setFollow(on: Boolean) {
        _follow.value = on
    }

    /** Whether the screen stays on while the map is visible (setting). */
    val keepScreenOn: StateFlow<Boolean> = settingsRepository.settings.map { it.keepScreenOn }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** The current settings, for the HUD's units and coordinate format. */
    val settings: StateFlow<Settings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings())

    /**
     * Magnetic declination (degrees, east positive) at the latest fix, for `°M` bearings; null
     * before the first fix.
     */
    val declinationDeg: StateFlow<Double?> = _fix
        .map { f -> f?.let { declinationProvider.declinationDeg(LatLon(it.latitude, it.longitude), it.time) } }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Moves the Land coordinate format on to the next one (UTM → MGRS → decimal → DMS → UTM). */
    fun cycleCoordinateFormat() {
        viewModelScope.launch {
            settingsRepository.update {
                val all = CoordinateFormat.entries
                it.copy(landCoordinateFormat = all[(it.landCoordinateFormat.ordinal + 1) % all.size])
            }
        }
    }

    private val gpsIntervalMs: Flow<Long> = settingsRepository.settings
        .map { it.gpsIntervalS.coerceAtLeast(1) * 1_000L }
        .distinctUntilChanged()

    /**
     * Position fixes at the settings' GPS interval, also kept in [fix]. Collect only while the
     * location permission is granted and the screen is started.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun trackPosition(): Flow<Location> = gpsIntervalMs
        .flatMapLatest { intervalMs ->
            locationRepository.locations(intervalMs).onStart {
                // A new run (screen restart, interval change) must not average in old fixes.
                cogSmoother.reset()
                _course.value = null
            }
        }
        .onEach {
            _fix.value = it
            _course.value = cogSmoother.add(
                speedMps = if (it.hasSpeed()) it.speed.toDouble() else null,
                bearingDeg = if (it.hasBearing()) it.bearing.toDouble() else null,
            )
        }

    private val crop: Flow<Boolean> = settingsRepository.settings.map { it.crop }.distinctUntilChanged()

    private val mapOrder: Flow<List<String>> = settingsRepository.settings.map { it.mapOrder }.distinctUntilChanged()

    private val hiddenMaps: Flow<Set<String>> =
        settingsRepository.settings.map { it.hiddenMaps.toSet() }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<MapUiState> = _openedId
        .flatMapLatest { id ->
            combine(
                mapRepository.maps.map { list -> list.firstOrNull { it.id == id } }.distinctUntilChanged(),
                crop,
            ) { map, crop -> id to stateFor(map, crop) }
        }
        .onEach { (id, s) -> if (s is MapUiState.Ready || s is MapUiState.Unavailable) markOpened(id) }
        .map { it.second }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MapUiState.Loading)

    /**
     * Every READY, not hidden map whose georeferencing can be read, in the user's map order, for
     * quilting and the switch offer. Only changes when a map becomes ready, changes or goes, or
     * the order or hidden maps change, not on render progress.
     */
    val quiltMaps: StateFlow<List<QuiltLayer>> = combine(
        combine(mapRepository.maps, mapOrder, hiddenMaps) { list, order, hidden ->
            MapOrder.arrange(list.filter { it.renderState == RenderState.READY && it.sha256 !in hidden }, order) {
                it.sha256
            }
        }.distinctUntilChanged { a, b -> a.map(::quiltKey) == b.map(::quiltKey) },
        crop,
    ) { maps, crop ->
        maps.mapIndexedNotNull { rank, map -> quiltLayerFor(map, crop)?.copy(rank = rank) }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The map to offer with "Switch to <title>": while the position is off the opened map and on
     * another READY map, the largest-scale such map; otherwise null.
     */
    val switchOffer: StateFlow<QuiltLayer?> = combine(_fix, quiltMaps, _openedId) { f, maps, opened ->
        f ?: return@combine null
        val id = Quilt.switchTarget(
            maps.map { Quilt.Sheet(it.layer.id, it.footprint) },
            opened,
            LatLon(f.latitude, f.longitude),
        )
        maps.firstOrNull { it.layer.id == id }
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun quiltKey(m: MapEntity) = listOf(m.id, m.title, m.georefJson, m.level0Scale)

    private suspend fun quiltLayerFor(map: MapEntity, crop: Boolean): QuiltLayer? {
        val geo = runCatching { json.decodeFromString(GeoReference.serializer(), map.georefJson) }.getOrNull()
            ?: return null
        val footprint = geo.footprint()
        if (footprint.size < 3) return null
        val url = baseUrl ?: withContext(Dispatchers.IO) { tileBaseUrl() }.also { baseUrl = it }
        val minZoom = TileMath.minZoomFor(geo)
        // MapLibre requests no tile outside the source bounds, so without cropping they must
        // cover the whole page, collar included, not just the neatline.
        val drawn = if (crop) footprint else pageOutline(geo, map.cropBoxJson) ?: footprint
        return QuiltLayer(
            title = map.title,
            layer = MapLayerSpec(
                id = map.id,
                tileUrl = tileUrl(url, map.id, crop),
                bounds = GeoBounds(
                    west = drawn.minOf { it.lon },
                    south = drawn.minOf { it.lat },
                    east = drawn.maxOf { it.lon },
                    north = drawn.maxOf { it.lat },
                ),
                minZoom = minZoom,
                maxZoom = TileMath.maxZoomFor(geo, map.level0Scale).coerceAtLeast(minZoom),
            ),
            footprint = footprint,
        )
    }

    /** The crop box's edges in WGS 84, sampled along each edge; null when it can't be read. */
    private fun pageOutline(geo: GeoReference, cropBoxJson: String): List<LatLon>? = runCatching {
        val c = PageRenderer.parseCropBox(cropBoxJson)
        val ring = listOf(PagePoint(c[0], c[1]), PagePoint(c[2], c[1]), PagePoint(c[2], c[3]), PagePoint(c[0], c[3]))
        ring.indices.flatMap { i ->
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            (0 until OUTLINE_SAMPLES).map { s ->
                val t = s.toDouble() / OUTLINE_SAMPLES
                geo.pageToLatLon(PagePoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
            }
        }.takeIf { pts -> pts.all { it.lat.isFinite() && it.lon.isFinite() } }
    }.getOrNull()

    private suspend fun stateFor(map: MapEntity?, crop: Boolean): MapUiState {
        if (map == null) return MapUiState.Unavailable("Map", "This map is no longer in the library.")
        return when (map.renderState) {
            RenderState.PENDING, RenderState.RENDERING -> MapUiState.Rendering(map.title, map.renderProgress)
            RenderState.FAILED -> MapUiState.Unavailable(map.title, map.error ?: "This map could not be rendered.")
            RenderState.READY -> withContext(Dispatchers.Default) {
                val q = quiltLayerFor(map, crop)
                    ?: return@withContext MapUiState.Unavailable(map.title, "This map's georeferencing could not be read.")
                MapUiState.Ready(
                    title = map.title,
                    layer = q.layer,
                    extent = q.layer.bounds,
                    footprint = q.footprint,
                    minZoom = q.layer.minZoom,
                    maxZoom = q.layer.maxZoom,
                )
            }
        }
    }

    /**
     * Sets map [id]'s `lastOpenedMs` once each time it becomes the opened map. Waits until the map
     * is not being rendered, because the renderer writes whole rows and must not have its state
     * overwritten by this one.
     */
    private fun markOpened(id: String) {
        if (lastOpenedId == id) return
        lastOpenedId = id
        viewModelScope.launch {
            val current = mapRepository.get(id) ?: return@launch
            if (current.renderState == RenderState.PENDING || current.renderState == RenderState.RENDERING) {
                if (lastOpenedId == id) lastOpenedId = null
                return@launch
            }
            mapRepository.update(current.copy(lastOpenedMs = System.currentTimeMillis()))
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private const val OUTLINE_SAMPLES = 8

        /** `<base>/tiles/<id>/<crop>/{z}/{x}/{y}.png`, the tile server's URL template. */
        fun tileUrl(baseUrl: String, id: String, crop: Boolean): String =
            "$baseUrl/tiles/$id/${if (crop) 1 else 0}/{z}/{x}/{y}.png"

        /** Builds a [MapViewModel] for the `id` argument of the `map/{id}` route. */
        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as PortolanApplication
                val handle: SavedStateHandle = createSavedStateHandle()
                val container = app.container
                MapViewModel(
                    mapId = checkNotNull(handle.get<String>("id")) { "map/{id} needs an id" },
                    mapRepository = container.mapRepository,
                    settingsRepository = container.settingsRepository,
                    locationRepository = LocationRepository(app),
                    tileBaseUrl = { container.tileServer.baseUrl },
                    declinationProvider = container.declinationProvider,
                )
            }
        }
    }
}
