package com.portolan.app.ui.tracks

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.portolan.app.data.db.OverlayEntity
import com.portolan.app.data.db.TrackEntity
import com.portolan.app.domain.nav.UnitSystem
import com.portolan.app.domain.nav.UnitsFormat
import com.portolan.app.ui.map.unitSystem
import java.text.DateFormat
import java.util.Date

/**
 * The `tracks` screen: recorded tracks and imported GPX overlays.
 *
 * [onShowOnMap] is called after a track was chosen for the map, with a map that covers it (or
 * null); it returns false when it could not show any map.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TracksScreen(
    onBack: () -> Unit,
    onShowOnMap: (mapId: String?) -> Boolean,
    viewModel: TracksViewModel = viewModel(factory = TracksViewModel.Factory),
) {
    val context = LocalContext.current
    val tracks by viewModel.tracks.collectAsState()
    val overlays by viewModel.overlays.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var renaming by remember { mutableStateOf<TrackEntity?>(null) }
    var deleting by remember { mutableStateOf<TrackEntity?>(null) }
    var deletingOverlay by remember { mutableStateOf<OverlayEntity?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.eventFlow.collect { event ->
            when (event) {
                is TracksEvent.Message -> snackbar.showSnackbar(event.text)
                is TracksEvent.Share -> {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = GPX_MIME
                        putExtra(Intent.EXTRA_STREAM, event.uri)
                        putExtra(Intent.EXTRA_SUBJECT, event.name)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, "Share ${event.name}"))
                }
                is TracksEvent.ShowOnMap -> if (!onShowOnMap(event.mapId)) {
                    snackbar.showSnackbar("No map covers this track. Open a map, then pick the track again.")
                }
            }
        }
    }

    val pickGpx = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importGpx(uri)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Tracks") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp).padding(2.dp), strokeWidth = 2.dp)
                    }
                    TextButton(onClick = { pickGpx.launch(arrayOf("application/gpx+xml", "*/*")) }, enabled = !busy) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Import GPX")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val list = tracks
        if (list == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        val units = settings.unitSystem()
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item { SectionHeader("Recorded tracks") }
            if (list.isEmpty()) {
                item { EmptyLine("No tracks yet. Start one with the record button on a map.") }
            }
            items(list, key = { "t${it.id}" }) { track ->
                TrackRow(
                    track = track,
                    units = units,
                    onClick = { viewModel.showOnMap(track) },
                    onRename = { renaming = track },
                    onShare = { viewModel.share(track) },
                    onDelete = { deleting = track },
                )
                HorizontalDivider()
            }
            item { SectionHeader("GPX overlays") }
            if (overlays.isEmpty()) {
                item { EmptyLine("Import a GPX file to show its tracks and waypoints on the map.") }
            }
            items(overlays, key = { "o${it.overlay.id}" }) { item ->
                OverlayRow(
                    item = item,
                    onVisibleChange = { viewModel.setOverlayVisible(item.overlay, it) },
                    onDelete = { deletingOverlay = item.overlay },
                )
                HorizontalDivider()
            }
        }
    }

    renaming?.let { track ->
        RenameDialog(
            current = track.name,
            onDismiss = { renaming = null },
            onRename = {
                viewModel.rename(track, it)
                renaming = null
            },
        )
    }
    deleting?.let { track ->
        ConfirmDeleteDialog(
            title = "Delete ${track.name}?",
            text = "This deletes the track and its GPX file in Portolan/Tracks.",
            onDismiss = { deleting = null },
            onConfirm = {
                viewModel.delete(track)
                deleting = null
            },
        )
    }
    deletingOverlay?.let { overlay ->
        ConfirmDeleteDialog(
            title = "Delete ${overlay.name}?",
            text = "This removes the overlay and deletes its GPX file in Portolan/Overlays.",
            onDismiss = { deletingOverlay = null },
            onConfirm = {
                viewModel.deleteOverlay(overlay)
                deletingOverlay = null
            },
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun EmptyLine(text: String) {
    Text(text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrackRow(
    track: TrackEntity,
    units: UnitSystem,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(track.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(track.startedMs))
            val ended = track.endedMs
            val duration = if (ended == null) "Recording…" else formatDuration(ended - track.startedMs)
            Text(
                "$date · ${UnitsFormat.distance(track.distanceM, units)} · $duration",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(text = { Text("Rename") }, onClick = {
                menuOpen = false
                onRename()
            })
            DropdownMenuItem(text = { Text("Share GPX") }, onClick = {
                menuOpen = false
                onShare()
            })
            DropdownMenuItem(text = { Text("Delete") }, onClick = {
                menuOpen = false
                onDelete()
            })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OverlayRow(item: OverlayItem, onVisibleChange: (Boolean) -> Unit, onDelete: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = { onVisibleChange(!item.visible) }, onLongClick = { menuOpen = true })
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(width = 16.dp, height = 4.dp).background(OVERLAY_PURPLE))
            Spacer(Modifier.width(12.dp))
            Text(
                item.overlay.name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Switch(checked = item.visible, onCheckedChange = onVisibleChange)
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(text = { Text("Delete") }, onClick = {
                menuOpen = false
                onDelete()
            })
        }
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename track") },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name") })
                Spacer(Modifier.height(8.dp))
                Text("The GPX file in Portolan/Tracks is renamed too.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = { onRename(name) }, enabled = name.isNotBlank()) { Text("Rename") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ConfirmDeleteDialog(title: String, text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Delete") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** `45 min`, `2 h 05 min`, or `< 1 min`. */
private fun formatDuration(ms: Long): String {
    val minutes = (ms.coerceAtLeast(0) / 60_000)
    return when {
        minutes < 1 -> "< 1 min"
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} h ${"%02d".format(minutes % 60)} min"
    }
}

private const val GPX_MIME = "application/gpx+xml"

/** The overlay colour from the design: `#7B1FA2`. */
private val OVERLAY_PURPLE = Color(0xFF7B1FA2)
