package com.portolan.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MapDao {
    @Query("SELECT * FROM maps ORDER BY importedAtMs DESC")
    fun observeAll(): Flow<List<MapEntity>>

    @Query("SELECT * FROM maps WHERE id = :id")
    suspend fun get(id: String): MapEntity?

    @Query("SELECT * FROM maps WHERE sha256 = :sha LIMIT 1")
    suspend fun findBySha(sha: String): MapEntity?

    @Insert
    suspend fun insert(map: MapEntity)

    @Update
    suspend fun update(map: MapEntity)

    @Delete
    suspend fun delete(map: MapEntity)
}
