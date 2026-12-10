package com.portolan.app.ui.map

import android.content.Context
import android.graphics.RectF
import android.os.Bundle
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.nav.CogVector
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.backgroundColor
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.rasterBrightnessMax
import org.maplibre.android.style.layers.PropertyFactory.rasterSaturation
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.cos
import kotlin.math.pow

/** A box in WGS 84 degrees. */
data class GeoBounds(val west: Double, val south: Double, val east: Double, val north: Double)

/** A camera position: centre, zoom and bearing (degrees clockwise from north). */
data class CameraState(val lat: Double, val lon: Double, val zoom: Double, val bearing: Double)

/**
 * The live position to draw: centre, horizontal accuracy in metres, and whether the fix is
 * [stale] (too old to trust, drawn grey).
 */
data class PositionMark(val lat: Double, val lon: Double, val accuracyM: Float, val stale: Boolean)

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
 * given to [showMaps]), then the overlays in the canonical order of [installOverlays]: GPX overlays,
 * saved track, recorded track, target, COG, position.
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
    private var position: PositionMark? = null
    private var target: Pair<Double, Double>? = null
    private var course: CogVector? = null
    private var track: List<LatLon> = emptyList()
    private var savedTrack: List<LatLon> = emptyList()
    private var overlays: List<String> = emptyList()
    private var nightMode: Boolean = false

    /** Called when the user starts panning the map with a gesture (not on programmatic moves). */
    var onUserPan: (() -> Unit)? = null

    /** Called whenever the camera moves or comes to rest, for UI drawn over the map. */
    var onCameraChange: (() -> Unit)? = null

    /** Called with (lat, lon) when the user taps the map itself (Compose controls take their own taps). */
    var onMapClick: ((Double, Double) -> Unit)? = null

    /**
     * Called with (name, lat, lon) when a tap lands on a GPX waypoint; such a tap does not reach
     * [onMapClick]. The name is empty when the waypoint has none.
     */
    var onWaypointClick: ((String, Double, Double) -> Unit)? = null

    private val touchSlopPx = WAYPOINT_HIT_DP * context.resources.displayMetrics.density

    init {
        MapLibre.getInstance(context.applicationContext)
        styleJson = context.assets.open(BLANK_STYLE).bufferedReader().use { it.readText() }
        // Texture mode draws the map into the normal view hierarchy instead of a SurfaceView, so
        // night mode's multiply-blended red filter over the activity tints the map instead of
        // covering it with a flat translucent red.
        mapView = MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true))
        mapView.onCreate(null as Bundle?)
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.isRotateGesturesEnabled = true
            m.uiSettings.isAttributionEnabled = false
            m.uiSettings.isLogoEnabled = false
            // MapLibre's compass appears when the map is rotated; tapping it turns north up. It
            // sits in the top-right corner, level with the off-map arrow on the left.
            val px = context.resources.displayMetrics.density
            m.uiSettings.setCompassMargins(
                (COMPASS_MARGIN_DP * px).toInt(), (COMPASS_TOP_DP * px).toInt(),
                (COMPASS_MARGIN_DP * px).toInt(), 0,
            )
            m.addOnCameraMoveListener {
                updateAccuracyRadius()
                onCameraChange?.invoke()
            }
            m.addOnCameraIdleListener { onCameraChange?.invoke() }
            m.addOnMapClickListener { point ->
                if (waypointAt(m, point)) return@addOnMapClickListener true
                val listener = onMapClick ?: return@addOnMapClickListener false
                listener(point.latitude, point.longitude)
                true
            }
            m.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                override fun onMoveBegin(detector: MoveGestureDetector) {
                    onUserPan?.invoke()
                }
                override fun onMove(detector: MoveGestureDetector) = Unit
                override fun onMoveEnd(detector: MoveGestureDetector) = Unit
            })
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

    /**
     * Dims and desaturates every map raster (`map-*`) and darkens the style background for night
     * use; the red tint itself is a Compose overlay over the whole activity.
     */
    fun setNightMode(enabled: Boolean) {
        if (nightMode == enabled) return
        nightMode = enabled
        style?.let { applyNightMode(it) }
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

    /**
     * Where ([lat], [lon]) falls in the map view, in view pixels from its top-left corner (it may
     * be outside the view), or null before the map is ready.
     */
    fun screenPoint(lat: Double, lon: Double): Pair<Float, Float>? {
        val m = map ?: return null
        if (mapView.width == 0 || mapView.height == 0) return null
        val p = m.projection.toScreenLocation(LatLng(lat, lon))
        return p.x to p.y
    }

    /** Moves the camera to [camera] without animation; cancels a pending [fitBounds]. */
    fun setCamera(camera: CameraState) {
        pendingFit = null
        pendingCamera = camera
        map?.let { applyCamera(it) }
    }

    /** Shows [mark] as the position dot and accuracy circle, or hides them when null. */
    fun showPosition(mark: PositionMark?) {
        position = mark
        style?.let { updatePosition(it) }
    }

    /**
     * Shows the range/bearing target at ([lat], [lon]) as a ring, with a straight line to it from
     * the position when there is one; null hides both.
     */
    fun showTarget(lat: Double?, lon: Double?) {
        target = if (lat != null && lon != null) lat to lon else null
        style?.let { updateTarget(it) }
    }

    /** Shows [vector] as the dashed COG line with its time ticks, or hides it when null. */
    fun showCourse(vector: CogVector?) {
        course = vector
        style?.let { updateCourse(it) }
    }

    /** Shows [points] as the orange line of the track being recorded; an empty list hides it. */
    fun showTrack(points: List<LatLon>) {
        track = points
        style?.let { updateTrack(it) }
    }

    /** Shows [points] as a saved track chosen in the track list; an empty list hides it. */
    fun showSavedTrack(points: List<LatLon>) {
        savedTrack = points
        style?.let { updateSavedTrack(it) }
    }

    /**
     * Shows the GPX overlays: each string is a GeoJSON FeatureCollection of lines and waypoints
     * (`OverlayEntity.geojson`), drawn purple. An empty list hides them all.
     */
    fun showOverlays(geojson: List<String>) {
        overlays = geojson
        style?.let { updateOverlays(it) }
    }

    /** Moves the camera to ([lat], [lon]) at once, keeping zoom and bearing. */
    fun jumpTo(lat: Double, lon: Double) {
        val m = map ?: return
        pendingFit = null
        m.moveCamera(CameraUpdateFactory.newLatLng(LatLng(lat, lon)))
    }

    /** Pans the camera to ([lat], [lon]) with a short animation, keeping zoom and bearing. */
    fun panTo(lat: Double, lon: Double) {
        val m = map ?: return
        pendingFit = null
        m.easeCamera(CameraUpdateFactory.newLatLng(LatLng(lat, lon)), PAN_MS)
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
        onUserPan = null
        onMapClick = null
        onWaypointClick = null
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
            applyNightMode(loaded)
            tryFit()
        }
    }

    /**
     * Brings the style's map rasters in line with [maps]: removes those no longer wanted or
     * changed, and adds the rest below every overlay layer, keeping the list's order.
     */
    private fun installMapLayers(style: Style) {
        if (installedMaps == maps) return
        // Keep every source that is still wanted unchanged: removing a source throws away its
        // tiles, and rebuilding every map on each change made switching maps slow (beta feedback).
        val plan = LayerPlan.of(installedMaps, maps)
        for (id in plan.dropSources) {
            style.removeLayer(layerId(id))
            style.removeSource(sourceId(id))
        }
        for (id in plan.detachLayers) style.removeLayer(layerId(id))
        // From the top down, each missing layer goes just below the one above it, or below the
        // overlays for the top map; layers already in place keep their (correct) relative order.
        val firstOverlay = OVERLAY_LAYERS.firstOrNull { style.getLayer(it) != null }
        var above: String? = firstOverlay
        for (spec in maps.asReversed()) {
            if (style.getSource(sourceId(spec.id)) == null) {
                val tileSet = TileSet(TILEJSON_VERSION, spec.tileUrl).apply {
                    setBounds(
                        spec.bounds.west.toFloat(), spec.bounds.south.toFloat(),
                        spec.bounds.east.toFloat(), spec.bounds.north.toFloat(),
                    )
                    setMinZoom(spec.minZoom.toFloat())
                    setMaxZoom(spec.maxZoom.toFloat())
                }
                style.addSource(RasterSource(sourceId(spec.id), tileSet, TILE_SIZE))
            }
            if (style.getLayer(layerId(spec.id)) == null) {
                val layer = RasterLayer(layerId(spec.id), sourceId(spec.id))
                val anchor = above
                if (anchor != null) style.addLayerBelow(layer, anchor) else style.addLayer(layer)
            }
            above = layerId(spec.id)
        }
        installedMaps = maps
        applyNightMode(style)
    }

    /** Sets the night or day paint on every map raster and on the background. */
    private fun applyNightMode(style: Style) {
        val brightnessMax = if (nightMode) NIGHT_BRIGHTNESS_MAX else 1f
        val saturation = if (nightMode) NIGHT_SATURATION else 0f
        for (layer in style.layers) {
            if (layer is RasterLayer && layer.id.startsWith(MAP_LAYER_PREFIX)) {
                layer.setProperties(rasterBrightnessMax(brightnessMax), rasterSaturation(saturation))
            }
        }
        style.getLayer(BACKGROUND_LAYER)?.setProperties(
            backgroundColor(if (nightMode) NIGHT_BACKGROUND else DAY_BACKGROUND),
        )
    }

    /**
     * Installs every overlay's sources and layers in the canonical order ([OVERLAY_LAYERS]), each
     * from the last data it was given, so a style reload never loses an overlay.
     */
    private fun installOverlays(style: Style) {
        // GPX overlays: purple lines, then waypoint circles. The lowest overlays.
        style.addSource(GeoJsonSource(GPX_SRC, FeatureCollection.fromFeatures(emptyList())))
        style.addLayer(
            LineLayer(GPX_LINES, GPX_SRC).withProperties(
                lineColor(OVERLAY_PURPLE),
                lineWidth(GPX_LINE_WIDTH),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
            ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString"))),
        )
        style.addLayer(
            CircleLayer(GPX_WAYPOINTS, GPX_SRC).withProperties(
                circleColor(OVERLAY_PURPLE),
                circleRadius(WAYPOINT_RADIUS),
                circleStrokeColor(DOT_STROKE),
                circleStrokeWidth(WAYPOINT_STROKE),
            ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point"))),
        )
        updateOverlays(style)
        // A saved track chosen in the track list, under the track being recorded.
        style.addSource(GeoJsonSource(SAVED_TRACK_SRC, FeatureCollection.fromFeatures(emptyList())))
        style.addLayer(
            LineLayer(SAVED_TRACK_LINE, SAVED_TRACK_SRC).withProperties(
                lineColor(SAVED_TRACK_BROWN),
                lineWidth(TRACK_LINE_WIDTH),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        updateSavedTrack(style)
        // The track being recorded: under the target, COG and position draw over it.
        style.addSource(GeoJsonSource(TRACK_SRC, FeatureCollection.fromFeatures(emptyList())))
        style.addLayer(
            LineLayer(TRACK_LINE, TRACK_SRC).withProperties(
                lineColor(TRACK_ORANGE),
                lineWidth(TRACK_LINE_WIDTH),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        updateTrack(style)
        // Range/bearing target: the line from the position, then the ring. Below the position.
        style.addSource(GeoJsonSource(TARGET_LINE_SRC, FeatureCollection.fromFeatures(emptyList())))
        style.addSource(GeoJsonSource(TARGET_SRC, FeatureCollection.fromFeatures(emptyList())))
        style.addLayer(
            LineLayer(TARGET_LINE, TARGET_LINE_SRC).withProperties(
                lineColor(TARGET_MAGENTA),
                lineWidth(TARGET_LINE_WIDTH),
                lineCap(Property.LINE_CAP_ROUND),
            ),
        )
        style.addLayer(
            CircleLayer(TARGET_RING, TARGET_SRC).withProperties(
                circleRadius(TARGET_RING_RADIUS),
                circleOpacity(0f),
                circleStrokeColor(TARGET_MAGENTA),
                circleStrokeWidth(TARGET_RING_STROKE),
            ),
        )
        updateTarget(style)
        // Course over ground: dashed line, then the 5/15/30-minute ticks as small dots.
        style.addSource(GeoJsonSource(COG_LINE_SRC, FeatureCollection.fromFeatures(emptyList())))
        style.addSource(GeoJsonSource(COG_TICKS_SRC, FeatureCollection.fromFeatures(emptyList())))
        style.addLayer(
            LineLayer(COG_LINE, COG_LINE_SRC).withProperties(
                lineColor(POSITION_BLUE),
                lineWidth(COG_LINE_WIDTH),
                lineDasharray(arrayOf(2f, 2f)),
            ),
        )
        style.addLayer(
            CircleLayer(COG_TICKS, COG_TICKS_SRC).withProperties(
                circleColor(POSITION_BLUE),
                circleRadius(COG_TICK_RADIUS),
                circleStrokeColor(DOT_STROKE),
                circleStrokeWidth(COG_TICK_STROKE),
            ),
        )
        updateCourse(style)
        // Position: accuracy circle under the dot. Circle layers only, never a SymbolLayer.
        style.addSource(GeoJsonSource(POSITION_SRC, FeatureCollection.fromFeatures(emptyList())))
        style.addLayer(
            CircleLayer(POSITION_ACCURACY, POSITION_SRC).withProperties(
                circleColor(POSITION_BLUE),
                circleOpacity(ACCURACY_OPACITY),
                circleRadius(0f),
            ),
        )
        style.addLayer(
            CircleLayer(POSITION_DOT, POSITION_SRC).withProperties(
                circleColor(POSITION_BLUE),
                circleRadius(DOT_RADIUS),
                circleStrokeColor(DOT_STROKE),
                circleStrokeWidth(DOT_STROKE_WIDTH),
            ),
        )
        updatePosition(style)
    }

    /** Redraws the target ring and its line from the current position and target. */
    private fun updateTarget(style: Style) {
        val ring = style.getSourceAs<GeoJsonSource>(TARGET_SRC) ?: return
        val line = style.getSourceAs<GeoJsonSource>(TARGET_LINE_SRC) ?: return
        val t = target
        if (t == null) {
            ring.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            line.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            return
        }
        ring.setGeoJson(Point.fromLngLat(t.second, t.first))
        val p = position
        if (p == null) {
            line.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        } else {
            line.setGeoJson(
                LineString.fromLngLats(listOf(Point.fromLngLat(p.lon, p.lat), Point.fromLngLat(t.second, t.first))),
            )
        }
    }

    private fun updateTrack(style: Style) {
        val source = style.getSourceAs<GeoJsonSource>(TRACK_SRC) ?: return
        val points = track
        if (points.size < 2) {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            return
        }
        source.setGeoJson(LineString.fromLngLats(points.map { Point.fromLngLat(it.lon, it.lat) }))
    }

    private fun updateSavedTrack(style: Style) {
        val source = style.getSourceAs<GeoJsonSource>(SAVED_TRACK_SRC) ?: return
        val points = savedTrack
        if (points.size < 2) {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            return
        }
        source.setGeoJson(LineString.fromLngLats(points.map { Point.fromLngLat(it.lon, it.lat) }))
    }

    private fun updateOverlays(style: Style) {
        val source = style.getSourceAs<GeoJsonSource>(GPX_SRC) ?: return
        val features = overlays.flatMap { json ->
            runCatching { FeatureCollection.fromJson(json).features().orEmpty() }.getOrDefault(emptyList())
        }
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    /** Reports a tap on a GPX waypoint to [onWaypointClick]; returns whether there was one. */
    private fun waypointAt(m: MapLibreMap, point: LatLng): Boolean {
        val listener = onWaypointClick ?: return false
        if (overlays.isEmpty()) return false
        val p = m.projection.toScreenLocation(point)
        val box = RectF(p.x - touchSlopPx, p.y - touchSlopPx, p.x + touchSlopPx, p.y + touchSlopPx)
        val hit = m.queryRenderedFeatures(box, GPX_WAYPOINTS).firstOrNull() ?: return false
        val geometry = hit.geometry() as? Point ?: return false
        val name = if (hit.hasNonNullValueForProperty("name")) hit.getStringProperty("name") else ""
        listener(name, geometry.latitude(), geometry.longitude())
        return true
    }

    private fun updateCourse(style: Style) {
        val line = style.getSourceAs<GeoJsonSource>(COG_LINE_SRC) ?: return
        val ticks = style.getSourceAs<GeoJsonSource>(COG_TICKS_SRC) ?: return
        val v = course
        if (v == null) {
            line.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            ticks.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            return
        }
        line.setGeoJson(LineString.fromLngLats(v.line.map { Point.fromLngLat(it.lon, it.lat) }))
        ticks.setGeoJson(
            FeatureCollection.fromFeatures(v.ticks.map { Feature.fromGeometry(Point.fromLngLat(it.point.lon, it.point.lat)) }),
        )
    }

    private fun updatePosition(style: Style) {
        updateTarget(style)
        val source = style.getSourceAs<GeoJsonSource>(POSITION_SRC) ?: return
        val p = position
        if (p == null) {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            return
        }
        source.setGeoJson(Point.fromLngLat(p.lon, p.lat))
        style.getLayerAs<CircleLayer>(POSITION_DOT)
            ?.setProperties(circleColor(if (p.stale) STALE_GREY else POSITION_BLUE))
        updateAccuracyRadius()
    }

    /**
     * Sizes the accuracy circle: accuracy metres ÷ metres per pixel at the camera's zoom
     * (78271.517 × cos(latitude) ÷ 2^zoom, MapLibre's 512-pixel world). Runs on every camera
     * move and every fix.
     */
    private fun updateAccuracyRadius() {
        val m = map ?: return
        val s = style ?: return
        val p = position ?: return
        val layer = s.getLayerAs<CircleLayer>(POSITION_ACCURACY) ?: return
        val metresPerPixel = 78271.517 * cos(Math.toRadians(p.lat)) / 2.0.pow(m.cameraPosition.zoom)
        val radius = if (metresPerPixel > 0) p.accuracyM / metresPerPixel else 0.0
        layer.setProperties(circleRadius(radius.coerceIn(0.0, MAX_ACCURACY_PX).toFloat()))
    }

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
        private const val PAN_MS = 500

        private const val POSITION_SRC = "position-src"
        private const val POSITION_ACCURACY = "position-accuracy"
        private const val POSITION_DOT = "position-dot"
        private const val POSITION_BLUE = "#1A73E8"
        private const val STALE_GREY = "#9E9E9E"
        private const val DOT_STROKE = "#FFFFFF"
        private const val DOT_RADIUS = 7f
        private const val DOT_STROKE_WIDTH = 2f
        private const val ACCURACY_OPACITY = 0.15f
        private const val MAX_ACCURACY_PX = 5000.0

        private const val TARGET_SRC = "target-src"
        private const val TARGET_LINE_SRC = "target-line-src"
        private const val TARGET_LINE = "target-line"
        private const val TARGET_RING = "target-ring"
        private const val TARGET_MAGENTA = "#D81B60"
        private const val TARGET_LINE_WIDTH = 3f
        private const val TARGET_RING_RADIUS = 10f
        private const val TARGET_RING_STROKE = 3f

        private const val TRACK_SRC = "track-src"
        private const val TRACK_LINE = "track"
        private const val TRACK_ORANGE = "#F57C00"
        private const val TRACK_LINE_WIDTH = 4f

        private const val GPX_SRC = "gpx-src"
        private const val GPX_LINES = "gpx-lines"
        private const val GPX_WAYPOINTS = "gpx-waypoints"
        private const val OVERLAY_PURPLE = "#7B1FA2"
        private const val GPX_LINE_WIDTH = 3f
        private const val WAYPOINT_RADIUS = 6f
        private const val WAYPOINT_STROKE = 2f
        private const val WAYPOINT_HIT_DP = 16f

        private const val SAVED_TRACK_SRC = "saved-track-src"
        private const val SAVED_TRACK_LINE = "saved-track"
        private const val SAVED_TRACK_BROWN = "#8D4E00"

        private const val COG_LINE_SRC = "cog-line-src"
        private const val COG_TICKS_SRC = "cog-ticks-src"
        private const val COG_LINE = "cog-line"
        private const val COG_TICKS = "cog-ticks"
        private const val COG_LINE_WIDTH = 2f
        private const val COG_TICK_RADIUS = 3f
        private const val COG_TICK_STROKE = 1f

        /** Overlay layer ids, bottom to top. Map rasters always go below the first present one. */
        private val OVERLAY_LAYERS: List<String> = listOf(
            GPX_LINES, GPX_WAYPOINTS, SAVED_TRACK_LINE, TRACK_LINE, TARGET_LINE, TARGET_RING, COG_LINE, COG_TICKS, POSITION_ACCURACY, POSITION_DOT,
        )

        private const val MAP_LAYER_PREFIX = "map-"
        private const val BACKGROUND_LAYER = "background"
        private const val DAY_BACKGROUND = "#EDE9E0"
        private const val NIGHT_BACKGROUND = "#1A1A1A"
        private const val NIGHT_BRIGHTNESS_MAX = 0.6f
        private const val COMPASS_MARGIN_DP = 12f

        /** Level with the off-map arrow's row (8 dp margin, centred on a 36 dp pill). */
        private const val COMPASS_TOP_DP = 12f
        private const val NIGHT_SATURATION = -0.6f

        private fun sourceId(id: String) = "$MAP_LAYER_PREFIX$id-src"
        private fun layerId(id: String) = "$MAP_LAYER_PREFIX$id"
    }
}
