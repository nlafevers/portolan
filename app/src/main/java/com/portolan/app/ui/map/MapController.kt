package com.portolan.app.ui.map

import android.content.Context
import android.os.Bundle
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet

/** A box in WGS 84 degrees. */
data class GeoBounds(val west: Double, val south: Double, val east: Double, val north: Double)

/** A camera position: centre, zoom and bearing (degrees clockwise from north). */
data class CameraState(val lat: Double, val lon: Double, val zoom: Double, val bearing: Double)

/**
 * One map raster to show: XYZ tiles at [tileUrl] (with `{z}/{x}/{y}` placeholders, 256 px),
 * limited to [bounds] and zooms [minZoom]..[maxZoom].
 */
data class MapLayerSpec(
    val id: String,
    val tileUrl: String,
    val bounds: GeoBounds,
    val minZoom: Int,
    val maxZoom: Int,
)

/**
 * The only class that talks to MapLibre. It owns one [MapView] and keeps the state the map should
 * show (map rasters, camera limits, overlays) so that a style reload can install it again.
 *
 * Layer order, bottom to top: the style's background, the map rasters (`map-<id>`, in the order
 * given to [showMaps]), then the overlays in the canonical order of [installOverlays].
 */
class MapController(context: Context) {

    val mapView: MapView

    private var map: MapLibreMap? = null
    private var style: Style? = null
    private val styleJson: String
    private var maps: List<MapLayerSpec> = emptyList()
    private var installedMaps: List<MapLayerSpec> = emptyList()
    private var zoomRange: Pair<Double, Double>? = null
    private var pendingFit: Pair<GeoBounds, Int>? = null
    private var pendingCamera: CameraState? = null

    init {
        MapLibre.getInstance(context.applicationContext)
        styleJson = context.assets.open(BLANK_STYLE).bufferedReader().use { it.readText() }
        mapView = MapView(context)
        mapView.onCreate(null as Bundle?)
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.isRotateGesturesEnabled = true
            m.uiSettings.isAttributionEnabled = false
            m.uiSettings.isLogoEnabled = false
            zoomRange?.let { applyZoomRange(m, it) }
            applyCamera(m)
            loadStyle(m)
        }
    }

    /** Shows [list] as the map rasters, bottom to top, replacing whatever was shown before. */
    fun showMaps(list: List<MapLayerSpec>) {
        maps = list
        style?.let { installMapLayers(it) }
    }

    /** Limits the camera zoom to [min]..[max]. */
    fun setZoomRange(min: Double, max: Double) {
        zoomRange = min to max
        map?.let { applyZoomRange(it, min to max) }
    }

    /** Moves the camera, without animation, so that [bounds] fills the view less [paddingPx]. */
    fun fitBounds(bounds: GeoBounds, paddingPx: Int) {
        pendingFit = bounds to paddingPx
        tryFit()
    }

    /** The current camera, or null before the map is ready. */
    fun camera(): CameraState? {
        val m = map ?: return null
        val p = m.cameraPosition
        val target = p.target ?: return null
        return CameraState(target.latitude, target.longitude, p.zoom, p.bearing)
    }

    /** Moves the camera to [camera] without animation; cancels a pending [fitBounds]. */
    fun setCamera(camera: CameraState) {
        pendingFit = null
        pendingCamera = camera
        map?.let { applyCamera(it) }
    }

    private fun applyCamera(m: MapLibreMap) {
        val c = pendingCamera ?: return
        pendingCamera = null
        m.moveCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder().target(LatLng(c.lat, c.lon)).zoom(c.zoom).bearing(c.bearing).build(),
            ),
        )
    }

    // Lifecycle, forwarded from the screen's lifecycle owner.
    fun onStart() = mapView.onStart()
    fun onResume() = mapView.onResume()
    fun onPause() = mapView.onPause()
    fun onStop() = mapView.onStop()
    fun onLowMemory() = mapView.onLowMemory()
    fun onDestroy() {
        style = null
        map = null
        mapView.onDestroy()
    }

    /** Loads the blank style, then installs the map rasters and the overlays on it. */
    private fun loadStyle(m: MapLibreMap) {
        m.setStyle(Style.Builder().fromJson(styleJson)) { loaded ->
            style = loaded
            installedMaps = emptyList()
            installMapLayers(loaded)
            installOverlays(loaded)
            tryFit()
        }
    }

    /**
     * Brings the style's map rasters in line with [maps]: removes those no longer wanted or
     * changed, and adds the rest below every overlay layer, keeping the list's order.
     */
    private fun installMapLayers(style: Style) {
        if (installedMaps == maps) return
        for (spec in installedMaps) {
            style.removeLayer(layerId(spec.id))
            style.removeSource(sourceId(spec.id))
        }
        for (spec in maps) {
            val tileSet = TileSet(TILEJSON_VERSION, spec.tileUrl).apply {
                setBounds(
                    spec.bounds.west.toFloat(), spec.bounds.south.toFloat(),
                    spec.bounds.east.toFloat(), spec.bounds.north.toFloat(),
                )
                setMinZoom(spec.minZoom.toFloat())
                setMaxZoom(spec.maxZoom.toFloat())
            }
            style.addSource(RasterSource(sourceId(spec.id), tileSet, TILE_SIZE))
            val layer = RasterLayer(layerId(spec.id), sourceId(spec.id))
            val firstOverlay = OVERLAY_LAYERS.firstOrNull { style.getLayer(it) != null }
            if (firstOverlay != null) style.addLayerBelow(layer, firstOverlay) else style.addLayer(layer)
        }
        installedMaps = maps
    }

    /**
     * Installs every overlay's sources and layers in the canonical order ([OVERLAY_LAYERS]), each
     * from the last data it was given, so a style reload never loses an overlay. There are no
     * overlays yet; later steps add them here.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun installOverlays(style: Style) = Unit

    private fun applyZoomRange(m: MapLibreMap, range: Pair<Double, Double>) {
        m.setMinZoomPreference(range.first)
        m.setMaxZoomPreference(range.second)
    }

    private fun tryFit() {
        val m = map ?: return
        val (b, padding) = pendingFit ?: return
        if (mapView.width == 0 || mapView.height == 0) {
            mapView.post { tryFit() }
            return
        }
        pendingFit = null
        val bounds = LatLngBounds.Builder()
            .include(LatLng(b.south, b.west))
            .include(LatLng(b.north, b.east))
            .build()
        m.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, padding))
    }

    companion object {
        private const val BLANK_STYLE = "styles/blank.json"
        private const val TILEJSON_VERSION = "2.2.0"
        private const val TILE_SIZE = 256

        /** Overlay layer ids, bottom to top. Map rasters always go below the first present one. */
        private val OVERLAY_LAYERS: List<String> = emptyList()

        private fun sourceId(id: String) = "map-$id-src"
        private fun layerId(id: String) = "map-$id"
    }
}
