package com.simdea.deeplinktester.data

import androidx.sqlite.db.SupportSQLiteDatabase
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
}
