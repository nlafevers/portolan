package com.portolan.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Render state of a map's page pyramid. Names are the stored format; never rename them. */
enum class RenderState { PENDING, RENDERING, READY, FAILED }

/** One imported map. Room is an index; the PDF in the Portolan folder is the source of truth. */
@Entity(tableName = "maps")
data class MapEntity(
    /** UUID. */
    @PrimaryKey val id: String,
    val title: String,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val importedAtMs: Long,
    val lastOpenedMs: Long? = null,
    val pageIndex: Int,
    val cropBoxJson: String,
    val rotate: Int,
    /** Serialized `GeoReference`. */
    val georefJson: String,
    val renderState: RenderState = RenderState.PENDING,
    val renderProgress: Float = 0f,
    val pageLevels: Int = 0,
    /** Pixels per PDF point at pyramid level 0. */
    val level0Scale: Double = 0.0,
    val error: String? = null,
    /** Document URI of the PDF in the Portolan folder. */
    val documentUri: String,
    val fileMissing: Boolean = false,
)
