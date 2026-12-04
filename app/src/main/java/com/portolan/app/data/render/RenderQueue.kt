package com.portolan.app.data.render

import com.portolan.app.data.MapRepository
import com.portolan.app.data.db.MapEntity
import com.portolan.app.data.db.RenderState
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Renders page pyramids one map at a time in [scope] on [Dispatchers.Default].
 *
 * A map is queued whenever the map index holds it in [RenderState.PENDING] (import, folder
 * scan, retry), so callers only need to insert or reset a row. At start, maps left in
 * [RenderState.RENDERING] by a killed process have their `page/` folder wiped and go back to
 * [RenderState.PENDING], and so do maps already pending.
 */
class RenderQueue(
    private val scope: CoroutineScope,
    private val repository: MapRepository,
    private val renderer: PageRenderer,
) {
    private val channel = Channel<String>(Channel.UNLIMITED)
    private val queued = mutableSetOf<String>()
    private var started = false

    /** The map was deleted while it rendered. */
    private class MapGoneException : Exception()

    /** Starts the queue once; later calls do nothing. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch(Dispatchers.Default) {
            resetInterrupted()
            launch {
                repository.maps.collect { maps ->
                    maps.filter { it.renderState == RenderState.PENDING }.forEach { enqueue(it.id) }
                }
            }
            for (id in channel) {
                try {
                    renderOne(id)
                } finally {
                    synchronized(queued) { queued.remove(id) }
                }
            }
        }
    }

    /** Queues map [id] unless it is already waiting or rendering. */
    fun enqueue(id: String) {
        val added = synchronized(queued) { queued.add(id) }
        if (added) channel.trySend(id)
    }

    private suspend fun resetInterrupted() {
        repository.maps.first()
            .filter { it.renderState == RenderState.PENDING || it.renderState == RenderState.RENDERING }
            .forEach { map ->
                renderer.pageDir(map.id).deleteRecursively()
                if (map.renderState == RenderState.RENDERING) {
                    try {
                        updateRow(map.id) {
                            it.copy(renderState = RenderState.PENDING, renderProgress = 0f, pageLevels = 0)
                        }
                    } catch (_: MapGoneException) {
                        // Deleted meanwhile: nothing to reset.
                    }
                }
            }
    }

    private suspend fun renderOne(id: String) {
        // A stale index snapshot may queue a map that has since rendered: render PENDING only.
        val map = repository.get(id) ?: return
        if (map.renderState != RenderState.PENDING) return
        try {
            val row = updateRow(id) {
                it.copy(renderState = RenderState.RENDERING, renderProgress = 0f, pageLevels = 0, error = null)
            }
            val output = renderer.render(row) { fraction ->
                updateRow(id) { it.copy(renderProgress = fraction) }
            }
            updateRow(id) {
                it.copy(
                    renderState = RenderState.READY,
                    renderProgress = 1f,
                    pageLevels = output.pageLevels,
                    level0Scale = output.level0Scale,
                    error = null,
                    fileMissing = false,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: MapGoneException) {
            renderer.pageDir(id).parentFile?.deleteRecursively()
        } catch (e: MapFileMissingException) {
            fail(id, e.message, fileMissing = true)
        } catch (e: Exception) {
            fail(id, e.message ?: e.javaClass.simpleName)
        } catch (_: OutOfMemoryError) {
            fail(id, "Not enough memory to render this map.")
        }
    }

    private suspend fun fail(id: String, message: String?, fileMissing: Boolean? = null) {
        renderer.pageDir(id).deleteRecursively()
        try {
            updateRow(id) {
                it.copy(
                    renderState = RenderState.FAILED,
                    error = message ?: "The map could not be rendered.",
                    pageLevels = 0,
                    fileMissing = fileMissing ?: it.fileMissing,
                )
            }
        } catch (_: MapGoneException) {
            renderer.pageDir(id).parentFile?.deleteRecursively()
        }
    }

    /** Applies [change] to the current row of map [id], so concurrent edits (rename) survive. */
    private suspend fun updateRow(id: String, change: (MapEntity) -> MapEntity): MapEntity {
        val current = repository.get(id) ?: throw MapGoneException()
        val next = change(current)
        repository.update(next)
        return next
    }
}
