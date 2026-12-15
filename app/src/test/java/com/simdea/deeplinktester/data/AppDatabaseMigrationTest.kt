package com.simdea.deeplinktester.data

import androidx.sqlite.db.SupportSQLiteDatabase
import com.simdea.deeplinktester.core.sync.SyncState
import com.simdea.deeplinktester.qa.QaResultStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class AppDatabaseMigrationTest {

    @Test
    fun `MIGRATION_3_4 adds nullable intentConfigJson column to deeplink_history`() {
        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0] as String
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        assertEquals(3, AppDatabase.MIGRATION_3_4.startVersion)
        assertEquals(4, AppDatabase.MIGRATION_3_4.endVersion)

        AppDatabase.MIGRATION_3_4.migrate(fakeDb)

        assertEquals(1, executedSql.size)
        assertTrue(
            executedSql.first().equals(
                "ALTER TABLE deeplink_history ADD COLUMN intentConfigJson TEXT",
                ignoreCase = true
            )
        )
    }

    @Test
    fun `Deeplink defaults intentConfigJson to null for backward compatibility`() {
        val deeplink = Deeplink(deeplink = "myapp://home")
        assertNull(deeplink.intentConfigJson)
    }

    @Test
    fun `MIGRATION_4_5 creates environments and environment_variables tables with cascade FK and index`() {
        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0] as String
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        assertEquals(4, AppDatabase.MIGRATION_4_5.startVersion)
        assertEquals(5, AppDatabase.MIGRATION_4_5.endVersion)

        AppDatabase.MIGRATION_4_5.migrate(fakeDb)

        assertEquals(3, executedSql.size)
        assertTrue(executedSql[0].contains("CREATE TABLE IF NOT EXISTS `environments`", ignoreCase = true))
        assertTrue(executedSql[1].contains("CREATE TABLE IF NOT EXISTS `environment_variables`", ignoreCase = true))
        assertTrue(executedSql[1].contains("ON DELETE CASCADE", ignoreCase = true))
        assertTrue(executedSql[2].contains("CREATE INDEX IF NOT EXISTS `index_environment_variables_environmentId`", ignoreCase = true))
    }

    @Test
    fun `MIGRATION_5_6 adds sync columns to deeplink_history, collections, and environments`() {
        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0] as String
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        assertEquals(5, AppDatabase.MIGRATION_5_6.startVersion)
        assertEquals(6, AppDatabase.MIGRATION_5_6.endVersion)

        AppDatabase.MIGRATION_5_6.migrate(fakeDb)

        val tables = listOf("deeplink_history", "collections", "environments")
        val columns = listOf("remoteId", "updatedAt", "deletedAt", "syncState")
        for (table in tables) {
            for (column in columns) {
                assertTrue(
                    "Expected ALTER TABLE for $table.$column",
                    executedSql.any {
                        it.contains("ALTER TABLE `$table` ADD COLUMN `$column`", ignoreCase = true)
                    }
                )
            }
        }
        assertTrue(executedSql.any { it.contains("UPDATE `deeplink_history` SET `updatedAt` = `timestamp`", ignoreCase = true) })
        assertTrue(executedSql.any { it.contains("UPDATE `environments` SET `updatedAt` = `createdAt`", ignoreCase = true) })
    }

    @Test
    fun `sync entities default to PENDING_UPLOAD with null remoteId and deletedAt`() {
        val deeplink = Deeplink(deeplink = "myapp://home")
        val collection = Collection(name = "Checkout")
        val env = EnvironmentEntity(name = "Staging")

        assertNull(deeplink.remoteId)
        assertNull(deeplink.deletedAt)
        assertEquals(SyncState.PENDING_UPLOAD, deeplink.syncState)

        assertNull(collection.remoteId)
        assertNull(collection.deletedAt)
        assertEquals(SyncState.PENDING_UPLOAD, collection.syncState)

        assertNull(env.remoteId)
        assertNull(env.deletedAt)
        assertEquals(SyncState.PENDING_UPLOAD, env.syncState)
    }

    @Test
    fun `MIGRATION_6_7 creates qa_runs and qa_item_results tables with cascade FK and index`() {
        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0] as String
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        assertEquals(6, AppDatabase.MIGRATION_6_7.startVersion)
        assertEquals(7, AppDatabase.MIGRATION_6_7.endVersion)

        AppDatabase.MIGRATION_6_7.migrate(fakeDb)

        assertEquals(3, executedSql.size)
        assertTrue(executedSql[0].contains("CREATE TABLE IF NOT EXISTS `qa_runs`", ignoreCase = true))
        assertTrue(executedSql[1].contains("CREATE TABLE IF NOT EXISTS `qa_item_results`", ignoreCase = true))
        assertTrue(executedSql[1].contains("ON DELETE CASCADE", ignoreCase = true))
        assertTrue(executedSql[2].contains("CREATE INDEX IF NOT EXISTS `index_qa_item_results_runId`", ignoreCase = true))
    }

    @Test
    fun `QaTypeConverters round-trips QaResultStatus and defaults unknown to SKIPPED`() {
        for (status in QaResultStatus.entries) {
            val encoded = QaTypeConverters.fromQaResultStatus(status)
            assertEquals(status, QaTypeConverters.toQaResultStatus(encoded))
        }
        assertEquals(QaResultStatus.SKIPPED, QaTypeConverters.toQaResultStatus("UNKNOWN_STATUS"))
    }
}
