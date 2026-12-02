package com.instinctappsv8.koshari.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        AccountEntity::class,
        CategoryEntity::class,
        LedgerEventEntity::class,
        LedgerLegEntity::class,
        EntityVersionEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class KoshariDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun eventDao(): EventDao
    abstract fun versionDao(): VersionDao
}
