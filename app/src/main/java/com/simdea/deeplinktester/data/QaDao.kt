package com.simdea.deeplinktester.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface QaDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRun(run: QaRunEntity): Long

    @Update
    suspend fun updateRun(run: QaRunEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItemResults(items: List<QaItemResultEntity>): List<Long>

    @Update
    suspend fun updateItemResult(item: QaItemResultEntity)

    @Transaction
    @Query("SELECT * FROM qa_runs WHERE id = :runId LIMIT 1")
    fun observeRunWithItems(runId: Long): Flow<QaRunWithItems?>

    @Transaction
    @Query("SELECT * FROM qa_runs WHERE collectionId = :collectionId ORDER BY startedAt DESC")
    fun observeRunsForCollection(collectionId: Int): Flow<List<QaRunWithItems>>

    @Transaction
    @Query("SELECT * FROM qa_runs ORDER BY startedAt DESC LIMIT :limit")
    fun observeRecentRuns(limit: Int = 20): Flow<List<QaRunWithItems>>

    @Query("DELETE FROM qa_runs WHERE id = :runId")
    suspend fun deleteRun(runId: Long)
}
