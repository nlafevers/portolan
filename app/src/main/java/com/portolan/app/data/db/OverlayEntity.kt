package com.portolan.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/** One imported GPX overlay. The file in `Overlays/` is the source of truth; `geojson` is its display cache. */
@Entity(tableName = "overlays")
data class OverlayEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** GeoJSON FeatureCollection of the overlay's lines and waypoints. */
    val geojson: String,
    val importedMs: Long,
    val documentUri: String,
)
