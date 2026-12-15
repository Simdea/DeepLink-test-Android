package com.simdea.deeplinktester.data

import androidx.room.TypeConverter
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.simdea.deeplinktester.core.sync.SyncState

object SyncTypeConverters {
    @TypeConverter
    fun fromSyncState(state: SyncState): String = state.name

    @TypeConverter
    fun toSyncState(value: String): SyncState =
        SyncState.entries.firstOrNull { it.name == value } ?: SyncState.PENDING_UPLOAD
}

/**
 * Room migration from v5 (Environments & Variables) to v6 (Cloud Sync metadata).
 */
object SyncMigration {
    val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `deeplink_history` ADD COLUMN `remoteId` TEXT")
            db.execSQL("ALTER TABLE `deeplink_history` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `deeplink_history` ADD COLUMN `deletedAt` INTEGER")
            db.execSQL("ALTER TABLE `deeplink_history` ADD COLUMN `syncState` TEXT NOT NULL DEFAULT 'PENDING_UPLOAD'")
            db.execSQL("UPDATE `deeplink_history` SET `updatedAt` = `timestamp` WHERE `updatedAt` = 0")

            db.execSQL("ALTER TABLE `collections` ADD COLUMN `remoteId` TEXT")
            db.execSQL("ALTER TABLE `collections` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `collections` ADD COLUMN `deletedAt` INTEGER")
            db.execSQL("ALTER TABLE `collections` ADD COLUMN `syncState` TEXT NOT NULL DEFAULT 'PENDING_UPLOAD'")

            db.execSQL("ALTER TABLE `environments` ADD COLUMN `remoteId` TEXT")
            db.execSQL("ALTER TABLE `environments` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `environments` ADD COLUMN `deletedAt` INTEGER")
            db.execSQL("ALTER TABLE `environments` ADD COLUMN `syncState` TEXT NOT NULL DEFAULT 'PENDING_UPLOAD'")
            db.execSQL("UPDATE `environments` SET `updatedAt` = `createdAt` WHERE `updatedAt` = 0")
        }
    }
}
