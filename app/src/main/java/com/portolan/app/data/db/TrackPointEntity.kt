package com.portolan.app.data.db

import androidx.room.Entity

/** One kept fix of a track, in recording order (`seq`). */
@Entity(tableName = "track_points", primaryKeys = ["trackId", "seq"])
data class TrackPointEntity(
    val trackId: Long,
    val seq: Int,
    val lat: Double,
    val lon: Double,
    val ele: Double? = null,
    val timeMs: Long,
    val accuracyM: Float,
)
