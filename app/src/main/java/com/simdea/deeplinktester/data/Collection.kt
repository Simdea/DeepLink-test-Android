package com.simdea.deeplinktester.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.simdea.deeplinktester.core.sync.SyncState

@Entity(tableName = "collections")
data class Collection(
    @PrimaryKey(autoGenerate = true)
    val collectionId: Int = 0,
    val name: String,
    val remoteId: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    val syncState: SyncState = SyncState.PENDING_UPLOAD
)
