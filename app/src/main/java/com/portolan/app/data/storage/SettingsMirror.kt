package com.portolan.app.data.storage

import android.content.Context
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.portolan.app.data.settings.Settings
import com.portolan.app.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Mirrors [Settings] to `portolan-settings.json` at the root of the Portolan folder, so the
 * settings survive a reinstall or a move to a new phone. `folderUri` is `@Transient` and never
 * written. Calls [folder] on every write, so a newly chosen folder is picked up.
 */
class SettingsMirror(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val folder: suspend () -> PortolanFolder?,
) {
    private val started = AtomicBoolean(false)

    /** Starts collecting the settings in [scope]; later calls do nothing. */
    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope) {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            settingsRepository.settings
                .map { json.encodeToString(Settings.serializer(), it) }
                .debounce(DEBOUNCE_MS)
                .distinctUntilChanged()
                .collect { text ->
                    val target = folder() ?: return@collect
                    try {
                        write(target, text)
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not write $FILE_NAME", e)
                    }
                }
        }
    }

    /**
     * Reads `portolan-settings.json` from [target]'s root; null when it is missing or unreadable.
     * Blocking I/O: call from `Dispatchers.IO`.
     */
    fun read(target: PortolanFolder): Settings? {
        val file = root(target).findFile(FILE_NAME)?.takeIf { it.isFile } ?: return null
        return runCatching {
            val text = context.contentResolver.openInputStream(file.uri)?.use {
                it.readBytes().decodeToString()
            } ?: return null
            json.decodeFromString(Settings.serializer(), text)
        }.onFailure { Log.w(TAG, "Could not read $FILE_NAME", it) }.getOrNull()
    }

    private fun write(target: PortolanFolder, text: String) {
        val root = root(target)
        val file = root.findFile(FILE_NAME)?.takeIf { it.isFile }
            ?: root.createFile(MIME, FILE_NAME)
            ?: throw IOException("Could not create $FILE_NAME")
        val resolver = context.contentResolver
        val out = runCatching { resolver.openOutputStream(file.uri, "wt") }.getOrNull()
            ?: resolver.openOutputStream(file.uri, "w")
            ?: throw IOException("Could not open $FILE_NAME")
        out.use { it.write(text.encodeToByteArray()) }
    }

    private fun root(target: PortolanFolder): DocumentFile =
        DocumentFile.fromTreeUri(context, target.treeUri)
            ?: throw IOException("Not a folder: ${target.treeUri}")

    companion object {
        const val FILE_NAME = "portolan-settings.json"
        private const val MIME = "application/json"
        private const val DEBOUNCE_MS = 2000L
        private const val TAG = "SettingsMirror"

        /** Tolerates older and newer files: unknown keys are skipped, defaults are written. */
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
