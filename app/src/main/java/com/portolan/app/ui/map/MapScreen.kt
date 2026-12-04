package com.portolan.app.ui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel

/** The `map/{id}` screen: one map on a MapLibre view, with a top bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    onBack: () -> Unit,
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
                        // Entries arrive with later steps (night mode, full sheet, lock, ...).
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("More options coming soon") },
                                onClick = { menuOpen = false },
                                enabled = false,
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
                is MapUiState.Ready -> MapContent(s, viewModel)
            }
        }
    }
}

@Composable
private fun MapContent(state: MapUiState.Ready, viewModel: MapViewModel) {
    val context = LocalContext.current
    val controller = remember { MapController(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val paddingPx = with(LocalDensity.current) { FIT_PADDING.roundToPx() }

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

    LaunchedEffect(controller, state.layer) { controller.showMaps(listOf(state.layer)) }
    LaunchedEffect(controller, state.minZoom, state.maxZoom) {
        controller.setZoomRange(state.minZoom.toDouble(), state.maxZoom.toDouble())
    }
    LaunchedEffect(controller) {
        // Fit to the map on first show; afterwards (rotation, back from another screen) restore
        // the camera the user left.
        val saved = viewModel.camera
        if (saved != null) controller.setCamera(saved) else controller.fitBounds(state.extent, paddingPx)
    }

    AndroidView(factory = { controller.mapView }, modifier = Modifier.fillMaxSize())
}

@Composable
private fun Message(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(24.dp), textAlign = TextAlign.Center)
}

private val FIT_PADDING = 24.dp
