package com.portolan.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(entities = [MapEntity::class], version = 1, exportSchema = false)
abstract class PortolanDatabase : RoomDatabase() {
    abstract fun mapDao(): MapDao
}
