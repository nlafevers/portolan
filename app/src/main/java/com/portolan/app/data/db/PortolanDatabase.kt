package com.portolan.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [MapEntity::class, TrackEntity::class, TrackPointEntity::class, OverlayEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class PortolanDatabase : RoomDatabase() {
    abstract fun mapDao(): MapDao
    abstract fun trackDao(): TrackDao

    companion object {
        /** Adds `tracks`, `track_points` and `overlays`; `maps` is untouched. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tracks` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`startedMs` INTEGER NOT NULL, " +
                        "`endedMs` INTEGER, " +
                        "`distanceM` REAL NOT NULL, " +
                        "`documentUri` TEXT)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `track_points` (" +
                        "`trackId` INTEGER NOT NULL, " +
                        "`seq` INTEGER NOT NULL, " +
                        "`lat` REAL NOT NULL, " +
                        "`lon` REAL NOT NULL, " +
                        "`ele` REAL, " +
                        "`timeMs` INTEGER NOT NULL, " +
                        "`accuracyM` REAL NOT NULL, " +
                        "PRIMARY KEY(`trackId`, `seq`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `overlays` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`geojson` TEXT NOT NULL, " +
                        "`importedMs` INTEGER NOT NULL, " +
                        "`documentUri` TEXT NOT NULL)",
                )
            }
        }
    }
}
