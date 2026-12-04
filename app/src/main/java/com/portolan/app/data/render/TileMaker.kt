package com.portolan.app.data.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.portolan.app.data.db.MapEntity
import com.portolan.app.domain.geo.GeoReference
import com.portolan.app.domain.geo.PagePoint
import com.portolan.app.domain.geo.WebMercator
import com.portolan.app.domain.tiles.MercatorBounds
import com.portolan.app.domain.tiles.PagePyramid
import com.portolan.app.domain.tiles.TileMath
import com.portolan.app.domain.tiles.TileWarp
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlinx.serialization.json.Json

/**
 * Makes 256-pixel Web Mercator PNG tiles of a READY map from its page pyramid, and caches them
 * under `<mapDir>/xyz/<crop>/<z>/<x>/<y>.png` (a zero-length file marks a tile with nothing on
 * it). Each output pixel is mapped into the pyramid through a [TileWarp] grid (bilinear inside
 * grid cells) and the chosen level is sampled bilinearly. Pixels outside the page, and outside
 * the neatline when cropping, are transparent. Safe to call from many threads at once.
 */
class TileMaker(private val mapDir: (String) -> File) {

    /** Everything about a map that every tile needs, parsed once. */
    private class Prepared(
        val georefJson: String,
        val cropBoxJson: String,
        val level0Scale: Double,
        val pageLevels: Int,
        val geo: GeoReference,
        val crop: DoubleArray,
        val pyramid: PagePyramid,
        /** Mercator box of the whole page ([0]) and of the neatline ([1]); null when unknown. */
        val bounds: Array<MercatorBounds?>,
    )

    private val prepared = ConcurrentHashMap<String, Prepared>()
    private val locks = ConcurrentHashMap<String, Any>()
    private val pageTiles = LruCache<String, Bitmap>(PAGE_TILE_CACHE)
    private val decodeOptions = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }

    /** `<mapDir>/xyz/<crop>/<z>/<x>/<y>.png`. */
    fun cacheFile(id: String, crop: Boolean, z: Int, x: Int, y: Int): File =
        File(mapDir(id), "xyz/${if (crop) 1 else 0}/$z/$x/$y.png")

    /**
     * PNG bytes of tile [z]/[x]/[y] of [map], or null when nothing of the map shows in it.
     * [map] must be READY. With [crop], everything outside the neatline is transparent.
     */
    fun tile(map: MapEntity, crop: Boolean, z: Int, x: Int, y: Int): ByteArray? {
        val file = cacheFile(map.id, crop, z, x, y)
        readCached(file)?.let { return it.bytes }
        val key = "${map.id}/${if (crop) 1 else 0}/$z/$x/$y"
        val lock = locks.computeIfAbsent(key) { Any() }
        try {
            synchronized(lock) {
                readCached(file)?.let { return it.bytes }
                val p = prepare(map)
                val tileBounds = TileMath.tileBoundsMeters(z, x, y)
                val footprint = p.bounds[if (crop) 1 else 0]
                if (footprint != null && !intersects(tileBounds, footprint)) return null
                val bytes = make(map.id, p, crop, z, x, y)
                writeAtomically(file, bytes ?: ByteArray(0))
                return bytes
            }
        } finally {
            locks.remove(key, lock)
        }
    }

    /** Forgets everything held in memory for map [id] (parsed georeference, decoded page tiles). */
    fun clear(id: String) {
        prepared.remove(id)
        val prefix = "$id/"
        for (k in pageTiles.snapshot().keys) if (k.startsWith(prefix)) pageTiles.remove(k)
    }

    private class Cached(val bytes: ByteArray?)

    /** The cached tile, or null when there is none yet ([Cached.bytes] is null for an empty tile). */
    private fun readCached(file: File): Cached? {
        if (!file.isFile) return null
        return try {
            val bytes = file.readBytes()
            Cached(if (bytes.isEmpty()) null else bytes)
        } catch (_: IOException) {
            null
        }
    }

    private fun prepare(map: MapEntity): Prepared {
        prepared[map.id]?.let { p ->
            if (p.georefJson == map.georefJson && p.cropBoxJson == map.cropBoxJson &&
                p.level0Scale == map.level0Scale && p.pageLevels == map.pageLevels
            ) {
                return p
            }
            clear(map.id)
        }
        require(map.level0Scale > 0 && map.pageLevels > 0) { "The map has no page pyramid." }
        val geo = json.decodeFromString(GeoReference.serializer(), map.georefJson)
        val crop = PageRenderer.parseCropBox(map.cropBoxJson)
        val pyramid = PagePyramid(
            level0Width = PageRenderer.pixelSize(crop[2] - crop[0], map.level0Scale),
            level0Height = PageRenderer.pixelSize(crop[3] - crop[1], map.level0Scale),
            levels = map.pageLevels,
            tileSize = PageRenderer.TILE,
        )
        val pageRing = listOf(
            PagePoint(crop[0], crop[1]), PagePoint(crop[2], crop[1]),
            PagePoint(crop[2], crop[3]), PagePoint(crop[0], crop[3]),
        )
        val pageBounds = mercatorBounds(geo, pageRing)
        val neatBounds = if (geo.neatline.size >= 3) mercatorBounds(geo, geo.neatline) else pageBounds
        val p = Prepared(
            map.georefJson, map.cropBoxJson, map.level0Scale, map.pageLevels,
            geo, crop, pyramid, arrayOf(pageBounds, neatBounds),
        )
        prepared[map.id] = p
        return p
    }

    /** Mercator box of [ring] with every edge densified, so curved edges are covered; null on failure. */
    private fun mercatorBounds(geo: GeoReference, ring: List<PagePoint>): MercatorBounds? = runCatching {
        var minX = Double.POSITIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            for (s in 0 until EDGE_SAMPLES) {
                val t = s.toDouble() / EDGE_SAMPLES
                val ll = geo.pageToLatLon(PagePoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
                val (mx, my) = WebMercator.toMeters(ll)
                if (!mx.isFinite() || !my.isFinite()) return@runCatching null
                if (mx < minX) minX = mx
                if (mx > maxX) maxX = mx
                if (my < minY) minY = my
                if (my > maxY) maxY = my
            }
        }
        if (minX > maxX) return@runCatching null
        // Pad by 1 % so a tile that only grazes the edge is still made.
        val padX = (maxX - minX) * 0.01
        val padY = (maxY - minY) * 0.01
        MercatorBounds(minX - padX, minY - padY, maxX + padX, maxY + padY)
    }.getOrNull()

    private fun intersects(a: MercatorBounds, b: MercatorBounds): Boolean =
        a.minX < b.maxX && b.minX < a.maxX && a.minY < b.maxY && b.minY < a.maxY

    /** Renders the tile; null when every pixel is transparent. */
    private fun make(id: String, p: Prepared, crop: Boolean, z: Int, x: Int, y: Int): ByteArray? {
        val step = GRID_STEP
        val n = TileWarp.nodesPerSide(step)
        val grid = TileWarp.grid(p.geo, p.crop, 0, p.level0Scale, z, x, y, step)

        // Level-0 pixels per output pixel: mean grid edge length / step.
        var sum = 0.0
        var count = 0
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (j in 0 until n) {
            for (i in 0 until n) {
                val k = (j * n + i) * 2
                val gx = grid[k]
                val gy = grid[k + 1]
                if (gx.isNaN() || gy.isNaN()) continue
                if (gx < minX) minX = gx
                if (gx > maxX) maxX = gx
                if (gy < minY) minY = gy
                if (gy > maxY) maxY = gy
                if (i + 1 < n && !grid[k + 2].isNaN() && !grid[k + 3].isNaN()) {
                    sum += hypot((grid[k + 2] - gx).toDouble(), (grid[k + 3] - gy).toDouble()); count++
                }
                if (j + 1 < n) {
                    val kd = k + n * 2
                    if (!grid[kd].isNaN() && !grid[kd + 1].isNaN()) {
                        sum += hypot((grid[kd] - gx).toDouble(), (grid[kd + 1] - gy).toDouble()); count++
                    }
                }
            }
        }
        if (minX > maxX) return null
        val w0 = p.pyramid.level0Width.toFloat()
        val h0 = p.pyramid.level0Height.toFloat()
        if (maxX < 0f || maxY < 0f || minX > w0 || minY > h0) return null
        val perOutput = if (count > 0) sum / count / step else 1.0

        // Pick the level, coarsening if the window of level pixels needed would be huge.
        var level = p.pyramid.levelFor(perOutput)
        var wx0 = 0
        var wy0 = 0
        var ww = 0
        var wh = 0
        while (true) {
            val f = (1 shl level).toFloat()
            val (lw, lh) = p.pyramid.levelSize(level)
            wx0 = floor(minX / f - 1f).toInt().coerceIn(0, lw - 1)
            wy0 = floor(minY / f - 1f).toInt().coerceIn(0, lh - 1)
            val wx1 = ceil(maxX / f + 1f).toInt().coerceIn(wx0 + 1, lw)
            val wy1 = ceil(maxY / f + 1f).toInt().coerceIn(wy0 + 1, lh)
            ww = wx1 - wx0
            wh = wy1 - wy0
            if (ww.toLong() * wh <= MAX_WINDOW_PIXELS || level == p.pyramid.levels - 1) break
            level++
        }
        val (levelW, levelH) = p.pyramid.levelSize(level)
        val window = IntArray(ww * wh)
        fillWindow(id, level, p.pyramid, window, wx0, wy0, ww, wh)

        val size = TileMath.TILE_SIZE
        val out = IntArray(size * size)
        val invF = 1f / (1 shl level)
        val invScale = 1.0 / p.level0Scale
        val cropX0 = p.crop[0]
        val cropY1 = p.crop[3]
        val checkNeatline = crop && p.geo.neatline.size >= 3
        val maxIx = minOf(levelW - 1, wx0 + ww - 1)
        val maxIy = minOf(levelH - 1, wy0 + wh - 1)
        val invStep = 1f / step
        var any = false
        for (py in 0 until size) {
            val v = (py + 0.5f) * invStep
            val cj = v.toInt()
            val fv = v - cj
            for (px in 0 until size) {
                val u = (px + 0.5f) * invStep
                val ci = u.toInt()
                val fu = u - ci
                val k00 = (cj * n + ci) * 2
                val k01 = k00 + n * 2
                val w00 = (1 - fu) * (1 - fv)
                val w10 = fu * (1 - fv)
                val w01 = (1 - fu) * fv
                val w11 = fu * fv
                val gx = grid[k00] * w00 + grid[k00 + 2] * w10 + grid[k01] * w01 + grid[k01 + 2] * w11
                val gy = grid[k00 + 1] * w00 + grid[k00 + 3] * w10 + grid[k01 + 1] * w01 + grid[k01 + 3] * w11
                val o = py * size + px
                if (gx.isNaN() || gy.isNaN() || gx < 0f || gy < 0f || gx > w0 || gy > h0) {
                    out[o] = 0
                    continue
                }
                if (checkNeatline &&
                    !TileWarp.insideNeatline(p.geo, gx * invScale + cropX0, cropY1 - gy * invScale)
                ) {
                    out[o] = 0
                    continue
                }
                // Bilinear sample of the level image (pixel centres at i + 0.5).
                val sx = (gx * invF - 0.5f).coerceIn(wx0.toFloat(), maxIx.toFloat())
                val sy = (gy * invF - 0.5f).coerceIn(wy0.toFloat(), maxIy.toFloat())
                val ix = sx.toInt()
                val iy = sy.toInt()
                val fx = sx - ix
                val fy = sy - iy
                val ix1 = if (ix < maxIx) ix + 1 else ix
                val iy1 = if (iy < maxIy) iy + 1 else iy
                val r0 = (iy - wy0) * ww
                val r1 = (iy1 - wy0) * ww
                out[o] = mix(
                    window[r0 + ix - wx0], window[r0 + ix1 - wx0],
                    window[r1 + ix - wx0], window[r1 + ix1 - wx0],
                    fx, fy,
                )
                any = true
            }
        }
        if (!any) return null

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            bitmap.setPixels(out, 0, size, 0, 0, size, size)
            val bytes = ByteArrayOutputStream(64 * 1024)
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)) throw IOException("Could not encode tile.")
            return bytes.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /** Copies level [level] pixels of the window ([x0], [y0], [w] × [h]) into [window]. */
    private fun fillWindow(id: String, level: Int, pyramid: PagePyramid, window: IntArray, x0: Int, y0: Int, w: Int, h: Int) {
        val t = pyramid.tileSize
        val (c0, r0) = pyramid.tileIndex(level, x0, y0)
        val (c1, r1) = pyramid.tileIndex(level, x0 + w - 1, y0 + h - 1)
        for (row in r0..r1) {
            for (col in c0..c1) {
                val bitmap = pageTile(id, level, row, col)
                val ix0 = maxOf(x0, col * t)
                val iy0 = maxOf(y0, row * t)
                val ix1 = minOf(x0 + w, col * t + bitmap.width)
                val iy1 = minOf(y0 + h, row * t + bitmap.height)
                if (ix1 <= ix0 || iy1 <= iy0) continue
                bitmap.getPixels(
                    window, (iy0 - y0) * w + (ix0 - x0), w,
                    ix0 - col * t, iy0 - row * t, ix1 - ix0, iy1 - iy0,
                )
            }
        }
    }

    private fun pageTile(id: String, level: Int, row: Int, col: Int): Bitmap {
        val key = "$id/$level/$row/$col"
        pageTiles.get(key)?.let { return it }
        val file = File(PageRenderer.levelDir(File(mapDir(id), "page"), level), PageRenderer.tileName(row, col))
        val bitmap = BitmapFactory.decodeFile(file.path, decodeOptions)
            ?: throw IOException("Could not read page tile L$level/${file.name}.")
        pageTiles.put(key, bitmap)
        return bitmap
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        val dir = file.parentFile ?: return
        if (!dir.isDirectory && !dir.mkdirs()) return
        val tmp = File(dir, file.name + ".tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) tmp.delete()
        } catch (_: IOException) {
            tmp.delete()
        }
    }

    companion object {
        /** Output pixels between [TileWarp] grid nodes. */
        const val GRID_STEP = 16

        /** Decoded page tiles kept in memory. */
        const val PAGE_TILE_CACHE = 48

        private const val EDGE_SAMPLES = 8
        private const val MAX_WINDOW_PIXELS = 2048L * 2048L
        private val json = Json { ignoreUnknownKeys = true }

        /** Bilinear blend of four ARGB pixels by fractions [fx], [fy]. */
        private fun mix(c00: Int, c10: Int, c01: Int, c11: Int, fx: Float, fy: Float): Int {
            if (c00 == c10 && c00 == c01 && c00 == c11) return c00
            val w00 = (1 - fx) * (1 - fy)
            val w10 = fx * (1 - fy)
            val w01 = (1 - fx) * fy
            val w11 = fx * fy
            var result = 0
            var shift = 0
            while (shift < 32) {
                val v = ((c00 ushr shift) and 0xFF) * w00 + ((c10 ushr shift) and 0xFF) * w10 +
                    ((c01 ushr shift) and 0xFF) * w01 + ((c11 ushr shift) and 0xFF) * w11
                result = result or (((v + 0.5f).toInt().coerceIn(0, 255)) shl shift)
                shift += 8
            }
            return result
        }
    }
}
