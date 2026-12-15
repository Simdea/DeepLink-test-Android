package com.simdea.deeplinktester.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update

@Dao
interface SyncDao {
    @Transaction
    @Query("SELECT * FROM deeplink_history")
    suspend fun getAllDeeplinksWithCollectionsForSync(): List<DeeplinkWithCollections>

    @Query("SELECT * FROM collections")
    suspend fun getAllCollectionsForSync(): List<Collection>

    @Transaction
    @Query("SELECT * FROM environments")
    suspend fun getAllEnvironmentsWithVariablesForSync(): List<EnvironmentWithVariables>

    @Query("SELECT * FROM deeplink_history WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getDeeplinkByRemoteId(remoteId: String): Deeplink?

    @Query("SELECT * FROM collections WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getCollectionByRemoteId(remoteId: String): Collection?

    @Query("SELECT * FROM collections WHERE name = :name AND deletedAt IS NULL LIMIT 1")
    suspend fun getActiveCollectionByName(name: String): Collection?

    @Query("SELECT * FROM environments WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getEnvironmentByRemoteId(remoteId: String): EnvironmentEntity?

    @Query("SELECT * FROM environments WHERE name = :name AND deletedAt IS NULL LIMIT 1")
    suspend fun getActiveEnvironmentByName(name: String): EnvironmentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDeeplink(deeplink: Deeplink): Long

    @Update
    suspend fun updateDeeplink(deeplink: Deeplink)

    @Delete
    suspend fun deleteDeeplink(deeplink: Deeplink)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCollection(collection: Collection): Long

    @Update
    suspend fun updateCollection(collection: Collection)

    @Delete
    suspend fun deleteCollection(collection: Collection)

    @Query("DELETE FROM deeplink_collection_cross_ref WHERE deeplinkId = :deeplinkId")
    suspend fun deleteCrossRefsForDeeplink(deeplinkId: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCrossRefs(crossRefs: List<DeeplinkCollectionCrossRef>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEnvironment(environment: EnvironmentEntity): Long

    @Update
    suspend fun updateEnvironment(environment: EnvironmentEntity)

    @Delete
    suspend fun deleteEnvironment(environment: EnvironmentEntity)

    @Query("DELETE FROM environment_variables WHERE environmentId = :environmentId")
    suspend fun deleteVariablesForEnvironment(environmentId: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVariables(variables: List<EnvironmentVariableEntity>)
}
