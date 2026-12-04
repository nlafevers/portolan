package com.portolan.app.data.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.IOException

/** One file in a Portolan folder subfolder, as listed by [PortolanFolder.list]. */
data class FolderFile(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
)

/**
 * The user's Portolan folder, chosen with `OpenDocumentTree` and held through a persisted URI
 * permission. The files in it are the source of truth; Room and `filesDir` are caches.
 *
 * Every method does blocking I/O through the `ContentResolver`; call it from `Dispatchers.IO`.
 */
class PortolanFolder(private val context: Context, val treeUri: Uri) {

    private val root: DocumentFile =
        DocumentFile.fromTreeUri(context, treeUri) ?: throw IOException("Not a folder: $treeUri")

    /** Creates `Maps/`, `Tracks/` and `Overlays/` when they are missing. */
    fun ensureLayout() {
        for (sub in SUBFOLDERS) subfolder(sub, create = true)
    }

    /**
     * Creates an empty file named [name] in [sub] (created when missing) and returns its document
     * URI. When the name is taken, picks the first free `Name (2).ext`, `Name (3).ext`, …
     */
    fun createFile(sub: String, name: String, mime: String): Uri {
        val dir = subfolder(sub, create = true)
            ?: throw IOException("Could not create the $sub folder.")
        val taken = dir.listFiles().mapNotNull { it.name }.toSet()
        val free = freeName(name, taken)
        val file = dir.createFile(mime, free) ?: throw IOException("Could not create $free in $sub.")
        return file.uri
    }

    /** The files (not folders) in [sub]; empty when [sub] does not exist. */
    fun list(sub: String): List<FolderFile> {
        val dir = subfolder(sub, create = false) ?: return emptyList()
        return dir.listFiles().filter { it.isFile }.mapNotNull { f ->
            val name = f.name ?: return@mapNotNull null
            FolderFile(f.uri, name, f.length(), f.lastModified())
        }
    }

    /** Renames the document at [uri] to [name]; returns its (possibly new) URI, or null on failure. */
    fun rename(uri: Uri, name: String): Uri? =
        DocumentsContract.renameDocument(context.contentResolver, uri, name)

    /** Deletes the document at [uri]; returns false when it could not be deleted. */
    fun delete(uri: Uri): Boolean =
        DocumentsContract.deleteDocument(context.contentResolver, uri)

    /** Whether the document at [uri] still exists. */
    fun exists(uri: Uri): Boolean = DocumentFile.fromSingleUri(context, uri)?.exists() == true

    /** The display name of the document at [uri], or null when unknown. */
    fun nameOf(uri: Uri): String? = DocumentFile.fromSingleUri(context, uri)?.name

    private fun subfolder(sub: String, create: Boolean): DocumentFile? {
        val existing = root.findFile(sub)
        if (existing != null && existing.isDirectory) return existing
        if (!create) return null
        return root.createDirectory(sub)
    }

    companion object {
        const val MAPS = "Maps"
        const val TRACKS = "Tracks"
        const val OVERLAYS = "Overlays"
        val SUBFOLDERS = listOf(MAPS, TRACKS, OVERLAYS)

        /** `Name.pdf`, or the first of `Name (2).pdf`, `Name (3).pdf`, … not in [taken]. */
        fun freeName(name: String, taken: Set<String>): String {
            if (name !in taken) return name
            val dot = name.lastIndexOf('.')
            val base = if (dot > 0) name.substring(0, dot) else name
            val ext = if (dot > 0) name.substring(dot) else ""
            var n = 2
            while ("$base ($n)$ext" in taken) n++
            return "$base ($n)$ext"
        }

        /** Makes [title] safe as a file name (no path separators or reserved characters). */
        fun safeFileName(title: String): String {
            val cleaned = title
                .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
                .trim()
                .trim('.')
                .take(120)
                .trim()
            return cleaned.ifEmpty { "Map" }
        }
    }
}
