package com.portolan.app.data.render

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import com.portolan.app.data.db.MapEntity
import com.portolan.app.domain.tiles.PagePyramid
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json

/** The map's PDF could not be opened: it is no longer in the Portolan folder. */
class MapFileMissingException : IOException("The map's PDF is no longer in your Portolan folder.")

/** What a finished render produced. */
data class RenderOutput(val pageLevels: Int, val level0Scale: Double)

/**
 * Renders a map's page once into its page pyramid under `<mapDir>/page/L<level>/<row>_<col>.webp`.
 * Level 0 is the unrotated CropBox at [level0ScaleFor] pixels per point, drawn by [PdfRenderer] in
 * bands [TILE] px high; each further level halves the previous one, built from its tiles on disk,
 * until the long side is at most [TILE] px. At most one band bitmap, or one 2 × 2 block of tiles,
 * is held at a time.
 */
class PageRenderer(
    private val resolver: ContentResolver,
    private val mapDir: (String) -> File,
) {
    /** `<mapDir>/page/`: the whole pyramid of map [id]. */
    fun pageDir(id: String): File = File(mapDir(id), "page")

    /**
     * Renders [map] from scratch, replacing any earlier pyramid. [onProgress] gets the fraction
     * of level-0 bands done. Throws [MapFileMissingException] when the PDF cannot be opened.
     */
    suspend fun render(map: MapEntity, onProgress: suspend (Float) -> Unit): RenderOutput {
        val crop = parseCropBox(map.cropBoxJson)
        val cropW = crop[2] - crop[0]
        val cropH = crop[3] - crop[1]
        require(cropW > 0 && cropH > 0) { "The map page has an empty crop box." }
        val scale = level0ScaleFor(cropW, cropH)
        val pyramid = PagePyramid(
            level0Width = pixelSize(cropW, scale),
            level0Height = pixelSize(cropH, scale),
            levels = 1,
        ).let { it.copy(levels = PagePyramid.levelCount(it.level0Width, it.level0Height, TILE)) }

        val root = pageDir(map.id)
        root.deleteRecursively()

        val pfd = openPdf(map.documentUri)
        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                require(map.pageIndex in 0 until renderer.pageCount) { "The map's page is not in the PDF." }
                renderer.openPage(map.pageIndex).use { page ->
                    renderLevel0(page, map.rotate, cropW, cropH, scale, pyramid, root, onProgress)
                }
            }
        }
        for (level in 1 until pyramid.levels) {
            coroutineContext.ensureActive()
            buildLevel(pyramid, level, root)
        }
        return RenderOutput(pageLevels = pyramid.levels, level0Scale = scale)
    }

    private fun openPdf(documentUri: String): ParcelFileDescriptor = try {
        resolver.openFileDescriptor(Uri.parse(documentUri), "r") ?: throw MapFileMissingException()
    } catch (_: FileNotFoundException) {
        throw MapFileMissingException()
    } catch (_: SecurityException) {
        throw MapFileMissingException()
    } catch (_: IllegalArgumentException) {
        throw MapFileMissingException()
    }

    private suspend fun renderLevel0(
        page: PdfRenderer.Page,
        rotate: Int,
        cropW: Double,
        cropH: Double,
        scale: Double,
        pyramid: PagePyramid,
        root: File,
        onProgress: suspend (Float) -> Unit,
    ) {
        val (width, height) = pyramid.levelSize(0)
        val (cols, rows) = pyramid.tileGrid(0)
        val dir = levelDir(root, 0).apply { mkdirs() }
        val band = Bitmap.createBitmap(width, TILE, Bitmap.Config.ARGB_8888)
        val matrix = Matrix()
        try {
            for (row in 0 until rows) {
                coroutineContext.ensureActive()
                val top = row * TILE
                val bandHeight = min(TILE, height - top)
                band.eraseColor(Color.WHITE)
                val values = bandMatrix(
                    rotate = rotate,
                    displayW = page.width.toDouble(),
                    displayH = page.height.toDouble(),
                    cropW = cropW,
                    cropH = cropH,
                    scale = scale,
                    bandTop = top.toDouble(),
                )
                matrix.setValues(
                    floatArrayOf(
                        values[0].toFloat(), values[1].toFloat(), values[2].toFloat(),
                        values[3].toFloat(), values[4].toFloat(), values[5].toFloat(),
                        0f, 0f, 1f,
                    ),
                )
                page.render(band, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                for (col in 0 until cols) {
                    val left = col * TILE
                    val tile = Bitmap.createBitmap(band, left, 0, min(TILE, width - left), bandHeight)
                    try {
                        writeTile(tile, File(dir, tileName(row, col)))
                    } finally {
                        if (tile !== band) tile.recycle()
                    }
                }
                onProgress((row + 1).toFloat() / rows)
            }
        } finally {
            band.recycle()
        }
    }

    /** Builds [level] from 2 × 2 blocks of level − 1's tiles on disk. */
    private fun buildLevel(pyramid: PagePyramid, level: Int, root: File) {
        val (width, height) = pyramid.levelSize(level)
        val (cols, rows) = pyramid.tileGrid(level)
        val (prevCols, prevRows) = pyramid.tileGrid(level - 1)
        val (prevWidth, prevHeight) = pyramid.levelSize(level - 1)
        val prevDir = levelDir(root, level - 1)
        val dir = levelDir(root, level).apply { mkdirs() }
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val blockW = min(2 * TILE, prevWidth - 2 * TILE * col)
                val blockH = min(2 * TILE, prevHeight - 2 * TILE * row)
                val block = Bitmap.createBitmap(blockW, blockH, Bitmap.Config.ARGB_8888)
                try {
                    block.eraseColor(Color.WHITE)
                    val canvas = Canvas(block)
                    for (dr in 0..1) for (dc in 0..1) {
                        val r = 2 * row + dr
                        val c = 2 * col + dc
                        if (r >= prevRows || c >= prevCols) continue
                        val file = File(prevDir, tileName(r, c))
                        val child = BitmapFactory.decodeFile(file.path, options)
                            ?: throw IOException("Could not read tile ${file.name} of level ${level - 1}.")
                        try {
                            canvas.drawBitmap(child, (dc * TILE).toFloat(), (dr * TILE).toFloat(), null)
                        } finally {
                            child.recycle()
                        }
                    }
                    val outW = min(TILE, width - TILE * col)
                    val outH = min(TILE, height - TILE * row)
                    val scaled = Bitmap.createScaledBitmap(block, outW, outH, true)
                    try {
                        writeTile(scaled, File(dir, tileName(row, col)))
                    } finally {
                        if (scaled !== block) scaled.recycle()
                    }
                } finally {
                    block.recycle()
                }
            }
        }
    }

    private fun writeTile(bitmap: Bitmap, file: File) {
        val ok = file.outputStream().buffered().use { bitmap.compress(webpFormat(), WEBP_QUALITY, it) }
        if (!ok) throw IOException("Could not save tile ${file.name}.")
    }

    @Suppress("DEPRECATION")
    private fun webpFormat(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }

    companion object {
        const val TILE = 512
        const val WEBP_QUALITY = 85
        const val TARGET_DPI = 200.0
        const val MAX_LONG_SIDE = 10_000.0

        /** `<root>/L<level>/`. */
        fun levelDir(root: File, level: Int): File = File(root, "L$level")

        /** `<row>_<col>.webp`. */
        fun tileName(row: Int, col: Int): String = "${row}_$col.webp"

        /** `[llx, lly, urx, ury]` from the stored JSON list. */
        fun parseCropBox(json: String): DoubleArray {
            val list = Json.decodeFromString<List<Double>>(json)
            require(list.size == 4) { "The map's crop box is malformed." }
            return list.toDoubleArray()
        }

        /** Pixels per point at level 0: 200 dpi, capped so the long side is at most 10 000 px. */
        fun level0ScaleFor(cropW: Double, cropH: Double): Double =
            min(TARGET_DPI / 72.0, MAX_LONG_SIDE / max(cropW, cropH))

        /** [points] × [scale] rounded up, ignoring floating-point dust. */
        fun pixelSize(points: Double, scale: Double): Int =
            max(1, ceil(points * scale - 1e-6).toInt())

        /**
         * The affine transform `[a, b, c, d, e, f]` (x' = a·x + b·y + c, y' = d·x + e·y + f) to
         * pass to `PdfRenderer.Page.render` so that the band starting at level-0 row [bandTop]
         * of the **unrotated** CropBox lands at the bitmap origin.
         *
         * `PdfRenderer` lays the page out with its `/Rotate` applied, in a y-down display space
         * [displayW] × [displayH] points (`Page.width/height`; the CropBox, swapped for 90/270).
         * This maps a display point back to unrotated y-down crop coordinates
         * (u = pageX − llx, v = ury − pageY, in points), then to pixels: (u·scale, v·scale − bandTop).
         * `/Rotate` turns the page clockwise for display, so for 90 a crop point (u, v) shows at
         * (H − v, u), for 180 at (W − u, H − v), and for 270 at (v, W − u).
         */
        fun bandMatrix(
            rotate: Int,
            displayW: Double,
            displayH: Double,
            cropW: Double,
            cropH: Double,
            scale: Double,
            bandTop: Double,
        ): DoubleArray {
            require(displayW > 0 && displayH > 0) { "The map page has no size." }
            val s = scale
            return when (((rotate % 360) + 360) % 360) {
                0 -> {
                    // u = dx·W/Dw, v = dy·H/Dh
                    val kx = cropW / displayW
                    val ky = cropH / displayH
                    doubleArrayOf(s * kx, 0.0, 0.0, 0.0, s * ky, -bandTop)
                }
                90 -> {
                    // u = dy·W/Dh, v = H − dx·H/Dw
                    val ku = cropW / displayH
                    val kv = cropH / displayW
                    doubleArrayOf(0.0, s * ku, 0.0, -s * kv, 0.0, s * cropH - bandTop)
                }
                180 -> {
                    // u = W − dx·W/Dw, v = H − dy·H/Dh
                    val ku = cropW / displayW
                    val kv = cropH / displayH
                    doubleArrayOf(-s * ku, 0.0, s * cropW, 0.0, -s * kv, s * cropH - bandTop)
                }
                270 -> {
                    // u = W − dy·W/Dh, v = dx·H/Dw
                    val ku = cropW / displayH
                    val kv = cropH / displayW
                    doubleArrayOf(0.0, -s * ku, s * cropW, s * kv, 0.0, -bandTop)
                }
                else -> throw IllegalArgumentException("Unsupported page rotation $rotate.")
            }
        }
    }
}
