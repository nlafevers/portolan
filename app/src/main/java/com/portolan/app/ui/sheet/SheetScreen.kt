package com.portolan.app.ui.sheet

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.portolan.app.PortolanApplication
import com.portolan.app.data.db.MapEntity
import com.portolan.app.data.db.RenderState
import com.portolan.app.data.render.PageRenderer
import com.portolan.app.domain.tiles.PagePyramid
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The `sheet/{id}` screen: the whole printed page, collar included, without georeferencing.
 * Drawn on a [Canvas] from the page pyramid (the level chosen from the zoom), turned by the
 * page's `/Rotate` so it looks as printed; pinch to zoom, drag to pan, double-tap to zoom in
 * (and back out to the whole sheet from the closest zoom).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheetScreen(mapId: String, onBack: () -> Unit) {
    val container = (LocalContext.current.applicationContext as PortolanApplication).container
    val repository = container.mapRepository
    val flow = remember(mapId) { repository.maps.map { list -> list.firstOrNull { it.id == mapId } } }
    val loading = remember { Any() }
    val map by flow.collectAsState(initial = loading)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text((map as? MapEntity)?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            val current = map
            val m = current as? MapEntity
            when {
                current === loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                m == null -> Message("This map is no longer in the library.", Modifier.align(Alignment.Center))
                m.renderState == RenderState.READY && m.pageLevels > 0 && m.level0Scale > 0 -> {
                    val sheet = remember(m.id, m.pageLevels, m.level0Scale, m.cropBoxJson, m.rotate) {
                        runCatching { sheetOf(m, File(repository.mapDir(m.id), "page")) }.getOrNull()
                    }
                    if (sheet == null) {
                        Message("This map's page could not be read.", Modifier.align(Alignment.Center))
                    } else {
                        SheetView(sheet, Modifier.fillMaxSize())
                    }
                }
                m.renderState == RenderState.FAILED ->
                    Message(m.error ?: "This map could not be rendered.", Modifier.align(Alignment.Center))
                else -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Preparing the map…")
                    LinearProgressIndicator(progress = { m.renderProgress }, modifier = Modifier.width(200.dp))
                }
            }
        }
    }
}

/** A rendered page: its pyramid, where its tiles are, and its `/Rotate` (0, 90, 180 or 270). */
private class Sheet(val pyramid: PagePyramid, val root: File, val rotate: Int) {
    val width get() = pyramid.level0Width
    val height get() = pyramid.level0Height

    /** Width of the page as displayed (turned), in level-0 pixels. */
    val displayWidth get() = if (rotate == 90 || rotate == 270) height else width
    val displayHeight get() = if (rotate == 90 || rotate == 270) width else height

    fun tileFile(key: TileKey): File = File(PageRenderer.levelDir(root, key.level), PageRenderer.tileName(key.row, key.col))

    /** Maps a point of the displayed page back to the unrotated page, both in level-0 pixels. */
    fun unrotate(dx: Float, dy: Float): Offset = when (rotate) {
        90 -> Offset(dy, height - dx)
        180 -> Offset(width - dx, height - dy)
        270 -> Offset(width - dy, dx)
        else -> Offset(dx, dy)
    }
}

private fun sheetOf(map: MapEntity, root: File): Sheet {
    val crop = PageRenderer.parseCropBox(map.cropBoxJson)
    val pyramid = PagePyramid(
        level0Width = PageRenderer.pixelSize(crop[2] - crop[0], map.level0Scale),
        level0Height = PageRenderer.pixelSize(crop[3] - crop[1], map.level0Scale),
        levels = map.pageLevels,
        tileSize = PageRenderer.TILE,
    )
    return Sheet(pyramid, root, ((map.rotate % 360) + 360) % 360)
}

private data class TileKey(val level: Int, val row: Int, val col: Int)

/** Decoded tiles, bounded by bytes. [version] changes whenever a tile arrives, to redraw. */
private class TileCache(maxBytes: Int) {
    private val cache = object : LruCache<TileKey, ImageBitmap>(maxBytes) {
        override fun sizeOf(key: TileKey, value: ImageBitmap): Int = value.width * value.height * 4
    }
    var version by mutableIntStateOf(0)
        private set

    operator fun get(key: TileKey): ImageBitmap? = cache.get(key)

    suspend fun load(sheet: Sheet, key: TileKey) {
        if (cache.get(key) != null) return
        val bitmap = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(sheet.tileFile(key).path) } ?: return
        cache.put(key, bitmap.asImageBitmap())
        version++
    }
}

@Composable
private fun SheetView(sheet: Sheet, modifier: Modifier = Modifier) {
    val cache = remember(sheet) { TileCache(TILE_CACHE_BYTES) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    // Screen pixels per level-0 pixel, and where the displayed page's top-left corner is on screen.
    var scale by remember(sheet) { mutableFloatStateOf(0f) }
    var offset by remember(sheet) { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()

    fun fitScale(): Float =
        min(viewport.width.toFloat() / sheet.displayWidth, viewport.height.toFloat() / sheet.displayHeight)

    fun maxScale(): Float = max(MAX_SCALE, fitScale())

    // Keeps the page on screen: centred along an axis where it is smaller than the view,
    // otherwise with no gap at either edge.
    fun clamped(o: Offset, s: Float): Offset {
        fun axis(v: Float, content: Float, view: Float): Float =
            if (content <= view) (view - content) / 2 else v.coerceIn(view - content, 0f)
        return Offset(
            axis(o.x, sheet.displayWidth * s, viewport.width.toFloat()),
            axis(o.y, sheet.displayHeight * s, viewport.height.toFloat()),
        )
    }

    fun zoomTo(newScale: Float, focus: Offset, from: Offset = offset, fromScale: Float = scale) {
        val s = newScale.coerceIn(fitScale(), maxScale())
        offset = clamped(focus - (focus - from) * (s / fromScale), s)
        scale = s
    }

    // Fit the whole sheet on first show and whenever the view changes size (device rotation).
    LaunchedEffect(sheet, viewport) {
        if (viewport.width > 0 && viewport.height > 0) {
            scale = fitScale()
            offset = clamped(Offset.Zero, scale)
        }
    }

    // The coarsest level is the backdrop and loads first; then the visible tiles of the level for
    // the current zoom, most recent view only.
    LaunchedEffect(sheet, cache) {
        val top = sheet.pyramid.levels - 1
        val (cols, rows) = sheet.pyramid.tileGrid(top)
        for (r in 0 until rows) for (c in 0 until cols) cache.load(sheet, TileKey(top, r, c))
        snapshotFlow { visibleTiles(sheet, viewport, scale, offset) }
            .distinctUntilChanged()
            .collectLatest { keys -> keys.forEach { cache.load(sheet, it) } }
    }

    Canvas(
        modifier = modifier
            .background(BACKDROP)
            .onSizeChanged { viewport = it }
            .pointerInput(sheet) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    if (scale > 0f) {
                        val s = (scale * zoom).coerceIn(fitScale(), maxScale())
                        offset = clamped(centroid - (centroid - offset) * (s / scale) + pan, s)
                        scale = s
                    }
                }
            }
            .pointerInput(sheet) {
                detectTapGestures(
                    onDoubleTap = { tap ->
                        if (scale <= 0f) return@detectTapGestures
                        val startScale = scale
                        val startOffset = offset
                        val target = if (startScale >= maxScale() * 0.99f) fitScale() else startScale * 2f
                        scope.launch {
                            animate(startScale, target.coerceIn(fitScale(), maxScale())) { value, _ ->
                                zoomTo(value, tap, startOffset, startScale)
                            }
                        }
                    },
                )
            },
    ) {
        cache.version // Redraw as tiles arrive.
        if (scale <= 0f) return@Canvas
        drawSheet(sheet, cache, scale, offset)
    }
}

private fun DrawScope.drawSheet(sheet: Sheet, cache: TileCache, scale: Float, offset: Offset) {
    val level = levelFor(sheet, scale)
    val top = sheet.pyramid.levels - 1
    val keys = if (level != top) visibleTiles(sheet, size, scale, offset, level) else emptyList()
    withTransform({
        translate(offset.x, offset.y)
        scale(scale, scale, pivot = Offset.Zero)
        // Turn the unrotated page clockwise by /Rotate; afterwards draw in unrotated level-0 pixels.
        when (sheet.rotate) {
            90 -> translate(sheet.height.toFloat(), 0f)
            180 -> translate(sheet.width.toFloat(), sheet.height.toFloat())
            270 -> translate(0f, sheet.width.toFloat())
        }
        rotate(sheet.rotate.toFloat(), pivot = Offset.Zero)
    }) {
        clipRect(0f, 0f, sheet.width.toFloat(), sheet.height.toFloat()) {
            drawRect(Color.White, size = Size(sheet.width.toFloat(), sheet.height.toFloat()))
            drawLevel(sheet, cache, top, null)
            if (level != top) drawLevel(sheet, cache, level, keys)
        }
    }
}

/** Draws the loaded tiles of [level] ([keys], or all of them), in level-0 pixels. */
private fun DrawScope.drawLevel(sheet: Sheet, cache: TileCache, level: Int, keys: List<TileKey>?) {
    val f = 1 shl level
    val tile = sheet.pyramid.tileSize
    val all = keys ?: run {
        val (cols, rows) = sheet.pyramid.tileGrid(level)
        (0 until rows).flatMap { r -> (0 until cols).map { c -> TileKey(level, r, c) } }
    }
    for (key in all) {
        val image = cache[key] ?: continue
        drawImage(
            image = image,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(image.width, image.height),
            dstOffset = IntOffset(key.col * tile * f, key.row * tile * f),
            dstSize = IntSize(image.width * f, image.height * f),
        )
    }
}

/** The pyramid level for [scale] screen pixels per level-0 pixel. */
private fun levelFor(sheet: Sheet, scale: Float): Int = sheet.pyramid.levelFor(1.0 / scale)

private fun visibleTiles(sheet: Sheet, viewport: IntSize, scale: Float, offset: Offset): List<TileKey> {
    if (scale <= 0f || viewport.width <= 0 || viewport.height <= 0) return emptyList()
    return visibleTiles(
        sheet,
        Size(viewport.width.toFloat(), viewport.height.toFloat()),
        scale,
        offset,
        levelFor(sheet, scale),
    )
}

/** The tiles of [level] that cover the part of the page inside a [viewport] at [scale], [offset]. */
private fun visibleTiles(
    sheet: Sheet,
    viewport: Size,
    scale: Float,
    offset: Offset,
    level: Int,
): List<TileKey> {
    val corners = listOf(
        Offset(0f, 0f),
        Offset(viewport.width, 0f),
        Offset(0f, viewport.height),
        Offset(viewport.width, viewport.height),
    ).map { s -> sheet.unrotate((s.x - offset.x) / scale, (s.y - offset.y) / scale) }
    val left = max(0f, corners.minOf { it.x })
    val right = min(sheet.width.toFloat(), corners.maxOf { it.x })
    val topY = max(0f, corners.minOf { it.y })
    val bottom = min(sheet.height.toFloat(), corners.maxOf { it.y })
    if (left >= right || topY >= bottom) return emptyList()
    val span = (sheet.pyramid.tileSize shl level).toFloat()
    val (cols, rows) = sheet.pyramid.tileGrid(level)
    val c0 = (left / span).toInt().coerceIn(0, cols - 1)
    val c1 = ((right - 1e-3f) / span).toInt().coerceIn(0, cols - 1)
    val r0 = (topY / span).toInt().coerceIn(0, rows - 1)
    val r1 = ((bottom - 1e-3f) / span).toInt().coerceIn(0, rows - 1)
    return (r0..r1).flatMap { r -> (c0..c1).map { c -> TileKey(level, r, c) } }
}

@Composable
private fun Message(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(24.dp), textAlign = TextAlign.Center)
}

/** Most screen pixels per level-0 pixel (level 0 is about 200 dpi). */
private const val MAX_SCALE = 4f

private const val TILE_CACHE_BYTES = 64 * 1024 * 1024

private val BACKDROP = Color(0xFF5F5F5F)
