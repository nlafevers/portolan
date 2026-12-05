package com.portolan.app.data.storage

import android.content.ContentResolver
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.portolan.app.data.MapRepository
import com.portolan.app.data.db.OverlayEntity
import com.portolan.app.data.db.TrackDao
import com.portolan.app.data.db.TrackEntity
import com.portolan.app.data.db.TrackPointEntity
import com.portolan.app.data.importer.ImportResult
import com.portolan.app.data.importer.MapImporter
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.gpx.Gpx
import com.portolan.app.domain.gpx.GpxData
import com.portolan.app.domain.nav.Geodesy
import java.io.IOException
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** What one [FolderScanner.scan] did. */
data class ScanSummary(
    /** Maps newly added to the index. */
    val added: Int = 0,
    /** PDFs that could not be read; they are retried on the next scan. */
    val failed: Int = 0,
    /** Maps whose PDF is missing from the folder after the scan. */
    val missing: Int = 0,
    /** Names of PDFs found new in this scan that have no map coordinates; they are not retried. */
    val notGeoreferenced: List<String> = emptyList(),
)

/**
 * Finds the map PDFs in the Portolan folder's `Maps/` and adds the new ones to the index, in
 * place, through [MapImporter.importInFolder]. A file is new when its `(name, size, lastModified)`
 * is not in the scan index, a JSON list kept in DataStore under [INDEX_KEY]. On a fresh install
 * that index is empty, so every map in the folder is imported (and rendered) again.
 *
 * Also sets [com.portolan.app.data.db.MapEntity.fileMissing] on maps whose PDF is gone and clears
 * it when the PDF returns.
 *
 * Then indexes the GPX files ([scanGpx]): every GPX file in `Tracks/` and `Overlays/` not yet in
 * Room is read with [Gpx.read] and added as a track or an overlay, so both come back after a
 * reinstall; rows whose file is gone are dropped.
 */
class FolderScanner(
    private val portolanFolder: suspend () -> PortolanFolder?,
    private val mapImporter: MapImporter,
    private val mapRepository: MapRepository,
    private val dataStore: DataStore<Preferences>,
    private val trackDao: TrackDao,
    private val contentResolver: ContentResolver,
) {
    private val mutex = Mutex()

    /**
     * Scans the folder once; concurrent calls run one after another. Never throws except for
     * [CancellationException]; returns an empty summary when no folder is usable.
     */
    suspend fun scan(): ScanSummary = mutex.withLock {
        withContext(Dispatchers.IO) {
            val summary = try {
                scanLocked()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ScanSummary()
            }
            gpxLocked()
            summary
        }
    }

    /** Indexes only the GPX files of `Tracks/` and `Overlays/` (see the class comment). */
    suspend fun scanGpx() = mutex.withLock {
        withContext(Dispatchers.IO) { gpxLocked() }
    }

    private suspend fun gpxLocked() {
        try {
            val folder = portolanFolder() ?: return
            indexTracks(folder)
            indexOverlays(folder)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A broken folder or file must not stop the scan; the next scan tries again.
        }
    }

    private suspend fun indexTracks(folder: PortolanFolder) {
        val files = folder.list(PortolanFolder.TRACKS).filter { it.name.endsWith(GPX, ignoreCase = true) }
        val listed = files.map { it.uri.toString() }.toSet()
        val tracks = trackDao.observeTracks().first()
        // Drop finished tracks whose file is gone. A track being recorded, or one written while
        // no folder was usable (no documentUri), is kept.
        for (track in tracks) {
            val uri = track.documentUri ?: continue
            if (track.endedMs == null || uri in listed) continue
            if (!runCatching { folder.exists(Uri.parse(uri)) }.getOrDefault(false)) trackDao.deleteTrack(track)
        }
        val known = tracks.mapNotNull { it.documentUri }.toSet()
        // A track being recorded may have created its file before storing the file's URI.
        val recording = tracks.filter { it.endedMs == null }
            .map { PortolanFolder.safeFileName(it.name) + GPX }.toSet()
        for (file in files) {
            if (file.uri.toString() in known || file.name in recording) continue
            val text = runCatching { readText(file.uri) }.getOrNull() ?: continue
            val data = runCatching { Gpx.read(text) }.getOrNull() ?: continue
            val points = data.tracks.flatten()
            if (points.isEmpty()) continue
            val (firstMs, lastMs) = trackTimes(text) ?: (file.lastModifiedMs to file.lastModifiedMs)
            var distance = 0.0
            for (line in data.tracks) {
                for (i in 1 until line.size) distance += Geodesy.distanceM(line[i - 1], line[i])
            }
            val id = trackDao.insertTrack(
                TrackEntity(
                    name = file.name.dropLast(GPX.length),
                    startedMs = firstMs,
                    endedMs = lastMs,
                    distanceM = distance,
                    documentUri = file.uri.toString(),
                ),
            )
            // The reader keeps no times; every point carries the track's start time.
            trackDao.insertPoints(
                points.mapIndexed { i, p -> TrackPointEntity(id, i, p.lat, p.lon, null, firstMs, 0f) },
            )
        }
    }

    private suspend fun indexOverlays(folder: PortolanFolder) {
        val files = folder.list(PortolanFolder.OVERLAYS).filter { it.name.endsWith(GPX, ignoreCase = true) }
        val listed = files.map { it.uri.toString() }.toSet()
        val overlays = trackDao.observeOverlays().first()
        for (overlay in overlays) {
            if (overlay.documentUri in listed) continue
            if (!runCatching { folder.exists(Uri.parse(overlay.documentUri)) }.getOrDefault(false)) {
                trackDao.deleteOverlay(overlay)
            }
        }
        val known = overlays.map { it.documentUri }.toSet()
        for (file in files) {
            if (file.uri.toString() in known) continue
            val text = runCatching { readText(file.uri) }.getOrNull() ?: continue
            val data = runCatching { Gpx.read(text) }.getOrNull() ?: continue
            if (data.tracks.isEmpty() && data.waypoints.isEmpty()) continue
            trackDao.insertOverlay(
                OverlayEntity(
                    name = file.name.dropLast(GPX.length),
                    geojson = overlayGeoJson(data),
                    importedMs = file.lastModifiedMs,
                    documentUri = file.uri.toString(),
                ),
            )
        }
    }

    private fun readText(uri: Uri): String {
        val bytes = contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_GPX_BYTES) throw IOException("GPX file too large")
            }
            out.toByteArray()
        } ?: throw IOException("Could not open $uri")
        return String(bytes, Charsets.UTF_8)
    }

    private suspend fun scanLocked(): ScanSummary {
        val folder = portolanFolder() ?: return ScanSummary()
        val files = folder.list(PortolanFolder.MAPS).filter { it.name.endsWith(".pdf", ignoreCase = true) }
        val index = readIndex()
        val knownUris = mapRepository.maps.first().map { it.documentUri }.toSet()

        val recorded = HashSet<String>()
        var added = 0
        var failed = 0
        val notGeoreferenced = ArrayList<String>()
        for (file in files) {
            val key = keyOf(file)
            if (key in index) {
                recorded += key
                continue
            }
            if (file.uri.toString() in knownUris) {
                // Already in the index under this document; just remember the file.
                recorded += key
                continue
            }
            when (mapImporter.importInFolder(file.uri)) {
                is ImportResult.Imported -> {
                    added++
                    recorded += key
                }
                ImportResult.NotGeoreferenced -> {
                    notGeoreferenced += file.name
                    recorded += key
                }
                is ImportResult.Duplicate,
                is ImportResult.Unsupported,
                -> recorded += key
                is ImportResult.Failed -> failed++
            }
        }
        // Keys of files no longer in the folder drop out of the index here.
        if (recorded != index) writeIndex(recorded)

        val listed = files.map { it.uri.toString() }.toSet()
        var missing = 0
        for (map in mapRepository.maps.first()) {
            val present = map.documentUri in listed ||
                runCatching { folder.exists(Uri.parse(map.documentUri)) }.getOrDefault(false)
            if (!present) missing++
            if (map.fileMissing == present) mapRepository.update(map.copy(fileMissing = !present))
        }
        return ScanSummary(added = added, failed = failed, missing = missing, notGeoreferenced = notGeoreferenced)
    }

    private suspend fun readIndex(): Set<String> {
        val raw = dataStore.data.first()[INDEX_KEY] ?: return emptySet()
        return runCatching { json.decodeFromString(serializer, raw).toSet() }.getOrDefault(emptySet())
    }

    private suspend fun writeIndex(keys: Set<String>) {
        val raw = json.encodeToString(serializer, keys.sorted())
        dataStore.edit { it[INDEX_KEY] = raw }
    }

    private fun keyOf(file: FolderFile): String = "${file.name}|${file.sizeBytes}|${file.lastModifiedMs}"

    companion object {
        private const val GPX = ".gpx"

        /** GPX files larger than this are not read (a phone track of a week is a few MB). */
        const val MAX_GPX_BYTES = 50L * 1024 * 1024

        /**
         * The first and last `<time>` after the first `trkpt` of a GPX document, in epoch
         * milliseconds, or null when there are none ([Gpx.read] keeps no times).
         */
        fun trackTimes(text: String): Pair<Long, Long>? {
            val start = text.indexOf("<trkpt").takeIf { it >= 0 } ?: return null
            val times = TIME.findAll(text, start).mapNotNull {
                runCatching { Instant.parse(it.groupValues[1].trim()).toEpochMilli() }.getOrNull()
            }.toList()
            if (times.isEmpty()) return null
            return times.min() to times.max()
        }

        private val TIME = Regex("<(?:\\w+:)?time>([^<]+)</(?:\\w+:)?time>")

        /**
         * [data] as a GeoJSON FeatureCollection for [OverlayEntity.geojson]: one `LineString` per
         * track segment or route (property `kind` = `line`), and one `Point` per waypoint
         * (`kind` = `waypoint`, `name`).
         */
        fun overlayGeoJson(data: GpxData): String {
            fun position(p: LatLon): JsonArray = buildJsonArray { add(p.lon); add(p.lat) }
            val features = buildJsonArray {
                for (line in data.tracks) {
                    if (line.size < 2) continue
                    add(
                        buildJsonObject {
                            put("type", "Feature")
                            putJsonObject("properties") { put("kind", "line") }
                            putJsonObject("geometry") {
                                put("type", "LineString")
                                putJsonArray("coordinates") { line.forEach { add(position(it)) } }
                            }
                        },
                    )
                }
                for ((name, p) in data.waypoints) {
                    add(
                        buildJsonObject {
                            put("type", "Feature")
                            putJsonObject("properties") {
                                put("kind", "waypoint")
                                put("name", JsonPrimitive(name))
                            }
                            putJsonObject("geometry") {
                                put("type", "Point")
                                put("coordinates", position(p))
                            }
                        },
                    )
                }
            }
            return buildJsonObject {
                put("type", "FeatureCollection")
                put("features", features)
            }.toString()
        }

        /** The scan index: a JSON list of `name|size|lastModified` strings. */
        val INDEX_KEY = stringPreferencesKey("folderScanIndex")

        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = ListSerializer(String.serializer())
    }
}
