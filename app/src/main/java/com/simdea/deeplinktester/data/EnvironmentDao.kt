package com.simdea.deeplinktester.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface EnvironmentDao {
    @Transaction
    @Query("SELECT * FROM environments WHERE deletedAt IS NULL ORDER BY createdAt ASC, id ASC")
    fun getAllWithVariables(): Flow<List<EnvironmentWithVariables>>

    @Transaction
    @Query("SELECT * FROM environments WHERE id = :environmentId AND deletedAt IS NULL")
    fun getWithVariables(environmentId: Int): Flow<EnvironmentWithVariables?>

    @Query("SELECT * FROM environments WHERE deletedAt IS NULL ORDER BY createdAt ASC, id ASC")
    fun getAllEnvironments(): Flow<List<EnvironmentEntity>>

    @Query("SELECT * FROM environments WHERE id = :environmentId AND deletedAt IS NULL")
    suspend fun getEnvironmentById(environmentId: Int): EnvironmentEntity?

    @Query("SELECT * FROM environments WHERE name = :name AND deletedAt IS NULL LIMIT 1")
    suspend fun getEnvironmentByName(name: String): EnvironmentEntity?

    @Query("SELECT * FROM environment_variables WHERE environmentId = :environmentId ORDER BY id ASC")
    fun getVariablesForEnvironment(environmentId: Int): Flow<List<EnvironmentVariableEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEnvironment(environment: EnvironmentEntity): Long

    @Update
    suspend fun updateEnvironment(environment: EnvironmentEntity)

    @Delete
    suspend fun deleteEnvironment(environment: EnvironmentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVariable(variable: EnvironmentVariableEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVariables(variables: List<EnvironmentVariableEntity>)

    @Update
    suspend fun updateVariable(variable: EnvironmentVariableEntity)

    @Delete
    suspend fun deleteVariable(variable: EnvironmentVariableEntity)

    @Query("DELETE FROM environment_variables WHERE environmentId = :environmentId")
    suspend fun deleteVariablesForEnvironment(environmentId: Int)
}
