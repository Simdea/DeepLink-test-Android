package com.simdea.deeplinktester.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Room migration from v6 (Cloud Sync metadata) to v7 (Batch QA Test Runner runs & results).
 */
object QaMigration {
    val MIGRATION_6_7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `qa_runs` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `collectionId` INTEGER NOT NULL,
                    `collectionName` TEXT NOT NULL,
                    `environmentId` INTEGER,
                    `environmentName` TEXT,
                    `deviceModel` TEXT NOT NULL,
                    `osVersion` TEXT NOT NULL,
                    `appVersion` TEXT NOT NULL,
                    `startedAt` INTEGER NOT NULL,
                    `completedAt` INTEGER
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `qa_item_results` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `runId` INTEGER NOT NULL,
                    `orderIndex` INTEGER NOT NULL,
                    `deeplinkId` INTEGER NOT NULL,
                    `title` TEXT NOT NULL,
                    `originalUri` TEXT NOT NULL,
                    `resolvedUri` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `resolvedPackage` TEXT,
                    `resolvedComponent` TEXT,
                    `launchError` TEXT,
                    `notes` TEXT NOT NULL,
                    `screenshotUri` TEXT,
                    `checkedAt` INTEGER,
                    FOREIGN KEY(`runId`) REFERENCES `qa_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE INDEX IF NOT EXISTS `index_qa_item_results_runId`
                ON `qa_item_results` (`runId`)
                """.trimIndent()
            )
        }
    }
}
