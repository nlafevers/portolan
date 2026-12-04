package com.portolan.app.data.importer

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import com.portolan.app.data.MapRepository
import com.portolan.app.data.db.MapEntity
import com.portolan.app.data.db.RenderState
import com.portolan.app.data.storage.PortolanFolder
import com.portolan.app.domain.geo.GeoPdfInspector
import com.portolan.app.domain.geo.GeoReference
import com.portolan.app.domain.geo.InspectResult
import com.portolan.app.domain.pdf.ChannelByteSource
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Imports map PDFs into the index. Neither entry point throws except for [CancellationException];
 * every other failure becomes [ImportResult.Failed] with a short sentence for the user.
 */
class MapImporter(
    private val context: Context,
    private val mapRepository: MapRepository,
    private val portolanFolder: suspend () -> PortolanFolder?,
) {
    private val resolver: ContentResolver get() = context.contentResolver

    /**
     * Imports a PDF from outside the Portolan folder (share, picker, web link, QR): copies it to
     * a temp file while hashing it, checks for a duplicate, inspects it, then writes it into
     * `Maps/<title>.pdf` in the Portolan folder and adds a PENDING map row.
     *
     * @param displayName the file name to fall back on for the title; queried from [uri] when null.
     */
    suspend fun importExternal(uri: Uri, displayName: String?): ImportResult = withContext(Dispatchers.IO) {
        var temp: File? = null
        var created: Uri? = null
        var folder: PortolanFolder? = null
        try {
            folder = portolanFolder() ?: return@withContext ImportResult.Failed(NO_FOLDER)
            val tmp = File(context.cacheDir, "import-${UUID.randomUUID()}.pdf")
            temp = tmp
            val (sha, size) = openInput(uri).use { input -> tmp.outputStream().use { copyHashing(input, it) } }

            mapRepository.findBySha(sha)?.let { return@withContext ImportResult.Duplicate(it.id) }

            val inspected = GeoPdfInspector.inspect(ChannelByteSource(FileInputStream(tmp).channel))
            val geo = when (inspected) {
                is InspectResult.Georeferenced -> inspected
                else -> return@withContext nonMapResult(inspected)
            }

            val name = displayName ?: queryName(uri)
            val title = geo.title ?: name?.let(::stripPdf)?.takeIf { it.isNotBlank() } ?: "Map"
            val target = folder.createFile(
                PortolanFolder.MAPS,
                PortolanFolder.safeFileName(title) + ".pdf",
                PDF_MIME,
            )
            created = target
            (resolver.openOutputStream(target, "w") ?: throw IOException("Could not write the map file."))
                .use { out -> tmp.inputStream().use { it.copyTo(out) } }
            tmp.delete()
            temp = null

            val fileName = folder.nameOf(target) ?: (PortolanFolder.safeFileName(title) + ".pdf")
            val id = insertMap(geo, title, fileName, sha, size, target)
            created = null
            ImportResult.Imported(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ImportResult.Failed(messageFor(e))
        } finally {
            temp?.delete()
            created?.let { uri -> runCatching { folder?.delete(uri) } }
        }
    }

    /**
     * Imports a PDF that is already in the Portolan folder (used by the folder scan): the same
     * checks as [importExternal], reading the file in place without copying it.
     */
    suspend fun importInFolder(documentUri: Uri): ImportResult = withContext(Dispatchers.IO) {
        try {
            val (sha, size) = openInput(documentUri).use { copyHashing(it, DiscardingOutputStream) }

            mapRepository.findBySha(sha)?.let { return@withContext ImportResult.Duplicate(it.id) }

            val pfd = resolver.openFileDescriptor(documentUri, "r")
                ?: throw FileNotFoundException("Could not open the map file.")
            val inspected = pfd.use {
                GeoPdfInspector.inspect(ChannelByteSource(FileInputStream(it.fileDescriptor).channel))
            }
            val geo = when (inspected) {
                is InspectResult.Georeferenced -> inspected
                else -> return@withContext nonMapResult(inspected)
            }

            val fileName = queryName(documentUri) ?: "Map.pdf"
            val title = geo.title ?: stripPdf(fileName).takeIf { it.isNotBlank() } ?: "Map"
            ImportResult.Imported(insertMap(geo, title, fileName, sha, size, documentUri))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ImportResult.Failed(messageFor(e))
        }
    }

    private suspend fun insertMap(
        geo: InspectResult.Georeferenced,
        title: String,
        fileName: String,
        sha: String,
        size: Long,
        documentUri: Uri,
    ): String {
        val id = UUID.randomUUID().toString()
        mapRepository.insert(
            MapEntity(
                id = id,
                title = title,
                fileName = fileName,
                sha256 = sha,
                sizeBytes = size,
                importedAtMs = System.currentTimeMillis(),
                pageIndex = geo.pageIndex,
                cropBoxJson = Json.encodeToString(geo.cropBox.toList()),
                rotate = geo.rotate,
                georefJson = Json.encodeToString(GeoReference.serializer(), geo.geo),
                renderState = RenderState.PENDING,
                documentUri = documentUri.toString(),
            ),
        )
        return id
    }

    private fun nonMapResult(result: InspectResult): ImportResult = when (result) {
        InspectResult.NotGeoreferenced -> ImportResult.NotGeoreferenced
        is InspectResult.Unsupported -> ImportResult.Unsupported(result.reason)
        is InspectResult.Unreadable -> ImportResult.Failed(result.reason)
        is InspectResult.Georeferenced -> error("not a failure")
    }

    private fun openInput(uri: Uri): InputStream =
        resolver.openInputStream(uri) ?: throw FileNotFoundException("Could not open the file.")

    /** Copies [input] to [output]; returns the lowercase hex SHA-256 and the byte count. */
    private fun copyHashing(input: InputStream, output: OutputStream): Pair<String, Long> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
            output.write(buffer, 0, n)
            total += n
        }
        return digest.digest().joinToString("") { "%02x".format(it) } to total
    }

    private fun queryName(uri: Uri): String? {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return uri.lastPathSegment
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun stripPdf(name: String): String =
        if (name.endsWith(".pdf", ignoreCase = true)) name.dropLast(4).trim() else name.trim()

    private fun messageFor(e: Exception): String = when {
        e is SecurityException -> "Portolan doesn't have permission to read or write that file."
        isDiskFull(e) -> "There isn't enough free storage to import this map."
        e is FileNotFoundException -> "The file could not be opened."
        e is IOException -> "The map could not be read or saved."
        else -> "The map could not be imported."
    }

    private fun isDiskFull(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is ErrnoException && t.errno == OsConstants.ENOSPC) return true
            if (t.message?.contains("ENOSPC") == true || t.message?.contains("No space left") == true) return true
            t = t.cause
        }
        return false
    }

    /** `OutputStream.nullOutputStream()` needs API 33; minSdk is 26. */
    private object DiscardingOutputStream : OutputStream() {
        override fun write(b: Int) = Unit

        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }

    companion object {
        const val PDF_MIME = "application/pdf"
        const val NO_FOLDER = "Choose your Portolan folder first."
    }
}
