package com.simdea.deeplinktester.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.simdea.deeplinktester.core.sync.SyncState

@Entity(tableName = "environments")
data class EnvironmentEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val remoteId: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    val syncState: SyncState = SyncState.PENDING_UPLOAD
)

data class EnvironmentWithVariables(
    @Embedded val environment: EnvironmentEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "environmentId"
    )
    val variables: List<EnvironmentVariableEntity>
)
