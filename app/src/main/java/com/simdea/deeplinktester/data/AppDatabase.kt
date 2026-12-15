package com.simdea.deeplinktester.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        Deeplink::class,
        Collection::class,
        DeeplinkCollectionCrossRef::class,
        EnvironmentEntity::class,
        EnvironmentVariableEntity::class
    ],
    version = 5,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun deeplinkDao(): DeeplinkDao
    abstract fun environmentDao(): EnvironmentDao

    companion object {
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE deeplink_history ADD COLUMN intentConfigJson TEXT")
            }
        }

        val MIGRATION_4_5: Migration = EnvironmentMigration.MIGRATION_4_5

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "deeplink_database"
                )
                    .addMigrations(MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
