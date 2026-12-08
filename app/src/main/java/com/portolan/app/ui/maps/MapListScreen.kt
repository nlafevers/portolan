package com.portolan.app.ui.maps

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.portolan.app.data.db.MapEntity
import com.portolan.app.domain.geo.GeoReference
import com.portolan.app.data.db.RenderState
import com.portolan.app.data.importer.MapImporter
import com.portolan.app.data.storage.PortolanFolder
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import com.portolan.app.domain.maps.MapOrder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.portolan.app.domain.maps.MapSort
import java.io.File
import kotlinx.serialization.json.Json
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The list of imported maps, with the "Add map" entry points. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapListScreen(
    viewModel: MapListViewModel,
    onOpenMap: (String) -> Unit,
    onOpenTracks: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val shownItems by viewModel.shownItems.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val nearestUnavailable by viewModel.nearestUnavailable.collectAsStateWithLifecycle()
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    val folderUri by viewModel.folderUri.collectAsStateWithLifecycle()
    val linkProgress by viewModel.linkProgress.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var addMenuOpen by remember { mutableStateOf(false) }
    var linkDialogOpen by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<MapEntity?>(null) }
    var deleting by remember { mutableStateOf<MapEntity?>(null) }
    var scannedText by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { snackbar.showSnackbar(it) }
    }
    LaunchedEffect(viewModel) {
        viewModel.webPages.collect { page ->
            launch {
                val result = snackbar.showSnackbar(page.message, actionLabel = "Open in browser", withDismissAction = true)
                if (result == SnackbarResult.ActionPerformed) {
                    openInBrowser(context, page.pageUrl)?.let(viewModel::showMessage)
                }
            }
        }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importUri(uri)
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Maps") },
                    actions = {
                        IconButton(onClick = {
                            if (searchOpen) viewModel.setQuery("")
                            searchOpen = !searchOpen
                        }) {
                            Icon(Icons.Default.Search, contentDescription = if (searchOpen) "Close search" else "Search maps")
                        }
                        Box {
                            IconButton(onClick = { sortMenuOpen = true }) {
                                Icon(Icons.Default.List, contentDescription = "Sort maps")
                            }
                            SortMenu(
                                expanded = sortMenuOpen,
                                current = sort,
                                onDismiss = { sortMenuOpen = false },
                                onSelect = {
                                    sortMenuOpen = false
                                    viewModel.setSort(it)
                                },
                            )
                        }
                        IconButton(onClick = onOpenTracks) { Icon(AppIcons.Tracks, contentDescription = "Tracks") }
                        IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                    },
                )
                if (searchOpen) {
                    SearchField(query = query, onQueryChange = viewModel::setQuery)
                }
                if (nearestUnavailable) {
                    Text(
                        "Your position isn't known yet, so maps are in stack order.",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                linkProgress?.let { progress ->
                    LinkProgressBar(progress = progress, onCancel = viewModel::cancelLink)
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            Box {
                FloatingActionButton(onClick = { addMenuOpen = true }) {
                    Icon(Icons.Default.Add, contentDescription = "Add")
                }
                DropdownMenu(expanded = addMenuOpen, onDismissRequest = { addMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("From a file") },
                        onClick = {
                            addMenuOpen = false
                            pickFile.launch(arrayOf(MapImporter.PDF_MIME))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Scan a QR code") },
                        onClick = {
                            addMenuOpen = false
                            if (activity == null) {
                                viewModel.showMessage("The QR scanner failed.")
                            } else {
                                scope.launch { viewModel.scanQrCode(activity)?.let { scannedText = it } }
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("From a link") },
                        onClick = {
                            addMenuOpen = false
                            linkDialogOpen = true
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text("Or put PDFs in Portolan/Maps", style = MaterialTheme.typography.bodySmall)
                        },
                        onClick = {
                            addMenuOpen = false
                            openMapsFolder(context, folderUri)?.let(viewModel::showMessage)
                        },
                    )
                }
            }
        },
    ) { padding ->
        val list = items
        val shown = shownItems
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            when {
                list == null -> Unit
                list.isEmpty() -> EmptyState(Modifier, onAdd = { addMenuOpen = true })
                shown != null && shown.isEmpty() -> Text(
                    "No maps match \"${query.trim()}\".",
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                else -> ReorderableMapList(
                    list = shown ?: list,
                    reorderable = sort == MapSort.STACK && query.isBlank(),
                    thumbnail = { viewModel.thumbnailFile(it) },
                    onOpen = { item -> if (item.map.renderState == RenderState.READY) onOpenMap(item.map.id) },
                    onRename = { renaming = it.map },
                    onDelete = { deleting = it.map },
                    onReorder = viewModel::reorder,
                    onHiddenChange = { item, hidden -> viewModel.setHidden(item.map.id, hidden) },
                )
            }
        }
    }

    if (linkDialogOpen) {
        LinkDialog(
            onDismiss = { linkDialogOpen = false },
            onImport = { url ->
                linkDialogOpen = false
                viewModel.importLink(url)
            },
        )
    }
    scannedText?.let { text ->
        ScannedTextDialog(text = text, onDismiss = { scannedText = null })
    }
    renaming?.let { map ->
        RenameDialog(
            initial = map.title,
            onDismiss = { renaming = null },
            onRename = { title ->
                renaming = null
                viewModel.rename(map.id, title)
            },
        )
    }
    deleting?.let { map ->
        DeleteDialog(
            title = map.title,
            onDismiss = { deleting = null },
            onDelete = { deleteFile ->
                deleting = null
                viewModel.delete(map.id, deleteFile)
            },
        )
    }
}

/**
 * The map cards in the user's order. Each card's handle drags it to a new place; the long-press
 * menu also has Move up and Move down. The top of the list is drawn on top where maps overlap,
 * and the eye hides a map from being drawn with the others.
 * [onReorder] receives the new order of map ids, top first, when a drag ends. When not
 * [reorderable] (another sort, or a search), the handle and the Move items are hidden.
 */
@Composable
private fun ReorderableMapList(
    list: List<MapListItem>,
    reorderable: Boolean,
    thumbnail: (MapEntity) -> File?,
    onOpen: (MapListItem) -> Unit,
    onRename: (MapListItem) -> Unit,
    onDelete: (MapListItem) -> Unit,
    onReorder: (List<String>) -> Unit,
    onHiddenChange: (MapListItem, Boolean) -> Unit,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // The order being dragged, or just dropped and not yet saved; null shows [list] as it is.
    var localIds by remember { mutableStateOf<List<String>?>(null) }
    var draggedId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(list) {
        if (draggedId == null && localIds == list.map { it.map.id }) localIds = null
    }
    val shown = localIds?.let { ids -> MapOrder.arrange(list, ids) { it.map.id } } ?: list
    val currentShown by rememberUpdatedState(shown)

    fun commit(ids: List<String>) {
        localIds = ids
        onReorder(ids)
    }

    /** Moves the dragged card past a neighbour once its centre crosses the neighbour's centre. */
    fun step() {
        val id = draggedId ?: return
        val ids = localIds ?: return
        val visible = listState.layoutInfo.visibleItemsInfo
        val dragged = visible.firstOrNull { it.key == id } ?: return
        val centre = dragged.offset + dragOffset + dragged.size / 2f
        val from = ids.indexOf(id)
        if (dragged.index != from) return // The last move is not laid out yet.
        val target = visible.firstOrNull { other ->
            other.key != id && when {
                dragOffset > 0 -> other.index == from + 1 && centre > other.offset + other.size / 2f
                dragOffset < 0 -> other.index == from - 1 && centre < other.offset + other.size / 2f
                else -> false
            }
        } ?: return
        val newOffset = if (target.index > from) target.offset + target.size - dragged.size else target.offset
        dragOffset -= newOffset - dragged.offset
        // Keep the scroll position when the first visible card moves; the list would follow it.
        if (from == listState.firstVisibleItemIndex || target.index == listState.firstVisibleItemIndex) {
            val first = listState.firstVisibleItemIndex
            val firstOffset = listState.firstVisibleItemScrollOffset
            scope.launch { listState.scrollToItem(first, firstOffset) }
        }
        localIds = MapOrder.move(ids, from, target.index)
    }

    /** Scrolls when the dragged card is pushed past the top or bottom of the list. */
    fun autoScroll() {
        val id = draggedId ?: return
        val info = listState.layoutInfo
        val dragged = info.visibleItemsInfo.firstOrNull { it.key == id } ?: return
        val top = dragged.offset + dragOffset
        val bottom = top + dragged.size
        val delta = when {
            bottom > info.viewportEndOffset -> bottom - info.viewportEndOffset
            top < info.viewportStartOffset -> top - info.viewportStartOffset
            else -> 0f
        }
        if (delta != 0f) dragOffset += listState.dispatchRawDelta(delta / 4f)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(shown, key = { _, item -> item.map.id }) { index, item ->
            val id = item.map.id
            val dragging = draggedId == id
            val handle = Modifier.pointerInput(id) {
                detectDragGestures(
                    onDragStart = {
                        localIds = currentShown.map { it.map.id }
                        draggedId = id
                        dragOffset = 0f
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        dragOffset += amount.y
                        step()
                        autoScroll()
                    },
                    onDragEnd = {
                        draggedId = null
                        dragOffset = 0f
                        localIds?.let(::commit)
                    },
                    onDragCancel = {
                        draggedId = null
                        dragOffset = 0f
                        localIds?.let(::commit)
                    },
                )
            }
            val ids = shown.map { it.map.id }
            MapCard(
                item = item,
                thumbnail = thumbnail,
                onClick = { onOpen(item) },
                onRename = { onRename(item) },
                onDelete = { onDelete(item) },
                onHiddenChange = { onHiddenChange(item, it) },
                onMoveUp = if (reorderable && index > 0) ({ commit(MapOrder.move(ids, index, index - 1)) }) else null,
                onMoveDown = if (reorderable && index < ids.lastIndex) ({ commit(MapOrder.move(ids, index, index + 1)) }) else null,
                dragging = dragging,
                dragHandle = handle.takeIf { reorderable },
                modifier = if (dragging) {
                    Modifier.zIndex(1f).graphicsLayer { translationY = dragOffset }
                } else {
                    Modifier.animateItem()
                },
            )
        }
    }
}

/** The sort choices, with the current one ticked, and a reminder of what sets the stacking. */
@Composable
private fun SortMenu(expanded: Boolean, current: MapSort, onDismiss: () -> Unit, onSelect: (MapSort) -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        MapSort.entries.forEach { sort ->
            DropdownMenuItem(
                text = { Text(sortLabel(sort)) },
                onClick = { onSelect(sort) },
                leadingIcon = {
                    if (sort == current) Icon(Icons.Default.Check, contentDescription = "Selected") else Spacer(Modifier.size(24.dp))
                },
            )
        }
        HorizontalDivider()
        Text(
            "Maps are drawn on top of each other in stack order, whichever sort you choose.",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).width(240.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun sortLabel(sort: MapSort): String = when (sort) {
    MapSort.STACK -> "Stack order"
    MapSort.NEAREST -> "Nearest"
    MapSort.NAME -> "Name"
    MapSort.RECENT -> "Recently opened"
}

/** The search box under the top bar; it filters the list by map name as you type. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).focusRequester(focus),
        placeholder = { Text("Search maps") },
        singleLine = true,
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Default.Clear, contentDescription = "Clear search") }
            }
        },
    )
}

@Composable
private fun EmptyState(modifier: Modifier, onAdd: () -> Unit) {
    Column(
        // Scrollable so that pull-to-refresh also works on the empty list.
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth().height(64.dp)) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Add a map", style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "Maps are geospatial PDFs: share one to Portolan, pick a file, or put it in Portolan/Maps.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MapCard(
    item: MapListItem,
    thumbnail: (MapEntity) -> File?,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onHiddenChange: (Boolean) -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    dragging: Boolean,
    dragHandle: Modifier?,
    modifier: Modifier = Modifier,
) {
    val map = item.map
    var menuOpen by remember { mutableStateOf(false) }
    Box(modifier) {
        Card(
            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = { menuOpen = true }),
            elevation = CardDefaults.cardElevation(defaultElevation = if (dragging) 8.dp else 1.dp),
        ) {
            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Thumbnail(map, thumbnail)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    if (item.youAreHere) {
                        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small) {
                            Text(
                                "You are here",
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        map.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(formatSize(map.sizeBytes), style = MaterialTheme.typography.bodySmall)
                    when (map.renderState) {
                        RenderState.RENDERING -> {
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { map.renderProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        RenderState.FAILED -> Text(
                            map.error ?: "The map could not be rendered.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        else -> Unit
                    }
                    if (map.fileMissing) {
                        Text("File missing", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (item.hidden) {
                        Text(
                            "Hidden on other maps",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                IconToggleButton(checked = !item.hidden, onCheckedChange = { onHiddenChange(!it) }) {
                    Icon(
                        if (item.hidden) AppIcons.Hidden else AppIcons.Visible,
                        contentDescription = if (item.hidden) "Show on other maps" else "Hide on other maps",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (dragHandle != null) {
                    Icon(
                        Icons.Default.Menu,
                        contentDescription = "Drag to reorder",
                        modifier = dragHandle.size(48.dp).padding(12.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            onMoveUp?.let { move ->
                DropdownMenuItem(text = { Text("Move up") }, onClick = {
                    menuOpen = false
                    move()
                })
            }
            onMoveDown?.let { move ->
                DropdownMenuItem(text = { Text("Move down") }, onClick = {
                    menuOpen = false
                    move()
                })
            }
            DropdownMenuItem(text = { Text("Rename") }, onClick = {
                menuOpen = false
                onRename()
            })
            DropdownMenuItem(text = { Text("Delete") }, onClick = {
                menuOpen = false
                onDelete()
            })
        }
    }
}

@Composable
private fun Thumbnail(map: MapEntity, thumbnail: (MapEntity) -> File?) {
    val bitmap by produceState<ImageBitmap?>(null, map.id, map.renderState, map.pageLevels, map.georefJson) {
        value = if (map.renderState == RenderState.READY) {
            withContext(Dispatchers.IO) { thumbnail(map)?.let { loadThumbnail(it, northUpTurn(map)) } }
        } else {
            null
        }
    }
    val image = bitmap
    if (image != null) {
        Image(image, contentDescription = null, modifier = Modifier.size(72.dp), contentScale = ContentScale.Fit)
    } else {
        Box(Modifier.size(72.dp).background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

private val thumbnailJson = Json { ignoreUnknownKeys = true }

/**
 * Clockwise degrees that turn the unrotated page image north up, as the map screen shows it.
 * The page's `/Rotate` is not used: it says how the sheet is printed, not where north is.
 */
private fun northUpTurn(map: MapEntity): Int = runCatching {
    thumbnailJson.decodeFromString(GeoReference.serializer(), map.georefJson).northUpTurnDegrees()
}.getOrDefault(0)

/** Decodes the thumbnail tile (the pyramid is unrotated) and turns it clockwise by [rotate] degrees. */
private fun loadThumbnail(file: File, rotate: Int): ImageBitmap? {
    if (!file.isFile) return null
    val decoded = BitmapFactory.decodeFile(file.path) ?: return null
    val degrees = ((rotate % 360) + 360) % 360
    val turned = if (degrees == 0) {
        decoded
    } else {
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
    }
    return turned.asImageBitmap()
}

/** The link download's progress under the top bar; a negative [progress] means the size is unknown. */
@Composable
private fun LinkProgressBar(progress: Float, onCancel: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Downloading map…", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(4.dp))
            if (progress < 0f) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
        }
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}

@Composable
private fun LinkDialog(onDismiss: () -> Unit, onImport: (String) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a map from a link") },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("Link to a PDF") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
        },
        confirmButton = {
            TextButton(onClick = { onImport(url.trim()) }, enabled = url.isNotBlank()) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Shows the plain text of a scanned QR code, with Copy and Close. */
@Composable
private fun ScannedTextDialog(text: String, onDismiss: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("QR code text") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("QR code text", text))) }
            }) { Text("Copy") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var title by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename map") },
        text = {
            OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
        },
        confirmButton = {
            TextButton(onClick = { onRename(title.trim()) }, enabled = title.isNotBlank()) { Text("Rename") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun DeleteDialog(title: String, onDismiss: () -> Unit, onDelete: (Boolean) -> Unit) {
    var deleteFile by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete \"$title\"?") },
        text = {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { deleteFile = !deleteFile },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = deleteFile, onCheckedChange = { deleteFile = it })
                Text("Also delete the PDF from your Portolan folder")
            }
        },
        confirmButton = { TextButton(onClick = { onDelete(deleteFile) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Opens the Portolan folder's `Maps/` subfolder in the Files app. Returns a sentence for the
 * snackbar when that is not possible, or null when the Files app was opened.
 */
private fun openMapsFolder(context: Context, folderUri: String?): String? {
    if (folderUri == null) return MapImporter.NO_FOLDER
    val tree = Uri.parse(folderUri)
    val target = runCatching {
        DocumentFile.fromTreeUri(context, tree)?.findFile(PortolanFolder.MAPS)?.uri
    }.getOrNull() ?: runCatching {
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    }.getOrNull() ?: return MapImporter.NO_FOLDER
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(target, DocumentsContract.Document.MIME_TYPE_DIR)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        null
    } catch (_: ActivityNotFoundException) {
        "Open the Files app and go to Portolan/Maps."
    } catch (_: SecurityException) {
        "Open the Files app and go to Portolan/Maps."
    }
}

/** Opens [url] in a browser. Returns a sentence for the snackbar when none can open it. */
private fun openInBrowser(context: Context, url: String): String? {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        null
    } catch (_: ActivityNotFoundException) {
        "No app can open this link."
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.getDefault(), "%.1f GB", bytes / 1e9)
    bytes >= 1_000_000 -> String.format(Locale.getDefault(), "%.1f MB", bytes / 1e6)
    bytes >= 1_000 -> String.format(Locale.getDefault(), "%.0f kB", bytes / 1e3)
    else -> "$bytes B"
}
