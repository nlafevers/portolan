package com.portolan.app.data

import com.portolan.app.data.db.MapDao
import com.portolan.app.data.db.MapEntity
import kotlinx.coroutines.flow.Flow

/** Access to the map index. Wraps [MapDao] one-to-one for now. */
class MapRepository(private val dao: MapDao) {
    val maps: Flow<List<MapEntity>> = dao.observeAll()

    suspend fun get(id: String): MapEntity? = dao.get(id)

    suspend fun findBySha(sha: String): MapEntity? = dao.findBySha(sha)

    suspend fun insert(map: MapEntity) = dao.insert(map)

    suspend fun update(map: MapEntity) = dao.update(map)

    suspend fun delete(map: MapEntity) = dao.delete(map)
}
