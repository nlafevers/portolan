package com.portolan.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/** One recorded track. Room is an index; `Tracks/<name>.gpx` in the Portolan folder is the source of truth. */
@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val startedMs: Long,
    /** Null while the track is being recorded. */
    val endedMs: Long? = null,
    val distanceM: Double = 0.0,
    /** Document URI of the track's GPX file, once written. */
    val documentUri: String? = null,
)
