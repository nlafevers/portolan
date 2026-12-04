package com.portolan.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {
    // Tracks

    @Query("SELECT * FROM tracks ORDER BY startedMs DESC")
    fun observeTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun getTrack(id: Long): TrackEntity?

    /** Returns the new track's id. */
    @Insert
    suspend fun insertTrack(track: TrackEntity): Long

    @Update
    suspend fun updateTrack(track: TrackEntity)

    /** Deletes the track and all its points. */
    @Transaction
    suspend fun deleteTrack(track: TrackEntity) {
        deletePoints(track.id)
        deleteTrackRow(track)
    }

    @Delete
    suspend fun deleteTrackRow(track: TrackEntity)

    // Points

    @Insert
    suspend fun insertPoints(points: List<TrackPointEntity>)

    @Query("SELECT * FROM track_points WHERE trackId = :trackId ORDER BY seq")
    suspend fun getPoints(trackId: Long): List<TrackPointEntity>

    @Query("DELETE FROM track_points WHERE trackId = :trackId")
    suspend fun deletePoints(trackId: Long)

    // Overlays

    @Query("SELECT * FROM overlays ORDER BY importedMs DESC")
    fun observeOverlays(): Flow<List<OverlayEntity>>

    /** Returns the new overlay's id. */
    @Insert
    suspend fun insertOverlay(overlay: OverlayEntity): Long

    @Delete
    suspend fun deleteOverlay(overlay: OverlayEntity)
}
