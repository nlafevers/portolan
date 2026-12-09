package com.portolan.app.ui.map

import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.portolan.app.PortolanApplication
import com.portolan.app.R
import com.portolan.app.data.location.LocationRepository
import com.portolan.app.data.settings.NorthReference
import com.portolan.app.data.settings.Profile
import com.portolan.app.data.settings.settingsDataStore
import com.portolan.app.data.track.TrackingService
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.nav.CogVector
import com.portolan.app.domain.nav.CoordinateFormat
import com.portolan.app.domain.tiles.Quilt
import com.portolan.app.ui.tracks.OverlayVisibility
import com.portolan.app.ui.tracks.TrackSelection
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** The `map/{id}` screen: one map on a MapLibre view, with a top bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    onBack: () -> Unit,
    onOpenSheet: (String) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenTracks: () -> Unit = {},
    viewModel: MapViewModel = viewModel(factory = MapViewModel.Factory),
) {
    val state by viewModel.state.collectAsState()
    val title = when (val s = state) {
        MapUiState.Loading -> ""
        is MapUiState.Unavailable -> s.title
        is MapUiState.Rendering -> s.title
        is MapUiState.Ready -> s.title
    }
    var menuOpen by remember { mutableStateOf(false) }
    val settings by viewModel.settings.collectAsState()
    val shownTrack by TrackSelection.shown.collectAsState()
    val scope = rememberCoroutineScope()
    val locked by TouchLock.locked.collectAsState()

    // The touch lock belongs to this screen: back does nothing while locked, and leaving the
    // screen for good (not a configuration change) releases the lock.
    BackHandler(enabled = locked) {}
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        onDispose { if (activity?.isChangingConfigurations != true) TouchLock.unlock() }
    }

    // Location permission: asked here, the first time a map opens in this visit (never from the
    // map list). Re-checked on every resume, in case it was granted in the system settings.
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var hasLocation by remember { mutableStateOf(LocationRepository.hasPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(RequestMultiplePermissions()) { grants ->
        hasLocation = grants.values.any { it } || LocationRepository.hasPermission(context)
    }
    val requestLocation = {
        permissionLauncher.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }
    LaunchedEffect(Unit) {
        if (!hasLocation && !viewModel.permissionAsked) {
            viewModel.permissionAsked = true
            requestLocation()
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hasLocation = LocationRepository.hasPermission(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Fixes flow only while permission is granted and the screen is started.
    LaunchedEffect(hasLocation, lifecycle) {
        if (!hasLocation) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                viewModel.trackPosition().collect { }
            } catch (_: SecurityException) {
                hasLocation = false
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More")
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                // Rain and pocket lock: every touch is ignored until unlocked.
                                DropdownMenuItem(
                                    text = { Text("Lock touch") },
                                    onClick = {
                                        menuOpen = false
                                        TouchLock.lock()
                                    },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_lock), contentDescription = null) },
                                )
                                DropdownMenuItem(
                                    text = { Text("Full sheet") },
                                    onClick = {
                                        menuOpen = false
                                        onOpenSheet(viewModel.openedId.value)
                                    },
                                )
                                // Switches the tile URL's crop value through the saved setting.
                                DropdownMenuItem(
                                    text = { Text("Crop to map edge") },
                                    onClick = {
                                        val crop = !settings.crop
                                        scope.launch {
                                            (context.applicationContext as PortolanApplication).container
                                                .settingsRepository.update { it.copy(crop = crop) }
                                        }
                                    },
                                    trailingIcon = { Checkbox(checked = settings.crop, onCheckedChange = null) },
                                )
                                // Red, dimmed field night mode; saved, and applied app-wide by MainActivity.
                                DropdownMenuItem(
                                    text = { Text("Night mode") },
                                    onClick = {
                                        val night = !settings.nightMode
                                        scope.launch {
                                            (context.applicationContext as PortolanApplication).container
                                                .settingsRepository.update { it.copy(nightMode = night) }
                                        }
                                    },
                                    trailingIcon = { Checkbox(checked = settings.nightMode, onCheckedChange = null) },
                                )
                                DropdownMenuItem(
                                    text = { Text("Tracks") },
                                    onClick = {
                                        menuOpen = false
                                        onOpenTracks()
                                    },
                                )
                                shownTrack?.let { t ->
                                    DropdownMenuItem(
                                        text = { Text("Hide ${t.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        onClick = {
                                            menuOpen = false
                                            TrackSelection.hide()
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Settings") },
                                    onClick = {
                                        menuOpen = false
                                        onOpenSettings()
                                    },
                                )
                            }
                        }
                    },
                )
            },
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                when (val s = state) {
                    MapUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    is MapUiState.Unavailable -> Message(s.message, Modifier.align(Alignment.Center))
                    is MapUiState.Rendering -> Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Preparing the map…")
                        LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.width(200.dp))
                    }
                    is MapUiState.Ready -> MapContent(s, viewModel, hasLocation, requestLocation)
                }
                if (!hasLocation) {
                    LocationRationale(onAllow = requestLocation, modifier = Modifier.align(Alignment.TopCenter))
                }
            }
        }
        // Over the whole screen, top bar included, so rain cannot reach the menu or back arrow.
        if (locked) TouchLockOverlay()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MapContent(
    state: MapUiState.Ready,
    viewModel: MapViewModel,
    hasLocation: Boolean,
    requestLocation: () -> Unit,
) {
    val context = LocalContext.current
    val controller = remember { MapController(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val paddingPx = with(LocalDensity.current) { FIT_PADDING.roundToPx() }
    val fix by viewModel.fix.collectAsState()
    val follow by viewModel.follow.collectAsState()
    val keepScreenOn by viewModel.keepScreenOn.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val declinationDeg by viewModel.declinationDeg.collectAsState()
    val course by viewModel.course.collectAsState()
    val scope = rememberCoroutineScope()
    val container = remember(context) { (context.applicationContext as PortolanApplication).container }
    val settingsRepository = container.settingsRepository
    val activeTrack by container.trackRecorder.active.collectAsState()
    val recording = activeTrack != null
    val shownTrack by TrackSelection.shown.collectAsState()
    val overlayRows by remember(container) { container.database.trackDao().observeOverlays() }
        .collectAsState(initial = emptyList())
    val hiddenOverlays by remember(context) { OverlayVisibility.hidden(context.settingsDataStore) }
        .collectAsState(initial = emptySet())
    // The GPX waypoint whose name is shown in the bottom sheet: (name, lat, lon).
    var waypoint by remember { mutableStateOf<Triple<String, Double, Double>?>(null) }
    // Recording runs in TrackingService. On Android 13+ the notification permission is asked
    // first; recording starts whatever the answer (the service runs without a visible
    // notification when it is refused).
    val notificationLauncher = rememberLauncherForActivityResult(RequestPermission()) {
        TrackingService.start(context)
    }
    val toggleRecording = {
        when {
            recording -> TrackingService.stop(context)
            !hasLocation -> requestLocation()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED ->
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> TrackingService.start(context)
        }
    }
    // The one-time safety banner, shown after the first ever switch to Marine.
    var marineBanner by rememberSaveable { mutableStateOf(false) }

    // Forward the lifecycle to the MapView, and take it down step by step when the screen leaves.
    DisposableEffect(lifecycle, controller, viewModel) {
        var current = Lifecycle.State.CREATED
        fun moveTo(target: Lifecycle.State) {
            while (current < target) {
                when (current) {
                    Lifecycle.State.CREATED -> controller.onStart().also { current = Lifecycle.State.STARTED }
                    else -> controller.onResume().also { current = Lifecycle.State.RESUMED }
                }
            }
            while (current > target) {
                when (current) {
                    Lifecycle.State.RESUMED -> controller.onPause().also { current = Lifecycle.State.STARTED }
                    else -> controller.onStop().also { current = Lifecycle.State.CREATED }
                }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME,
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP,
                -> moveTo(event.targetState)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            controller.camera()?.let { viewModel.camera = it }
            moveTo(Lifecycle.State.CREATED)
            controller.onDestroy()
        }
    }

    // Bumped on every camera move, for the off-map arrow and quilting.
    val cameraTick = remember { mutableIntStateOf(0) }
    DisposableEffect(controller) {
        controller.onCameraChange = { cameraTick.intValue++ }
        onDispose { controller.onCameraChange = null }
    }

    // Quilting: with the setting on, every READY map in view is drawn, re-chosen each time the
    // camera comes to rest (a short quiet spell after the last move); off, only the opened map.
    val quiltMaps by viewModel.quiltMaps.collectAsState()
    val density = LocalDensity.current.density
    // Set once, the first time a map higher in the map list covers part of the opened map.
    var coverHint by remember { mutableStateOf(false) }
    val coverHintShown by rememberUpdatedState(settings.coverHintShown)
    LaunchedEffect(controller, settings.quilting, quiltMaps, state.layer) {
        if (!settings.quilting) {
            controller.showMaps(listOf(state.layer))
            return@LaunchedEffect
        }
        var first = true
        snapshotFlow { cameraTick.intValue }.collectLatest {
            if (!first) delay(QUILT_IDLE_MS)
            first = false
            val layers = quiltFor(controller, quiltMaps, state.layer, density)
            controller.showMaps(layers)
            if (!coverHintShown && !coverHint) {
                val footprints = quiltMaps.associate { it.layer.id to it.footprint }
                val above = layers.dropWhile { it.id != state.layer.id }.drop(1)
                coverHint = above.any { layer ->
                    footprints[layer.id]?.let { Quilt.covers(it, state.footprint) } == true
                }
            }
        }
    }
    LaunchedEffect(controller, settings.nightMode) { controller.setNightMode(settings.nightMode) }
    // Showing the map together with a far-away position may need to zoom out past the map's
    // own minimum zoom; once asked for, that limit is lifted for this visit.
    var minZoomLifted by remember { mutableStateOf(false) }
    LaunchedEffect(controller, state.minZoom, state.maxZoom, minZoomLifted) {
        controller.setZoomRange(if (minZoomLifted) 0.0 else state.minZoom.toDouble(), state.maxZoom.toDouble())
    }
    LaunchedEffect(controller) {
        // Fit to the map on first show; afterwards (rotation, back from another screen) restore
        // the camera the user left.
        val saved = viewModel.camera
        if (saved != null) controller.setCamera(saved) else controller.fitBounds(state.extent, paddingPx)
    }

    // Any pan gesture turns follow mode off.
    DisposableEffect(controller, viewModel) {
        controller.onUserPan = { viewModel.setFollow(false) }
        onDispose { controller.onUserPan = null }
    }

    // The position dot greys out once the latest fix is older than STALE_MS, or two GPS intervals.
    val staleMs = maxOf(STALE_MS, 2 * LocationRepository.intervalMs(settings.gpsIntervalS))
    var stale by remember(fix, staleMs) { mutableStateOf(fix?.let { ageMs(it) > staleMs } ?: false) }
    LaunchedEffect(fix, staleMs) {
        val f = fix ?: return@LaunchedEffect
        val remaining = staleMs - ageMs(f)
        if (remaining > 0) delay(remaining)
        stale = true
    }
    LaunchedEffect(controller, fix, stale, hasLocation) {
        val f = fix?.takeIf { hasLocation }
        controller.showPosition(
            f?.let { PositionMark(it.latitude, it.longitude, if (it.hasAccuracy()) it.accuracy else 0f, stale) },
        )
    }
    // Course-over-ground vector from the live position; hidden when stale, slower than 0.5 m/s,
    // at GPS intervals too long for a meaningful course (15 s and 30 s), or in Land when the
    // course-line setting is off.
    // In Land, the course line can also be turned off in the settings.
    val courseAllowed = LocationRepository.showsCourse(settings.gpsIntervalS) &&
        (settings.profile == Profile.MARINE || settings.landCourseLine)
    LaunchedEffect(controller, fix, course, stale, hasLocation, courseAllowed) {
        val f = fix?.takeIf { hasLocation && !stale && courseAllowed }
        val sog = course?.sogMps
        val cog = course?.cogDeg
        controller.showCourse(
            if (f != null && sog != null && cog != null) CogVector.build(LatLon(f.latitude, f.longitude), cog, sog) else null,
        )
    }
    // The live line of the track being recorded, redrawn as each point is kept.
    LaunchedEffect(controller, activeTrack?.points) { controller.showTrack(activeTrack?.points.orEmpty()) }
    // GPX overlays switched on in the track list.
    LaunchedEffect(controller, overlayRows, hiddenOverlays) {
        controller.showOverlays(overlayRows.filter { it.id !in hiddenOverlays }.map { it.geojson })
    }
    DisposableEffect(controller) {
        controller.onWaypointClick = { name, lat, lon -> waypoint = Triple(name, lat, lon) }
        onDispose { controller.onWaypointClick = null }
    }
    // A saved track chosen in the track list; the camera fits it once, right after it was chosen.
    LaunchedEffect(controller, shownTrack) {
        val t = shownTrack
        controller.showSavedTrack(t?.points.orEmpty())
        if (t != null && TrackSelection.consumeFit()) {
            viewModel.setFollow(false)
            minZoomLifted = true
            controller.setZoomRange(0.0, state.maxZoom.toDouble())
            controller.fitBounds(
                GeoBounds(
                    west = t.points.minOf { it.lon },
                    south = t.points.minOf { it.lat },
                    east = t.points.maxOf { it.lon },
                    north = t.points.maxOf { it.lat },
                ),
                paddingPx,
            )
        }
    }
    LaunchedEffect(controller, fix, follow) {
        val f = fix ?: return@LaunchedEffect
        if (follow) controller.panTo(f.latitude, f.longitude)
    }
    // While touch-locked, follow mode is forced on, so the map keeps up with the position.
    val locked by TouchLock.locked.collectAsState()
    LaunchedEffect(locked, follow) { if (locked && !follow) viewModel.setFollow(true) }

    // Range/bearing target: a tap on the map sets or moves it (saved in settings); Clear removes it.
    val navTarget = settings.navTarget
    DisposableEffect(controller, settingsRepository) {
        controller.onMapClick = { lat, lon ->
            scope.launch { settingsRepository.update { it.copy(navTarget = LatLon(lat, lon)) } }
        }
        onDispose { controller.onMapClick = null }
    }
    LaunchedEffect(controller, navTarget) { controller.showTarget(navTarget?.lat, navTarget?.lon) }

    // "Switch to <title>" while the position is off the opened map and on another READY map. A
    // dismissed offer is not made again until the offered map changes; the camera never moves.
    val snackbarHostState = remember { SnackbarHostState() }
    val switchOffer by viewModel.switchOffer.collectAsState()
    var dismissedOffer by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(switchOffer?.layer?.id, dismissedOffer) {
        val offer = switchOffer?.takeIf { it.layer.id != dismissedOffer } ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = "Switch to ${offer.title}",
            actionLabel = "Switch",
            withDismissAction = true,
            duration = SnackbarDuration.Indefinite,
        )
        when (result) {
            SnackbarResult.ActionPerformed -> viewModel.openMap(offer.layer.id)
            SnackbarResult.Dismissed -> dismissedOffer = offer.layer.id
        }
    }

    // The one-time explanation of why the opened map is not on top.
    LaunchedEffect(coverHint) {
        if (!coverHint) return@LaunchedEffect
        settingsRepository.update { it.copy(coverHintShown = true) }
        snackbarHostState.showSnackbar(
            message = "Another map is drawn over this one. Reorder or hide maps in the map list.",
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
    }

    // Keep the screen on while the map is visible, when the setting asks for it.
    val view = LocalView.current
    DisposableEffect(view, keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    // The map above, the HUD strip below; the map's own overlays (off-map arrow, crosshair button)
    // stay inside the map's box, so the HUD never covers them.
    var targetPanelPx by remember { mutableIntStateOf(0) }
    val targetLift = with(LocalDensity.current) { (if (navTarget != null) targetPanelPx else 0).toDp() }
    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(factory = { controller.mapView }, modifier = Modifier.fillMaxSize())
            val position = fix?.takeIf { hasLocation }?.let { LatLon(it.latitude, it.longitude) }
            FloatingActionButton(
                onClick = {
                    if (!hasLocation) {
                        requestLocation()
                    } else {
                        // Pans now if there is a fix; otherwise on the first fix, through follow mode.
                        fix?.let { controller.panTo(it.latitude, it.longitude) }
                        viewModel.setFollow(true)
                    }
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = targetLift).padding(16.dp),
                containerColor = if (follow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                contentColor = if (follow) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            ) {
                Icon(painterResource(R.drawable.ic_crosshair), contentDescription = "Center on my position")
            }
            FloatingActionButton(
                onClick = toggleRecording,
                modifier = Modifier.align(Alignment.BottomStart).padding(bottom = targetLift).padding(16.dp),
                shape = CircleShape,
                containerColor = if (recording) RECORD_RED else MaterialTheme.colorScheme.surface,
                contentColor = if (recording) Color.White else RECORD_RED,
            ) {
                Icon(
                    painterResource(R.drawable.ic_record),
                    contentDescription = if (recording) "Stop recording the track" else "Record a track",
                )
            }
            // Above the two bottom buttons (16 dp margin + 56 dp button).
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp + targetLift),
            )
            Column(
                modifier = Modifier.align(Alignment.TopEnd).fillMaxWidth(),
                horizontalAlignment = Alignment.End,
            ) {
                if (marineBanner) MarineBanner(onDismiss = { marineBanner = false })
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Off the map, or the position off screen: an arrow in the top-left corner,
                    // clear of the body of the map (beta feedback).
                    Box(modifier = Modifier.weight(1f)) {
                        OffMapIndicator(
                            controller = controller,
                            position = position,
                            footprint = state.footprint,
                            cameraTick = cameraTick,
                            units = settings.unitSystem(),
                            onShowBoth = {
                                val p = position ?: return@OffMapIndicator
                                viewModel.setFollow(false)
                                minZoomLifted = true
                                controller.setZoomRange(0.0, state.maxZoom.toDouble())
                                val e = state.extent
                                controller.fitBounds(
                                    GeoBounds(
                                        west = minOf(e.west, p.lon),
                                        south = minOf(e.south, p.lat),
                                        east = maxOf(e.east, p.lon),
                                        north = maxOf(e.north, p.lat),
                                    ),
                                    paddingPx,
                                )
                            },
                            onShowPosition = {
                                val p = position ?: return@OffMapIndicator
                                controller.panTo(p.lat, p.lon)
                            },
                        )
                    }
                    MapChip(
                        label = if (settings.northReference == NorthReference.MAGNETIC) "°M" else "°T",
                        description = "North reference; tap to switch between true and magnetic",
                        onClick = {
                            scope.launch {
                                settingsRepository.update {
                                    it.copy(
                                        northReference = if (it.northReference == NorthReference.TRUE) {
                                            NorthReference.MAGNETIC
                                        } else {
                                            NorthReference.TRUE
                                        },
                                    )
                                }
                            }
                        },
                    )
                    MapChip(
                        label = settings.profile.name,
                        description = "Profile; tap to switch between Land and Marine",
                        onClick = {
                            scope.launch {
                                var firstMarine = false
                                settingsRepository.update {
                                    val toMarine = it.profile == Profile.LAND
                                    firstMarine = toMarine && !it.marineBannerShown
                                    it.copy(
                                        profile = if (toMarine) Profile.MARINE else Profile.LAND,
                                        marineBannerShown = it.marineBannerShown || toMarine,
                                    )
                                }
                                if (firstMarine) marineBanner = true
                            }
                        },
                    )
                }
            }
            // Range and bearing: an overlay at the bottom of the map, so setting a target never
            // resizes the map (beta feedback). The buttons above move up by its height instead.
            if (navTarget != null) {
                val f = fix?.takeIf { hasLocation }
                TargetPanel(
                    target = navTarget,
                    position = f?.let { LatLon(it.latitude, it.longitude) },
                    sogMps = course?.sogMps?.takeIf { f != null },
                    settings = settings,
                    declinationDeg = declinationDeg,
                    onClear = { scope.launch { settingsRepository.update { it.copy(navTarget = null) } } },
                    modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { targetPanelPx = it.height },
                )
            }
        }
        Hud(
            fix = fix,
            hasLocation = hasLocation,
            settings = settings,
            declinationDeg = declinationDeg,
            sogMps = course?.sogMps,
            cogDeg = course?.cogDeg,
            onCycleFormat = viewModel::cycleCoordinateFormat,
        )
    }

    // A tapped GPX waypoint's name, in a bottom sheet (the map has no text layers).
    waypoint?.let { (name, lat, lon) ->
        ModalBottomSheet(onDismissRequest = { waypoint = null }) {
            Column(modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
                Text(name.ifBlank { "Waypoint" }, style = MaterialTheme.typography.titleLarge)
                Text(
                    CoordinateFormat.format(LatLon(lat, lon), settings.coordinateStyle()),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/**
 * The map rasters to show for the current camera, bottom to top: the READY maps in view in
 * [Quilt.order] (the user's map order), with [opened] (the opened map's own layer) in its place,
 * or on top when it is not among [maps]. Only [opened] before the map view is ready.
 */
private fun quiltFor(
    controller: MapController,
    maps: List<QuiltLayer>,
    opened: MapLayerSpec,
    density: Float,
): List<MapLayerSpec> {
    val camera = controller.camera() ?: return listOf(opened)
    val view = controller.mapView
    if (view.width == 0 || view.height == 0) return listOf(opened)
    val bounds = Quilt.viewBounds(
        camera.lat, camera.lon, camera.zoom,
        view.width / density.toDouble(), view.height / density.toDouble(),
    )
    val byId = maps.associateBy { it.layer.id }
    val layers = Quilt.order(maps.map { Quilt.Sheet(it.layer.id, it.footprint, it.rank) }, opened.id, bounds)
        .mapNotNull { id -> if (id == opened.id) opened else byId[id]?.layer }
    return if (opened.id in byId) layers else layers + opened
}

/** A small chip over the map's top-right corner, readable on any map colour. */
@Composable
private fun MapChip(label: String, description: String, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.semantics { contentDescription = description },
        colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surface),
    )
}

/** The marine safety line, shown once: the first time the Marine profile is chosen. */
@Composable
private fun MarineBanner(onDismiss: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(MARINE_SAFETY_TEXT, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Dismiss") }
        }
    }
}

/** The safety statement from the design table's *Safety* row. */
const val MARINE_SAFETY_TEXT =
    "Portolan is a backup. It is not certified for navigation. Carry official charts and instruments."

/** The one-line reason for the location permission, with a button to ask again. */
@Composable
private fun LocationRationale(onAllow: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 3.dp, shadowElevation = 2.dp) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Allow location to see where you are on the map.",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onAllow) { Text("Allow") }
        }
    }
}

/** How long ago [fix] was taken, in milliseconds of elapsed real time. */
private fun ageMs(fix: Location): Long =
    (SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos) / 1_000_000

private const val STALE_MS = 10_000L

/** How long the camera must rest before the quilt is chosen again. */
private const val QUILT_IDLE_MS = 300L

/** The record button's red: the dot when idle, the whole button while recording. */
private val RECORD_RED = Color(0xFFD32F2F)

@Composable
private fun Message(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(24.dp), textAlign = TextAlign.Center)
}

private val FIT_PADDING = 24.dp
