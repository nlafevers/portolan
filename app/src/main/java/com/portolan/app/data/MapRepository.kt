package com.portolan.app.data

import android.net.Uri
import com.portolan.app.data.db.MapDao
import com.portolan.app.data.db.MapEntity
import com.portolan.app.data.storage.PortolanFolder
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Access to the map index, plus the files that belong to each map: its page pyramid and tile
 * cache under `filesDir/maps/<id>/`, and its PDF in the Portolan folder.
 */
class MapRepository(
    private val dao: MapDao,
    private val filesDir: File,
    private val portolanFolder: suspend () -> PortolanFolder?,
) {
    val maps: Flow<List<MapEntity>> = dao.observeAll()

    suspend fun get(id: String): MapEntity? = dao.get(id)

    suspend fun findBySha(sha: String): MapEntity? = dao.findBySha(sha)

    suspend fun insert(map: MapEntity) = dao.insert(map)

    suspend fun update(map: MapEntity) = dao.update(map)

    suspend fun delete(map: MapEntity) = dao.delete(map)

    /** `filesDir/maps/<id>/`: the map's page pyramid and tile cache. */
    fun mapDir(id: String): File = File(File(filesDir, "maps"), id)

    /**
     * Deletes map [id]: its row, everything under [mapDir], and, when [deleteFile], its PDF in the
     * Portolan folder. Returns false when the PDF should have been deleted but could not be.
     */
    suspend fun delete(id: String, deleteFile: Boolean): Boolean = withContext(Dispatchers.IO) {
        val map = dao.get(id) ?: return@withContext true
        dao.delete(map)
        mapDir(id).deleteRecursively()
        if (!deleteFile) return@withContext true
        try {
            val folder = portolanFolder() ?: return@withContext false
            folder.delete(Uri.parse(map.documentUri))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Renames map [id] to [title] and its PDF to `<title>.pdf`. The row is renamed even when the
     * file cannot be (no folder, file missing, name taken); returns whether the file was renamed.
     */
    suspend fun rename(id: String, title: String): Boolean = withContext(Dispatchers.IO) {
        val map = dao.get(id) ?: return@withContext false
        val newTitle = title.trim().ifEmpty { map.title }
        val renamed: Uri? = try {
            portolanFolder()?.rename(Uri.parse(map.documentUri), PortolanFolder.safeFileName(newTitle) + ".pdf")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val fileName = if (renamed != null) PortolanFolder.safeFileName(newTitle) + ".pdf" else map.fileName
        dao.update(
            map.copy(
                title = newTitle,
                fileName = fileName,
                documentUri = renamed?.toString() ?: map.documentUri,
            ),
        )
        renamed != null
    }
}
