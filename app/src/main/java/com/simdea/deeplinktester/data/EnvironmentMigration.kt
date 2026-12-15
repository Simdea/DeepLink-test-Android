package com.simdea.deeplinktester.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Room migration from v4 (Intent Lab) to v5 (Environments & Variables).
 */
object EnvironmentMigration {
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `environments` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `environment_variables` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `environmentId` INTEGER NOT NULL,
                    `key` TEXT NOT NULL,
                    `value` TEXT NOT NULL,
                    `isSecret` INTEGER NOT NULL,
                    FOREIGN KEY(`environmentId`) REFERENCES `environments`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE INDEX IF NOT EXISTS `index_environment_variables_environmentId`
                ON `environment_variables` (`environmentId`)
                """.trimIndent()
            )
        }
    }
}
