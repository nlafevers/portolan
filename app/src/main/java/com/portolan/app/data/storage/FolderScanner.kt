package com.portolan.app.data.storage

import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.portolan.app.data.MapRepository
import com.portolan.app.data.importer.ImportResult
import com.portolan.app.data.importer.MapImporter
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** What one [FolderScanner.scan] did. */
data class ScanSummary(
    /** Maps newly added to the index. */
    val added: Int = 0,
    /** PDFs that could not be read; they are retried on the next scan. */
    val failed: Int = 0,
    /** Maps whose PDF is missing from the folder after the scan. */
    val missing: Int = 0,
)

/**
 * Finds the map PDFs in the Portolan folder's `Maps/` and adds the new ones to the index, in
 * place, through [MapImporter.importInFolder]. A file is new when its `(name, size, lastModified)`
 * is not in the scan index, a JSON list kept in DataStore under [INDEX_KEY]. On a fresh install
 * that index is empty, so every map in the folder is imported (and rendered) again.
 *
 * Also sets [com.portolan.app.data.db.MapEntity.fileMissing] on maps whose PDF is gone and clears
 * it when the PDF returns. GPX files in `Tracks/` and `Overlays/` are not touched.
 */
class FolderScanner(
    private val portolanFolder: suspend () -> PortolanFolder?,
    private val mapImporter: MapImporter,
    private val mapRepository: MapRepository,
    private val dataStore: DataStore<Preferences>,
) {
    private val mutex = Mutex()

    /**
     * Scans the folder once; concurrent calls run one after another. Never throws except for
     * [CancellationException]; returns an empty summary when no folder is usable.
     */
    suspend fun scan(): ScanSummary = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                scanLocked()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ScanSummary()
            }
        }
    }

    private suspend fun scanLocked(): ScanSummary {
        val folder = portolanFolder() ?: return ScanSummary()
        val files = folder.list(PortolanFolder.MAPS).filter { it.name.endsWith(".pdf", ignoreCase = true) }
        val index = readIndex()
        val knownUris = mapRepository.maps.first().map { it.documentUri }.toSet()

        val recorded = HashSet<String>()
        var added = 0
        var failed = 0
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
                is ImportResult.Duplicate,
                ImportResult.NotGeoreferenced,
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
        return ScanSummary(added = added, failed = failed, missing = missing)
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
        /** The scan index: a JSON list of `name|size|lastModified` strings. */
        val INDEX_KEY = stringPreferencesKey("folderScanIndex")

        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = ListSerializer(String.serializer())
    }
}
